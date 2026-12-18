package com.metromind.sim;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventCursorTest {

    private static final double START = 8 * 3600;

    private static List<SimEvent> fresh(EventCursor cursor, List<SimEvent> log) {
        List<SimEvent> out = new ArrayList<>();
        cursor.forEachFresh(log, out::add);
        return out;
    }

    private static SimEvent event(double time, String subject) {
        return new SimEvent(time, SimEvent.Type.INCIDENT, subject, "");
    }

    @Test
    void returnsEverythingTheFirstTime() {
        List<SimEvent> log = List.of(event(10, "a"), event(20, "b"));
        assertThat(fresh(new EventCursor(), log)).containsExactlyElementsOf(log);
    }

    @Test
    void returnsNothingWhenTheLogHasNotChanged() {
        EventCursor cursor = new EventCursor();
        List<SimEvent> log = List.of(event(10, "a"));
        fresh(cursor, log);
        assertThat(fresh(cursor, log)).isEmpty();
        assertThat(fresh(cursor, List.of())).isEmpty();
        assertThat(fresh(cursor, log)).isEmpty();
    }

    @Test
    void keepsALaterEventStampedWithTheSameTime() {
        EventCursor cursor = new EventCursor();
        SimEvent first = event(10, "a");
        fresh(cursor, List.of(first));
        SimEvent sameTime = event(10, "b");
        assertThat(fresh(cursor, List.of(first, sameTime))).containsExactly(sameTime);
    }

    @Test
    void keepsAnEventEqualInValueToOneAlreadySent() {
        EventCursor cursor = new EventCursor();
        SimEvent first = event(10, "a");
        fresh(cursor, List.of(first));
        SimEvent twin = event(10, "a");
        assertThat(fresh(cursor, List.of(first, twin))).containsExactly(twin);
    }

    @Test
    void returnsTheWholeLogOnceTheLastSentEventWasEvicted() {
        EventCursor cursor = new EventCursor();
        fresh(cursor, List.of(event(10, "a")));
        List<SimEvent> evicted = new ArrayList<>(List.of(event(20, "b"), event(30, "c")));
        assertThat(fresh(cursor, evicted)).containsExactlyElementsOf(evicted);
    }

    @Test
    void offersAnEventAgainWhenTheConsumerFailedOnIt() {
        EventCursor cursor = new EventCursor();
        SimEvent a = event(10, "a");
        SimEvent b = event(10, "b");
        SimEvent c = event(20, "c");
        List<SimEvent> log = List.of(a, b, c);
        List<SimEvent> handled = new ArrayList<>();
        assertThatThrownBy(() -> cursor.forEachFresh(log, e -> {
            if (e == b) {
                throw new IllegalStateException("broker down");
            }
            handled.add(e);
        })).isInstanceOf(IllegalStateException.class);

        assertThat(handled).containsExactly(a);
        assertThat(fresh(cursor, log)).containsExactly(b, c);
    }

    @Test
    void forwardsEveryIncidentInjectedWhileTheClockStands() {
        SimulationEngine engine = new SimulationEngine(TestNetworks.singleLine(), START, HeadwayStrategy.NO_CONTROL);
        engine.run(60, 1);
        EventCursor cursor = new EventCursor();
        List<SimEvent> sent = new ArrayList<>(fresh(cursor, engine.snapshot().recentEvents()));

        engine.injectDelay("L1-1", 120);
        sent.addAll(fresh(cursor, engine.snapshot().recentEvents()));
        engine.injectDelay("L1-2", 90);
        sent.addAll(fresh(cursor, engine.snapshot().recentEvents()));
        engine.run(30, 1);
        sent.addAll(fresh(cursor, engine.snapshot().recentEvents()));

        assertThat(sent).containsExactlyElementsOf(engine.snapshot().recentEvents());
        assertThat(sent).filteredOn(e -> e.type() == SimEvent.Type.INCIDENT)
                .extracting(SimEvent::subjectId).containsExactly("L1-1", "L1-2");
    }
}
