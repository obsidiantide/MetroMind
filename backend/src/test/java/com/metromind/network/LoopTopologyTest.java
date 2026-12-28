package com.metromind.network;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Property tests of the loop-of-stops arithmetic every train movement relies on. Each case is a sequence of
 * {@code n} stations with random run times drawn from a fixed seed (so a failure always reproduces), and each test
 * walks the whole loop checking that the loop stops, positions, directions and track sections agree with each other.
 */
class LoopTopologyTest {

    private static final long SEED = 20261228L;

    /** Back-and-forth sequences from the shortest line (two stations) to a long one. */
    static Stream<LoopTopology> lines() {
        SplittableRandom random = new SplittableRandom(SEED);
        return IntStream.of(2, 3, 4, 5, 8, 13, 21).mapToObj(n -> pattern(n, false, random));
    }

    /** Rings from the smallest allowed (three stations) up. */
    static Stream<LoopTopology> rings() {
        SplittableRandom random = new SplittableRandom(SEED + 1);
        return IntStream.of(3, 4, 5, 8, 13).mapToObj(n -> pattern(n, true, random));
    }

    /** Every sequence, for the properties lines and rings share. */
    static Stream<LoopTopology> all() {
        return Stream.concat(lines(), rings());
    }

    static LoopTopology pattern(int n, boolean ring, SplittableRandom random) {
        List<String> stations = IntStream.range(0, n).mapToObj(i -> "S" + i).toList();
        List<Integer> runs = IntStream.range(0, ring ? n : n - 1).mapToObj(i -> random.nextInt(60, 300)).toList();
        return new ServicePattern((ring ? "ring" : "line") + n, "L", stations, runs, ring, List.of(), 1);
    }

    @ParameterizedTest
    @MethodSource("lines")
    void aLineLoopRunsOutToTheLastTerminalAndBack(LoopTopology t) {
        int n = t.stationCount();
        assertThat(t.loopLength()).isEqualTo(2 * (n - 1));
        List<Integer> positions = IntStream.range(0, t.loopLength()).map(t::positionAtStop).boxed().toList();
        List<Integer> expected = new ArrayList<>();
        IntStream.range(0, n).forEach(expected::add);
        IntStream.rangeClosed(1, n - 2).map(i -> n - 1 - i).forEach(expected::add);
        assertThat(positions).isEqualTo(expected);
        for (int k = 0; k < t.loopLength(); k++) {
            assertThat(t.stationAtStop(k)).isEqualTo(t.stationIds().get(t.positionAtStop(k)));
        }
    }

    @ParameterizedTest
    @MethodSource("all")
    void leavingEachStopReachesTheNextStopOverTheSectionBetweenThem(LoopTopology t) {
        int length = t.loopLength();
        for (int k = 0; k < length; k++) {
            int from = t.positionAtStop(k);
            int to = t.positionAtStop((k + 1) % length);
            int section = t.sectionFromStop(k);

            assertThat(t.nextPosition(from, t.directionAtStop(k))).as("stop %d", k).isEqualTo(to);
            assertThat(section).as("stop %d", k).isBetween(0, t.sectionCount() - 1)
                    .isEqualTo(t.sectionBetween(from, to)).isEqualTo(t.sectionBetween(to, from));
            assertThat(List.of(section, t.sectionEnd(section))).as("ends of section %d", section)
                    .containsExactlyInAnyOrder(from, to);
            assertThat(t.runSecondsFromStop(k)).isEqualTo(t.runSeconds().get(section));
        }
    }

    @ParameterizedTest
    @MethodSource("lines")
    void aLineLoopRunsEverySectionOnceEachWayAndReversesOnlyAtTerminals(LoopTopology t) {
        int n = t.stationCount();
        Map<Integer, List<Integer>> directionsBySection = new HashMap<>();
        int runSeconds = 0;
        for (int k = 0; k < t.loopLength(); k++) {
            directionsBySection.computeIfAbsent(t.sectionFromStop(k), s -> new ArrayList<>()).add(t.directionAtStop(k));
            runSeconds += t.runSecondsFromStop(k);
            boolean terminal = k == 0 || k == n - 1;
            assertThat(t.isTerminalStop(k)).as("stop %d", k).isEqualTo(terminal);
            assertThat(t.isTimingStop(k)).as("by default a line keeps time at its terminals").isEqualTo(terminal);
            int direction = t.directionAtStop(k);
            assertThat(direction).as("stop %d", k).isEqualTo(k < n - 1 ? 1 : -1);
            String towards = t.stationIds().get(direction > 0 ? n - 1 : 0);
            assertThat(t.towardsStationId(t.positionAtStop(k), direction)).isEqualTo(towards);
        }
        assertThat(directionsBySection).hasSize(n - 1)
                .allSatisfy((section, directions) -> assertThat(directions).containsExactlyInAnyOrder(1, -1));
        assertThat(runSeconds).isEqualTo(t.loopRunSeconds());
    }

    @ParameterizedTest
    @MethodSource("lines")
    void aLineEndsAtItsTerminalsAndOnlyNeighboursShareASection(LoopTopology t) {
        int last = t.stationCount() - 1;
        assertThat(t.nextPosition(last, 1)).isEqualTo(-1);
        assertThat(t.nextPosition(0, -1)).isEqualTo(-1);
        for (int a = -1; a <= last; a++) {
            for (int b = -1; b <= last; b++) {
                boolean neighbours = a >= 0 && b >= 0 && Math.abs(a - b) == 1;
                assertThat(t.sectionBetween(a, b) >= 0).as("%d-%d", a, b).isEqualTo(neighbours);
            }
        }
    }

    @ParameterizedTest
    @MethodSource("rings")
    void aRingRunsRoundEveryStationAndSectionOnceInOneDirection(LoopTopology t) {
        int n = t.stationCount();
        assertThat(t.loopLength()).isEqualTo(n);
        assertThat(t.sectionCount()).as("the last section closes the ring").isEqualTo(n);
        List<Integer> sections = new ArrayList<>();
        int runSeconds = 0;
        for (int k = 0; k < n; k++) {
            assertThat(t.positionAtStop(k)).isEqualTo(k);
            assertThat(t.directionAtStop(k)).isEqualTo(1);
            assertThat(t.isTerminalStop(k)).as("a ring has no terminal").isFalse();
            assertThat(t.isTimingStop(k)).as("by default a ring keeps time at its first station").isEqualTo(k == 0);
            assertThat(t.towardsStationId(k, 1)).as("signed towards the next station")
                    .isEqualTo(t.stationAtStop((k + 1) % n));
            assertThat(t.nextPosition(k, -1)).as("a ring is not run backwards").isEqualTo(-1);
            sections.add(t.sectionFromStop(k));
            runSeconds += t.runSecondsFromStop(k);
        }
        assertThat(sections).containsExactlyElementsOf(IntStream.range(0, n).boxed().toList());
        assertThat(runSeconds).isEqualTo(t.loopRunSeconds())
                .isEqualTo(t.runSeconds().stream().mapToInt(Integer::intValue).sum());
        assertThat(t.sectionBetween(0, n - 1)).as("first and last stations are neighbours").isEqualTo(n - 1);
        assertThat(t.sectionBetween(n - 1, 0)).isEqualTo(n - 1);
    }

    @ParameterizedTest
    @MethodSource("all")
    void explicitTimingPointsReplaceTheDefaultAtEveryStopServingThem(LoopTopology t) {
        int n = t.stationCount();
        List<String> timing = List.of(t.stationIds().get(n / 2));
        LoopTopology timed = new ServicePattern("timed", "L", t.stationIds(), t.runSeconds(), t.ring(), timing, 1);
        int timingStops = 0;
        for (int k = 0; k < timed.loopLength(); k++) {
            boolean expected = timed.stationAtStop(k).equals(timing.get(0));
            assertThat(timed.isTimingStop(k)).as("stop %d", k).isEqualTo(expected);
            timingStops += expected ? 1 : 0;
        }
        boolean servedOnce = t.ring() || n / 2 == 0 || n / 2 == n - 1;
        assertThat(timingStops).as("an inner station of a line is passed both ways").isEqualTo(servedOnce ? 1 : 2);
    }
}
