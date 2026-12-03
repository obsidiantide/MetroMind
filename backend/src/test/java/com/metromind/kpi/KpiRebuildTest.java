package com.metromind.kpi;

import com.metromind.sim.SimEvent;
import com.metromind.sim.SimulationSnapshot;
import com.metromind.sim.TrainPhase;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KpiRebuildTest {

    /** 08:00 on the simulated clock, minute 480. */
    private static final double T0 = 8 * 3600;

    private static SimulationSnapshot.TrainView train(String id, double delay, double load) {
        return new SimulationSnapshot.TrainView(id, "RED", "RED", "R1", "R2", "R5", 0.5, 0, 0, TrainPhase.RUNNING, delay,
                load, 200, false);
    }

    private static SimulationSnapshot.Metrics metrics(double waiting, double cv) {
        return new SimulationSnapshot.Metrics(0, 0, waiting, 0, 0, 0, 0, 0, cv, 0, 0, 0, 0, Map.of());
    }

    /**
     * Four minutes of telemetry from two trains, one tick every 5 s, as the publisher writes it: each tick's
     * positions, any event, then the network metrics. Values vary with time so a lost sample changes a minute.
     */
    private static List<Telemetry> fourMinutes() {
        List<Telemetry> out = new ArrayList<>();
        for (int s = 0; s < 240; s += 5) {
            double t = T0 + s;
            out.add(new Telemetry.Position(t, train("RED-1", s / 4.0, 40 + s)));
            out.add(new Telemetry.Position(t, train("RED-2", 100 - s / 8.0, 120)));
            if (s == 65) {
                out.add(new Telemetry.Event(new SimEvent(t, SimEvent.Type.INCIDENT, "RED-2", "breakdown")));
            }
            if (s == 70) {
                out.add(new Telemetry.Event(new SimEvent(t, SimEvent.Type.DELAY_DETECTED, "RED-2", "late")));
            }
            out.add(new Telemetry.Metrics(t, metrics(500 + 3 * s, 0.1 + s / 1000.0)));
        }
        return out;
    }

    /** What a consumer without any lag stores: every message in publishing order through one aggregator. */
    private static List<MinuteKpi> inOrder(List<Telemetry> messages) {
        KpiAggregator agg = new KpiAggregator();
        List<MinuteKpi> closed = new ArrayList<>();
        messages.forEach(m -> closed.addAll(m.feed(agg)));
        closed.addAll(agg.flush());
        return closed;
    }

    private static TelemetryBacklog.Snapshot backlog(List<Telemetry> messages, double completeFrom) {
        return new TelemetryBacklog.Snapshot(messages, messages.size(), 0, completeFrom);
    }

    private static final KpiRebuild.Progress IGNORE = (done, total) -> { };

    @Test
    void rebuildMatchesALagFreeConsumerWhateverOrderTheBacklogIsIn() {
        List<Telemetry> messages = fourMinutes();
        List<MinuteKpi> expected = inOrder(messages);
        assertThat(expected).extracting(MinuteKpi::minute).containsExactly(480L, 481L, 482L, 483L);

        // The backlog is read topic by topic and partition by partition, so a minute's metrics arrive long after its
        // positions. Shuffling is harsher still; the result must not depend on it.
        List<Telemetry> shuffled = new ArrayList<>(messages);
        Collections.shuffle(shuffled, new Random(7));
        InMemoryKpiStore store = new InMemoryKpiStore();

        KpiRebuild.Result result = KpiRebuild.run(backlog(shuffled, Double.NEGATIVE_INFINITY), 480, 483, store,
                IGNORE);

        assertThat(store.recent(10)).containsExactlyElementsOf(expected);
        assertThat(result.minutesRebuilt()).isEqualTo(4);
        assertThat(result.rebuilt()).containsExactly(480L, 481L, 482L, 483L);
        assertThat(result.messagesAggregated()).isEqualTo(messages.size());
        assertThat(result.minutesIncomplete()).isZero();
    }

    @Test
    void repairsMinutesTheLiveConsumerClosedWithSamplesMissing() {
        // Live, the partition carrying RED-2's positions fell behind by more than the grace period: the other
        // messages closed every minute first and RED-2's samples were all dropped as late, so the stored minutes
        // are wrong.
        List<Telemetry> messages = fourMinutes();
        KpiAggregator lagging = new KpiAggregator();
        InMemoryKpiStore store = new InMemoryKpiStore();
        List<Telemetry> lateRed2 = messages.stream()
                .filter(m -> m instanceof Telemetry.Position p && p.train().id().equals("RED-2")).toList();
        messages.stream().filter(m -> !lateRed2.contains(m)).forEach(m -> m.feed(lagging).forEach(store::save));
        lateRed2.forEach(m -> m.feed(lagging).forEach(store::save));
        lagging.flush().forEach(store::save);
        assertThat(lagging.lateSamples()).isPositive();
        assertThat(store.recent(10)).isNotEqualTo(inOrder(messages));

        KpiRebuild.run(backlog(messages, Double.NEGATIVE_INFINITY), 480, 483, store, IGNORE);

        assertThat(store.recent(10)).containsExactlyElementsOf(inOrder(messages));
    }

    @Test
    void onlyTheRequestedRangeIsRewritten() {
        InMemoryKpiStore store = new InMemoryKpiStore();
        MinuteKpi before = new MinuteKpi(480, "08:00", 1, 1, 1, 1, 1, 1, 1, 0, 0);
        MinuteKpi after = new MinuteKpi(483, "08:03", 1, 1, 1, 1, 1, 1, 1, 0, 0);
        store.save(before);
        store.save(after);

        KpiRebuild.Result result = KpiRebuild.run(backlog(fourMinutes(), Double.NEGATIVE_INFINITY), 481, 482, store,
                IGNORE);

        List<MinuteKpi> expected = inOrder(fourMinutes());
        assertThat(result.rebuilt()).containsExactly(481L, 482L);
        assertThat(store.recent(10)).containsExactly(before, expected.get(1), expected.get(2), after);
    }

    @Test
    void minutesTrimmedByRetentionAreLeftAlone() {
        // Retention has deleted the start of a partition: its first retained message is at 08:01:20, so minute 481
        // (and anything before) may be missing samples.
        InMemoryKpiStore store = new InMemoryKpiStore();
        MinuteKpi stored = new MinuteKpi(481, "08:01", 2, 9, 9, 0.5, 600, 650, 0.2, 1, 1);
        store.save(stored);

        KpiRebuild.Result result = KpiRebuild.run(backlog(fourMinutes(), T0 + 80), 480, 483, store, IGNORE);

        assertThat(result.minutesIncomplete()).isEqualTo(2);
        assertThat(result.rebuilt()).containsExactly(482L, 483L);
        assertThat(store.recent(10)).first().isEqualTo(stored);
    }

    @Test
    void minutesWithoutTelemetryKeepTheirStoredValues() {
        InMemoryKpiStore store = new InMemoryKpiStore();
        MinuteKpi stored = new MinuteKpi(490, "08:10", 2, 9, 9, 0.5, 600, 650, 0.2, 0, 0);
        store.save(stored);

        KpiRebuild.Result result = KpiRebuild.run(backlog(fourMinutes(), Double.NEGATIVE_INFINITY), 488, 492, store,
                IGNORE);

        assertThat(result.minutesRebuilt()).isZero();
        assertThat(result.messagesAggregated()).isZero();
        assertThat(store.recent(10)).containsExactly(stored);
    }

    @Test
    void reportsProgressForEveryAggregatedMessage() {
        List<Long> done = new ArrayList<>();
        List<Telemetry> messages = fourMinutes();
        KpiRebuild.run(backlog(messages, Double.NEGATIVE_INFINITY), 480, 480, new InMemoryKpiStore(),
                (d, total) -> {
                    // Minute 480 holds 12 ticks of two positions and one metrics message; its events come later.
                    assertThat(total).isEqualTo(36);
                    done.add(d);
                });
        assertThat(done).hasSize(36).startsWith(1L).endsWith(36L);
    }

    @Test
    void rejectsInvalidRanges() {
        assertThatThrownBy(() -> KpiRebuild.validate(-1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KpiRebuild.validate(10, 9)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KpiRebuild.validate(0, KpiRebuild.MAX_MINUTES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("360");
        KpiRebuild.validate(0, KpiRebuild.MAX_MINUTES - 1);
    }
}
