package com.metromind.sim;

import com.metromind.network.ServicePattern;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The forecaster holds no state of its own: it reads the trains and stations of the engine it was built with. These
 * tests pin that wiring (an engine copy forecasts from its own state) and the train-position arithmetic every
 * forecast and departure board rests on.
 */
class QueueForecasterTest {

    private static final double START = 8 * 3600;

    private static SimulationEngine running() {
        SimulationEngine engine = new SimulationEngine(TestNetworks.singleLine(), START, HeadwayStrategy.NO_CONTROL);
        engine.run(600, 1);
        return engine;
    }

    @Test
    void aCopyForecastsFromItsOwnStateNotTheOriginals() {
        SimulationEngine engine = running();
        double waitingBefore = engine.predictWaiting("C", 900);
        int boardBefore = engine.departures("C", 3600).size();

        SimulationEngine copy = engine.copy();
        copy.closeStation("C", 900);
        copy.injectBreakdown(copy.trains().get(0).id(), 600);
        copy.run(300, 1);

        assertThat(copy.departures("C", 3600)).isEmpty();
        assertThat(engine.departures("C", 3600)).hasSize(boardBefore).isNotEmpty();
        assertThat(engine.predictWaiting("C", 900)).isEqualTo(waitingBefore);
    }

    @Test
    void nextCallIsTheStopServingTheStationInThatDirection() {
        SimulationEngine engine = running();
        QueueForecaster forecaster = engine.forecaster();
        for (TrainState t : engine.trains()) {
            ServicePattern p = engine.topology().pattern(t.patternId);
            double loop = engine.topology().cumulativeStopSeconds(p.id())[p.loopLength()];
            for (int direction : new int[] {1, -1}) {
                int stop = forecaster.nextCallStop(t, p, "C", direction);
                assertThat(stop).as("%s towards %d", t.id, direction).isNotNegative();
                assertThat(p.stationAtStop(stop)).isEqualTo("C");
                assertThat(p.directionAtStop(stop)).isEqualTo(direction);
                assertThat(forecaster.secondsUntilStop(t, p, stop)).isGreaterThan(0).isLessThanOrEqualTo(loop);
            }
            assertThat(forecaster.nextCallStop(t, p, "NOPE", 1)).isEqualTo(-1);
        }
    }

    @Test
    void aTerminalHasNoCallInTheDirectionNoTrainLeavesIt() {
        SimulationEngine engine = running();
        TrainState t = engine.trains().get(0);
        ServicePattern p = engine.topology().pattern(t.patternId);
        int leaving = engine.forecaster().nextCallStop(t, p, "A", 1);
        int arriving = engine.forecaster().nextCallStop(t, p, "A", -1);
        assertThat(leaving < 0 ^ arriving < 0).as("exactly one direction leaves terminal A").isTrue();
    }

    @Test
    void timeBlockedAddsToTheSecondsUntilEveryStop() {
        SimulationEngine engine = running();
        TrainState t = engine.trains().get(1);
        ServicePattern p = engine.topology().pattern(t.patternId);
        QueueForecaster forecaster = engine.forecaster();
        double[] before = new double[p.loopLength()];
        for (int k = 0; k < p.loopLength(); k++) {
            before[k] = forecaster.secondsUntilStop(t, p, k);
        }

        engine.injectDelay(t.id, 240);

        for (int k = 0; k < p.loopLength(); k++) {
            assertThat(forecaster.secondsUntilStop(t, p, k)).isCloseTo(before[k] + t.blockedRemaining, within(1e-9));
        }
        assertThat(t.blockedRemaining).isGreaterThanOrEqualTo(240);
    }

    @Test
    void lineForecastIgnoresAClosedStationsQueue() {
        SimulationEngine engine = running();
        var line = engine.network().line("L1");
        double open = engine.forecaster().lineForecast(line, 900);
        engine.closeStation("C", 900);
        assertThat(engine.forecaster().lineForecast(line, 900)).isLessThanOrEqualTo(open);
        assertThat(engine.forecaster().lineForecast(line, 900)).isEqualTo(engine.lineForecast(line));
    }
}
