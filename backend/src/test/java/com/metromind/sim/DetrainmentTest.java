package com.metromind.sim;

import com.metromind.network.InMemoryStationLocator;
import com.metromind.network.MetroNetwork;
import com.metromind.network.ServicePattern;
import org.junit.jupiter.api.Test;

import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class DetrainmentTest {

    private static final double START = 8 * 3600;
    private static final double THRESHOLD = 300;

    private static SimulationEngine engine(MetroNetwork network, Detrainment detrainment) {
        SimulationEngine engine = new SimulationEngine(network, START, HeadwayStrategy.NO_CONTROL);
        engine.setDetrainment(detrainment);
        engine.run(1200, 1); // let passengers build up on board
        return engine;
    }

    /** Steps until the single train is running with passengers aboard and has covered at least {@code from} of its run. */
    private static TrainState runUntilBetweenStations(SimulationEngine engine, double from, double to) {
        Predicate<TrainState> there = t -> t.phase == TrainPhase.RUNNING && t.passengers > 1
                && t.segmentElapsed >= from * t.segmentDuration && t.segmentElapsed < to * t.segmentDuration;
        for (int i = 0; i < 7200; i++) {
            TrainState t = engine.trains().get(0);
            if (there.test(t)) {
                return t;
            }
            engine.step(1);
        }
        throw new AssertionError("Train never got between stations");
    }

    private static double distance(SimulationEngine engine, String a, String b) {
        var from = engine.network().station(a);
        var to = engine.network().station(b);
        return InMemoryStationLocator.haversineMeters(from.lat(), from.lon(), to.lat(), to.lon());
    }

    @Test
    void passengersStayOnBoardWhenDetrainmentIsOff() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.NONE);
        TrainState stuck = runUntilBetweenStations(engine, 0.2, 0.4);
        double aboard = stuck.passengers;
        engine.cutPower("L1", 1800);
        engine.run(1200, 1);

        assertThat(engine.trains().get(0).passengers).isEqualTo(aboard);
        assertThat(engine.passengersDetrained()).isZero();
    }

    @Test
    void aTrainStuckBeyondTheThresholdIsEmptiedTowardsTheNearerPlatform() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        TrainState stuck = runUntilBetweenStations(engine, 0.2, 0.4);
        ServicePattern p = engine.network().line("L1").patterns().get(0);
        String behind = p.stationAtStop(stuck.stop);
        String ahead = p.stationAtStop((stuck.stop + 1) % p.loopLength());
        double progress = stuck.segmentElapsed / stuck.segmentDuration;
        double aboard = stuck.passengers;
        double[] byDestination = stuck.onboard.clone();
        engine.cutPower("L1", 3600);

        engine.run(THRESHOLD - 10, 1);
        assertThat(engine.trains().get(0).passengers).isEqualTo(aboard);

        engine.run(10, 1);
        TrainState emptied = engine.trains().get(0);
        assertThat(emptied.passengers).isZero();
        assertThat(engine.passengersDetrained()).isCloseTo(aboard, within(1e-9));
        assertThat(engine.passengersWalking()).isCloseTo(aboard, within(1e-9));
        assertThat(engine.snapshot().metrics().passengersDetrained()).isCloseTo(aboard, within(1e-9));
        assertThat(engine.snapshot().recentEvents()).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo(SimEvent.Type.PASSENGERS_DETRAINED);
            assertThat(e.subjectId()).isEqualTo(emptied.id);
            assertThat(e.message()).endsWith("walking to " + behind);
        });

        // Less than halfway through the run, so they walk back to the platform the train left.
        double walk = Detrainment.after(THRESHOLD).walkSeconds(distance(engine, behind, ahead) * progress);
        double deliveredBefore = engine.stationDelivered(behind);
        double waitingBefore = engine.stationWaiting(behind);
        engine.run(Math.ceil(walk) - 2, 1);
        assertThat(engine.passengersWalking()).isCloseTo(aboard, within(1e-9));
        engine.run(3, 1);
        assertThat(engine.passengersWalking()).isZero();
        assertThat(engine.snapshot().metrics().passengersWalking()).isZero();

        // Nobody is lost: each reaches the platform and either finishes there or queues on, with the station's own
        // newcomers added on top of the queues.
        double arrived = engine.stationDelivered(behind) - deliveredBefore;
        double queued = engine.stationWaiting(behind) - waitingBefore;
        int here = engine.network().stations().indexOf(engine.network().station(behind));
        assertThat(arrived).isCloseTo(byDestination[here], within(1e-9));
        assertThat(queued).isGreaterThanOrEqualTo(aboard - byDestination[here] - 1e-9);
        for (int d = 0; d < byDestination.length; d++) {
            String dest = engine.network().stations().get(d).id();
            if (d != here && byDestination[d] > 0) {
                int direction = p.stationIds().indexOf(dest) > p.stationIds().indexOf(behind) ? 1 : -1;
                assertThat(engine.stationWaiting(behind, "L1", direction, dest))
                        .isGreaterThanOrEqualTo(byDestination[d] - 1e-9);
            }
        }
    }

    @Test
    void passengersPastHalfwayWalkOnToThePlatformAhead() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        TrainState stuck = runUntilBetweenStations(engine, 0.7, 0.9);
        ServicePattern p = engine.network().line("L1").patterns().get(0);
        String behind = p.stationAtStop(stuck.stop);
        String ahead = p.stationAtStop((stuck.stop + 1) % p.loopLength());
        double remaining = 1 - stuck.segmentElapsed / stuck.segmentDuration;
        engine.cutPower("L1", 3600);
        engine.run(THRESHOLD, 1);

        assertThat(engine.snapshot().recentEvents()).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo(SimEvent.Type.PASSENGERS_DETRAINED);
            assertThat(e.message()).endsWith("walking to " + ahead);
        });
        double walk = Detrainment.after(THRESHOLD).walkSeconds(distance(engine, behind, ahead) * remaining);
        engine.run(Math.ceil(walk) + 1, 1);
        assertThat(engine.passengersWalking()).isZero();
        assertThat(engine.stationWaiting(ahead) + engine.stationDelivered(ahead)).isPositive();
    }

    @Test
    void aStopShorterThanTheThresholdKeepsPassengersAboardAndTheClockRestartsWhenTheTrainMoves() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        TrainState stuck = runUntilBetweenStations(engine, 0.1, 0.3);
        engine.injectDelay(stuck.id, 200);
        engine.run(205, 1);
        assertThat(engine.trains().get(0).phase).isEqualTo(TrainPhase.RUNNING);
        assertThat(engine.trains().get(0).stoppedBetweenStations).isZero();
        engine.injectDelay(stuck.id, 200);
        engine.run(205, 1);

        assertThat(engine.passengersDetrained()).isZero();
    }

    @Test
    void aBrokenDownTrainBetweenStationsIsDetrainedToo() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        TrainState stuck = runUntilBetweenStations(engine, 0.2, 0.4);
        double aboard = stuck.passengers;
        engine.injectBreakdown(stuck.id, 1800);
        engine.run(THRESHOLD, 1);

        assertThat(engine.passengersDetrained()).isCloseTo(aboard, within(1e-9));
    }

    @Test
    void aTrainStandingAtAPlatformIsNeverDetrained() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        for (int i = 0; i < 3600 && engine.trains().get(0).phase != TrainPhase.DWELLING; i++) {
            engine.step(1);
        }
        engine.cutPower("L1", 1800);
        engine.run(1200, 1);

        assertThat(engine.passengersDetrained()).isZero();
        assertThat(engine.trains().get(0).stoppedBetweenStations).isZero();
    }

    @Test
    void walkingTimeCountsAsTravelTimeAndCopiesDetrainAlike() {
        SimulationEngine engine = engine(TestNetworks.singleTrain(), Detrainment.after(THRESHOLD));
        runUntilBetweenStations(engine, 0.2, 0.4);
        engine.cutPower("L1", 3600);
        SimulationEngine copy = engine.copy();
        engine.run(THRESHOLD + 120, 1);
        copy.run(THRESHOLD + 120, 1);

        assertThat(engine.passengerWalkSeconds()).isPositive();
        assertThat(engine.passengerRideAndWalkSeconds())
                .isEqualTo(engine.passengerRideSeconds() + engine.passengerWalkSeconds());
        assertThat(copy.passengersDetrained()).isEqualTo(engine.passengersDetrained());
        assertThat(copy.passengersWalking()).isEqualTo(engine.passengersWalking());
        assertThat(copy.passengerWalkSeconds()).isEqualTo(engine.passengerWalkSeconds());
        assertThat(copy.copy().detrainment()).isEqualTo(Detrainment.after(THRESHOLD));
    }

    @Test
    void rejectsANegativeThresholdOrAStandstillWalk() {
        assertThatThrownBy(() -> Detrainment.after(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Detrainment(600, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Detrainment.NONE.enabled()).isFalse();
        assertThat(Detrainment.after(600).walkSeconds(800)).isCloseTo(1000, within(1e-9));
    }
}
