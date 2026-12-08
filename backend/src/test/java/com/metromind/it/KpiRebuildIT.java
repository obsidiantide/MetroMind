package com.metromind.it;

import com.metromind.kpi.KpiRebuildJobs;
import com.metromind.kpi.KpiRecorder;
import com.metromind.kpi.KpiStore;
import com.metromind.kpi.MinuteKpi;
import com.metromind.sim.SimulationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

class KpiRebuildIT extends InfrastructureIT {

    @Autowired
    SimulationService simulation;

    @Autowired
    KpiStore store;

    @Autowired
    KpiRecorder live;

    @Autowired
    KpiRebuildJobs rebuilds;

    @Test
    void rebuildsACorruptedMinuteFromTheRetainedTelemetry() {
        // Simulate until the live consumer has closed a minute that started after this test began, so all of its
        // telemetry is on the topics.
        simulation.tick();
        long minute = (long) Math.floor(simulation.snapshot().simTime() / 60) + 1;
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(() -> {
            simulation.tick();
            return live.lastClosedMinute().orElse(Long.MIN_VALUE) >= minute
                    && store.recent(500).stream().anyMatch(k -> k.minute() == minute);
        });
        MinuteKpi aggregatedLive = store.recent(500).stream().filter(k -> k.minute() == minute).findFirst()
                .orElseThrow();

        // A bug in the aggregation stored nonsense for that minute.
        store.save(new MinuteKpi(minute, aggregatedLive.clock(), 0, -1, -1, 0, 0, 0, 0, 99, 99));

        KpiRebuildJobs.Job job = rebuilds.submit(minute, minute);
        await().atMost(Duration.ofSeconds(60))
                .until(() -> rebuilds.get(job.id()).map(KpiRebuildJobs.Job::finished).orElse(false));

        KpiRebuildJobs.Job done = rebuilds.get(job.id()).orElseThrow();
        assertThat(done.error()).isNull();
        assertThat(done.status()).isEqualTo(KpiRebuildJobs.Status.SUCCEEDED);
        assertThat(done.result().rebuilt()).containsExactly(minute);
        assertThat(done.result().messagesScanned()).isGreaterThan(done.result().messagesAggregated());
        MinuteKpi rebuilt = store.recent(500).stream().filter(k -> k.minute() == minute).findFirst().orElseThrow();
        // The live consumer had every sample of this minute, so the rebuild reproduces it (sums may be added in
        // another order, hence the tolerance).
        assertThat(rebuilt.trainsReporting()).isEqualTo(aggregatedLive.trainsReporting());
        assertThat(rebuilt.delayAlerts()).isEqualTo(aggregatedLive.delayAlerts());
        assertThat(rebuilt.incidents()).isEqualTo(aggregatedLive.incidents());
        assertThat(rebuilt.averageDelaySeconds()).isCloseTo(aggregatedLive.averageDelaySeconds(), within(1e-6));
        assertThat(rebuilt.maxDelaySeconds()).isEqualTo(aggregatedLive.maxDelaySeconds());
        assertThat(rebuilt.averageLoadFactor()).isCloseTo(aggregatedLive.averageLoadFactor(), within(1e-9));
        assertThat(rebuilt.averageWaiting()).isCloseTo(aggregatedLive.averageWaiting(), within(1e-6));
        assertThat(rebuilt.maxWaiting()).isEqualTo(aggregatedLive.maxWaiting());
        assertThat(rebuilt.averageHeadwayCv()).isCloseTo(aggregatedLive.averageHeadwayCv(), within(1e-9));
    }
}
