package com.metromind.sim;

import com.metromind.network.MetroNetwork;
import com.metromind.network.ServicePattern;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NetworkTopologyTest {

    private static NetworkTopology of(MetroNetwork network) {
        return new NetworkTopology(network, SimulationEngine.NOMINAL_DWELL);
    }

    @Test
    void loopTotalAddsRunTimesAndDwellsRoundTheLoop() {
        NetworkTopology topo = of(TestNetworks.singleLine());
        ServicePattern p = topo.patternsOf("L1").get(0);
        double expected = 0;
        for (int k = 0; k < p.loopLength(); k++) {
            expected += SimulationEngine.NOMINAL_DWELL + p.runSecondsFromStop(k);
        }
        assertThat(topo.loopTotal(p)).isEqualTo(expected);
        double[] cum = topo.cumulativeStopSeconds(p.id());
        assertThat(cum[0]).isZero();
        assertThat(cum[p.loopLength()]).isEqualTo(expected);
    }

    @Test
    void crewChangesLengthenTheLoopAtEveryCallOfTheirStation() {
        NetworkTopology plain = of(TestNetworks.singleLine());
        NetworkTopology swapped = of(TestNetworks.withCrewChanges(TestNetworks.singleLine(), List.of("C"), 60));
        ServicePattern p = swapped.patternsOf("L1").get(0);
        long callsAtC = java.util.stream.IntStream.range(0, p.loopLength())
                .filter(k -> p.stationAtStop(k).equals("C")).count();
        assertThat(callsAtC).isPositive();
        assertThat(swapped.loopTotal(p) - plain.loopTotal(plain.patternsOf("L1").get(0)))
                .isEqualTo(60.0 * callsAtC);
    }

    @Test
    void indexesLinesAndNeighboursByStation() {
        NetworkTopology topo = of(TestNetworks.twoLines());
        assertThat(topo.linesAt("C")).containsExactly("L1", "L2");
        assertThat(topo.linesAt("X")).containsExactly("L2");
        assertThat(topo.linesAt("nowhere")).isEmpty();
        assertThat(topo.neighbours("C")).containsExactlyInAnyOrder("B", "D", "X", "Y");
        assertThat(topo.lineIds()).containsExactly("L1", "L2");
        assertThat(topo.hasLine("L2")).isTrue();
        assertThat(topo.hasLine("L9")).isFalse();
    }

    @Test
    void findsTheTrunkEndOfABranchedLineOnly() {
        assertThat(of(TestNetworks.branched()).trunkEnd("L")).isEqualTo("B");
        assertThat(of(TestNetworks.singleLine()).trunkEnd("L1")).isNull();
    }

    @Test
    void looksUpFlatCrossingsFromEitherSide() {
        NetworkTopology flat = of(TestNetworks.branchedFlat(20));
        assertThat(flat.hasFlatCrossings()).isTrue();
        NetworkTopology.FlatCrossing diverging = flat.crossing("L", "B", "X", true);
        assertThat(diverging).isNotNull();
        assertThat(diverging.seconds()).isEqualTo(20);
        assertThat(flat.crossing("L", "C", "B", false)).isEqualTo(diverging);
        assertThat(flat.crossing("L", "A", "B", false)).isNull();
        assertThat(of(TestNetworks.branched()).hasFlatCrossings()).isFalse();
    }

    @Test
    void stretchFollowsTheRingInItsDirection() {
        NetworkTopology ring = of(TestNetworks.ring());
        assertThat(ring.stretch("K", "E", "B")).containsExactly("E", "F", "A", "B");
        assertThat(of(TestNetworks.singleLine()).stretch("L1", "D", "B")).containsExactly("B", "C", "D");
        assertThatThrownBy(() -> ring.stretch("K", "A", "A")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnUnknownStation() {
        assertThatThrownBy(() -> of(TestNetworks.singleLine()).station("Z"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown station Z");
    }

    @Test
    void engineCopiesShareOneTopology() {
        SimulationEngine live = new SimulationEngine(TestNetworks.branchedFlat(20), 8 * 3600,
                HeadwayStrategy.BALANCED);
        live.run(600, 1);
        SimulationEngine copy = live.copy();
        assertThat(copy.topology()).isSameAs(live.topology());
        // Sharing the static data must not couple the copies: they still run apart deterministically.
        SimulationEngine twin = live.copy();
        copy.run(600, 1);
        twin.run(600, 1);
        assertThat(copy.snapshot().metrics()).isEqualTo(twin.snapshot().metrics());
        assertThat(live.simTime()).isEqualTo(8 * 3600 + 600);
    }
}
