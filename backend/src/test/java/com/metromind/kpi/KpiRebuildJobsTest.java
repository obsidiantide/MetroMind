package com.metromind.kpi;

import com.metromind.sim.SimulationSnapshot;
import com.metromind.sim.TrainPhase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KpiRebuildJobsTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    /** Runs submitted work only when told to, so a test can look at a job while it is queued. */
    private static final class ManualExecutor extends AbstractExecutorService {
        final List<Runnable> pending = new ArrayList<>();

        void runAll() {
            List<Runnable> now = new ArrayList<>(pending);
            pending.clear();
            now.forEach(Runnable::run);
        }

        @Override
        public void execute(Runnable command) {
            pending.add(command);
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }

    private final ManualExecutor executor = new ManualExecutor();
    private final InMemoryKpiStore store = new InMemoryKpiStore();

    @AfterEach
    void drain() {
        executor.runAll();
    }

    private static TelemetryBacklog backlogOf(List<Telemetry> messages) {
        return (from, to, progress) -> {
            progress.read(messages.size());
            return new TelemetryBacklog.Snapshot(messages, messages.size(), 1, Double.NEGATIVE_INFINITY);
        };
    }

    private static List<Telemetry> oneMinute() {
        List<Telemetry> out = new ArrayList<>();
        for (int s = 0; s < 60; s += 5) {
            double t = 480 * 60 + s;
            out.add(new Telemetry.Position(t, new SimulationSnapshot.TrainView("RED-1", "RED", "RED", "R1", "R2", "R5",
                    0.5, 0, 0, TrainPhase.RUNNING, s, 100, 200, false)));
            out.add(new Telemetry.Metrics(t, new SimulationSnapshot.Metrics(0, 0, 300, 0, 0, 0, 0, 0, 0.1, 0, 0, 0, 0,
                    Map.of())));
        }
        return out;
    }

    private KpiRebuildJobs jobs(TelemetryBacklog backlog, OptionalLong lastClosed) {
        return new KpiRebuildJobs(() -> backlog, store, () -> lastClosed, executor, CLOCK);
    }

    @Test
    void runsARebuildInTheBackgroundAndKeepsItsResult() {
        KpiRebuildJobs jobs = jobs(backlogOf(oneMinute()), OptionalLong.of(500));

        KpiRebuildJobs.Job queued = jobs.submit(480, 481);
        assertThat(queued.status()).isEqualTo(KpiRebuildJobs.Status.QUEUED);
        assertThat(jobs.get(queued.id())).contains(queued);

        executor.runAll();

        KpiRebuildJobs.Job done = jobs.get(queued.id()).orElseThrow();
        assertThat(done.status()).isEqualTo(KpiRebuildJobs.Status.SUCCEEDED);
        assertThat(done.phase()).isEqualTo(KpiRebuildJobs.Phase.AGGREGATING);
        assertThat(done.messagesAggregated()).isEqualTo(24);
        assertThat(done.messagesToAggregate()).isEqualTo(24);
        assertThat(done.startedAt()).isEqualTo(CLOCK.instant());
        assertThat(done.finishedAt()).isEqualTo(CLOCK.instant());
        assertThat(done.result().rebuilt()).containsExactly(480L);
        assertThat(done.result().messagesMalformed()).isEqualTo(1);
        assertThat(store.recent(5)).singleElement().satisfies(k -> {
            assertThat(k.minute()).isEqualTo(480);
            assertThat(k.averageDelaySeconds()).isEqualTo(27.5);
        });
    }

    @Test
    void withoutABacklogARebuildIsRefused() {
        KpiRebuildJobs jobs = jobs(null, OptionalLong.of(500));

        assertThatThrownBy(() -> jobs.submit(480, 481))
                .isInstanceOf(KpiRebuildJobs.ConflictException.class)
                .hasMessageContaining("Kafka");
    }

    @Test
    void minutesStillOpenLiveCannotBeRebuilt() {
        KpiRebuildJobs jobs = jobs(backlogOf(oneMinute()), OptionalLong.of(480));

        assertThatThrownBy(() -> jobs.submit(479, 481))
                .isInstanceOf(KpiRebuildJobs.ConflictException.class)
                .hasMessageContaining("newest closed minute is 480");
        assertThat(jobs.submit(479, 480).status()).isEqualTo(KpiRebuildJobs.Status.QUEUED);

        KpiRebuildJobs fresh = jobs(backlogOf(oneMinute()), OptionalLong.empty());
        assertThatThrownBy(() -> fresh.submit(479, 480))
                .isInstanceOf(KpiRebuildJobs.ConflictException.class)
                .hasMessageContaining("not closed a minute yet");
    }

    @Test
    void onlyOneRebuildRunsAtATime() {
        KpiRebuildJobs jobs = jobs(backlogOf(oneMinute()), OptionalLong.of(500));
        jobs.submit(480, 481);

        assertThatThrownBy(() -> jobs.submit(482, 483))
                .isInstanceOf(KpiRebuildJobs.ConflictException.class)
                .hasMessageContaining("already running");

        executor.runAll();
        assertThat(jobs.submit(482, 483).status()).isEqualTo(KpiRebuildJobs.Status.QUEUED);
    }

    @Test
    void invalidRangesAreRejectedBeforeQueueing() {
        KpiRebuildJobs jobs = jobs(backlogOf(oneMinute()), OptionalLong.of(5000));

        assertThatThrownBy(() -> jobs.submit(490, 480)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.submit(0, 1000)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jobs.recent()).isEmpty();
    }

    @Test
    void aFailingReadFailsTheJobWithItsMessage() {
        TelemetryBacklog broken = (from, to, progress) -> {
            progress.read(10);
            throw new IllegalStateException("broker unreachable");
        };
        KpiRebuildJobs jobs = jobs(broken, OptionalLong.of(500));

        String id = jobs.submit(480, 481).id();
        executor.runAll();

        KpiRebuildJobs.Job failed = jobs.get(id).orElseThrow();
        assertThat(failed.status()).isEqualTo(KpiRebuildJobs.Status.FAILED);
        assertThat(failed.phase()).isEqualTo(KpiRebuildJobs.Phase.READING);
        assertThat(failed.messagesRead()).isEqualTo(10);
        assertThat(failed.error()).isEqualTo("broker unreachable");
        assertThat(store.recent(5)).isEmpty();
    }

    @Test
    void keepsOnlyTheMostRecentJobsNewestFirst() {
        KpiRebuildJobs jobs = jobs(backlogOf(oneMinute()), OptionalLong.of(500));
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < KpiRebuildJobs.RETAINED + 2; i++) {
            ids.add(jobs.submit(480, 480).id());
            executor.runAll();
        }

        assertThat(jobs.recent()).extracting(KpiRebuildJobs.Job::id)
                .containsExactlyElementsOf(ids.reversed().subList(0, KpiRebuildJobs.RETAINED));
        assertThat(jobs.get(ids.get(0))).isEmpty();
    }
}
