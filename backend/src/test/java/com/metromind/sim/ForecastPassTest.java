package com.metromind.sim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.metromind.network.MetroNetwork;
import com.metromind.network.NetworkLoader;
import com.metromind.network.Station;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The snapshot forecasts every station in one pass that shares the line-wide boarding rates between queues. That is
 * an optimisation only: each station's forecast must be exactly, bit for bit, what forecasting it alone gives, so
 * overload alerts, the dashboard and benchmarks see the same numbers as before.
 */
class ForecastPassTest {

    private static MetroNetwork baku() throws Exception {
        return new NetworkLoader().metroNetwork(new ObjectMapper(), new ClassPathResource("network/baku.geojson"));
    }

    /** Baku at the morning peak with a closed station and a broken-down train, so queues are uneven. */
    private static SimulationEngine disruptedBaku() throws Exception {
        SimulationEngine engine = new SimulationEngine(baku(), 8 * 3600, HeadwayStrategy.BALANCED);
        engine.run(1200, 1);
        engine.closeStation("28may", 900);
        engine.injectBreakdown(engine.trains().get(0).id(), 600);
        engine.run(300, 1);
        return engine;
    }

    @Test
    void forecastPassMatchesForecastingEachStationAlone() throws Exception {
        SimulationEngine engine = disruptedBaku();
        for (double horizon : new double[] {300, 900, 1800}) {
            Map<String, Double> all = engine.predictWaitingAll(horizon);
            assertThat(all.keySet()).containsExactlyElementsOf(
                    engine.network().stations().stream().map(Station::id).toList());
            all.forEach((id, predicted) ->
                    assertThat(predicted).as(id + " at %.0f s", horizon).isEqualTo(engine.predictWaiting(id, horizon)));
        }
        assertThat(engine.predictWaitingAll(900).values()).anyMatch(p -> p > 0);
    }

    @Test
    void snapshotReportsTheSameForecastAsPredictWaiting() throws Exception {
        SimulationEngine engine = disruptedBaku();
        SimulationSnapshot snapshot = engine.snapshot();
        for (SimulationSnapshot.StationView view : snapshot.stations()) {
            double alone = engine.predictWaiting(view.id(), 900);
            assertThat(view.predictedWaiting15m()).as(view.id()).isEqualTo(alone);
            assertThat(view.overloadRisk()).as(view.id()).isEqualTo(SimulationEngine.riskLevel(alone));
        }
    }

    @Test
    void copiesForecastLikeTheOriginal() throws Exception {
        SimulationEngine engine = disruptedBaku();
        SimulationEngine copy = engine.copy();
        assertThat(copy.predictWaitingAll(900)).isEqualTo(engine.predictWaitingAll(900));
    }

    @Test
    void unknownStationIsStillRejectedByName() throws Exception {
        SimulationEngine engine = new SimulationEngine(baku(), 8 * 3600, HeadwayStrategy.BALANCED);
        assertThatThrownBy(() -> engine.departures("nope", 600))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Unknown station nope");
        assertThatThrownBy(() -> engine.closeStation("nope", 600))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Unknown station nope");
    }
}
