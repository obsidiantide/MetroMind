package com.metromind.sim;

import com.metromind.network.FleetPlanPeriod;
import com.metromind.network.Line;
import com.metromind.network.MetroNetwork;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fleet manager owns each line's depot and the trains on depot runs, and copies them when the engine is copied.
 * These tests pin that ownership (a copy runs its own depot), the review clock it keeps, and the numbering of the
 * trains it brings out. The fleet-plan and forecast decisions themselves are covered by
 * {@link ScheduledDepotRunsTest}, {@link DepotAccessRunsTest} and {@link AdaptiveDispatchTest}.
 */
class FleetManagerTest {

    private static final double PEAK = 7 * 3600 + 30 * 60;

    /** The six-station test line with a fleet plan and a depot {@code accessSeconds} away from terminal A. */
    private static MetroNetwork planned(int trainCount, int spares, int accessSeconds, FleetPlanPeriod... plan) {
        MetroNetwork base = TestNetworks.singleLine();
        Line line = new Line("L1", "Line 1", "#f00", List.of("A", "B", "C", "D", "E", "F"),
                List.of(120, 120, 120, 120, 120), trainCount, 900, spares, List.of(), false, List.of(),
                List.of(), List.of(plan), null, accessSeconds);
        return new MetroNetwork("Test", base.stations(), List.of(line));
    }

    /** Two trains until 07:30, three from then on, one spare, a four-minute depot access run. */
    private static SimulationEngine peakAt0730(double start) {
        return new SimulationEngine(planned(2, 1, 240, new FleetPlanPeriod("06:00", 2),
                new FleetPlanPeriod("07:30", 3)), start, HeadwayStrategy.NO_CONTROL);
    }

    @Test
    void theFleetIsReviewedOnceAMinuteCountedFromTheStart() {
        // Started 30 s before the peak, the engine reviews its fleet at 07:30:30, not at 07:30 itself.
        SimulationEngine engine = peakAt0730(PEAK - 30);
        engine.run(59, 1);
        assertThat(engine.trainsOnDepotRuns("L1")).as("07:30:29, before the first review").isZero();
        engine.run(1, 1);
        assertThat(engine.trainsOnDepotRuns("L1")).as("07:30:30, the first review").isEqualTo(1);
        assertThat(engine.depotTrains("L1")).isEqualTo(1);
    }

    @Test
    void aCopyKeepsTheReviewClockOfTheEngineItCameFrom() {
        SimulationEngine engine = peakAt0730(PEAK - 30);
        engine.run(30, 1);
        SimulationEngine copy = engine.copy();
        copy.run(29, 1);
        assertThat(copy.trainsOnDepotRuns("L1")).isZero();
        copy.run(1, 1);
        assertThat(copy.trainsOnDepotRuns("L1")).isEqualTo(1);
        assertThat(engine.trainsOnDepotRuns("L1")).as("the original has not moved on").isZero();
    }

    @Test
    void aCopyRunsItsOwnDepotAndDepotRuns() {
        SimulationEngine engine = peakAt0730(PEAK - 30);
        engine.run(90, 1);
        assertThat(engine.trainsOnDepotRuns("L1")).isEqualTo(1);

        SimulationEngine copy = engine.copy();
        copy.run(5 * 60, 1);
        assertThat(copy.trainsOnDepotRuns("L1")).as("its train has arrived").isZero();
        assertThat(copy.trains()).hasSize(3);

        assertThat(engine.trainsOnDepotRuns("L1")).as("the original's train is still on its way").isEqualTo(1);
        assertThat(engine.trains()).hasSize(2);
        assertThat(engine.depotTrains("L1")).isEqualTo(1);
        engine.run(5 * 60, 1);
        assertThat(engine.trains()).extracting(TrainState::id)
                .containsExactlyElementsOf(copy.trains().stream().map(TrainState::id).toList());
        assertThat(engine.snapshot().metrics()).isEqualTo(copy.snapshot().metrics());
    }

    @Test
    void trainsBroughtOutAfterAWithdrawalGetNewNumbers() {
        // Four trains, two of them go in for the off-peak at 09:30 and two come out again at 10:30.
        SimulationEngine engine = new SimulationEngine(planned(4, 0, 0, new FleetPlanPeriod("06:00", 4),
                new FleetPlanPeriod("09:30", 2), new FleetPlanPeriod("10:30", 4)), 9 * 3600 + 20 * 60,
                HeadwayStrategy.BALANCED);
        engine.run(40 * 60, 1);
        assertThat(engine.trains()).hasSize(2);
        assertThat(engine.depotTrains("L1")).isEqualTo(2);
        List<String> before = engine.trains().stream().map(TrainState::id).toList();

        engine.run(60 * 60, 1);
        assertThat(engine.trains()).hasSize(4);
        assertThat(engine.depotTrains("L1")).isZero();
        assertThat(engine.trains()).extracting(TrainState::id).containsAll(before).contains("L1-5", "L1-6")
                .doesNotHaveDuplicates();
    }
}
