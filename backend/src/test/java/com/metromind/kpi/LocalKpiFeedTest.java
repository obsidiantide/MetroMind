package com.metromind.kpi;

import com.metromind.sim.HeadwayStrategy;
import com.metromind.sim.SimulationEngine;
import com.metromind.sim.TestNetworks;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocalKpiFeedTest {

    private static final double START = 8 * 3600;

    @Test
    void countsTwoIncidentsInjectedWhileTheSimulationIsPaused() {
        SimulationEngine engine = new SimulationEngine(TestNetworks.singleLine(), START, HeadwayStrategy.NO_CONTROL);
        KpiRecorder recorder = new KpiRecorder(new InMemoryKpiStore());
        LocalKpiFeed feed = new LocalKpiFeed(recorder);
        engine.run(10, 1);
        feed.onSnapshot(engine.snapshot());

        // Paused: the clock stands still between snapshots, so both incidents carry the same time.
        engine.injectDelay("L1-1", 120);
        feed.onSnapshot(engine.snapshot());
        engine.injectBreakdown("L1-2", 300);
        feed.onSnapshot(engine.snapshot());
        recorder.flush();

        assertThat(recorder.recent(1)).singleElement().extracting(MinuteKpi::incidents).isEqualTo(2);
    }

    @Test
    void countsEachEventOnceAcrossRepeatedSnapshots() {
        SimulationEngine engine = new SimulationEngine(TestNetworks.singleLine(), START, HeadwayStrategy.NO_CONTROL);
        KpiRecorder recorder = new KpiRecorder(new InMemoryKpiStore());
        LocalKpiFeed feed = new LocalKpiFeed(recorder);
        engine.run(10, 1);
        engine.injectDelay("L1-1", 120);
        for (int i = 0; i < 5; i++) {
            feed.onSnapshot(engine.snapshot());
        }
        recorder.flush();

        assertThat(recorder.recent(1)).singleElement().extracting(MinuteKpi::incidents).isEqualTo(1);
    }
}
