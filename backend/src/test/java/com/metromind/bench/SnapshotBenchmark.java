package com.metromind.bench;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.metromind.network.Line;
import com.metromind.network.MetroNetwork;
import com.metromind.network.NetworkLoader;
import com.metromind.network.Station;
import com.metromind.sim.HeadwayStrategy;
import com.metromind.sim.SimulationEngine;
import com.metromind.sim.SimulationSnapshot;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Cost of one live tick: a second of simulation ({@code step}) and the snapshot the service publishes after it
 * ({@code snapshot}, which forecasts every station's queues 15 minutes ahead); and of the engine copy every what-if
 * run starts from ({@code copy}). Measured on the bundled Baku network
 * and on a synthetic grid of ten 20-station lines (191 stations), to show how each grows with the network.
 * Not a unit test: run it by hand as described in docs/PERFORMANCE.md.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(1)
public class SnapshotBenchmark {

    @Param({"baku", "grid"})
    public String network;

    private SimulationEngine engine;

    @Setup(Level.Trial)
    public void setUp() throws Exception {
        MetroNetwork net = "baku".equals(network) ? new NetworkLoader().metroNetwork(new ObjectMapper(),
                new ClassPathResource("network/baku.geojson")) : grid(10, 20);
        engine = new SimulationEngine(net, 8 * 3600, HeadwayStrategy.BALANCED);
        engine.run(1800, 1); // morning peak with queues built up
    }

    @Benchmark
    public SimulationSnapshot snapshot() {
        return engine.snapshot();
    }

    /** A deep copy of the live engine: what every what-if run starts from, twice per strategy. */
    @Benchmark
    public SimulationEngine copy() {
        return engine.copy();
    }

    @Benchmark
    public double step() {
        engine.step(1);
        return engine.simTime();
    }

    /**
     * {@code lines} straight lines of {@code stationsPerLine} stations, 120 s apart, six trains each; every line after
     * the first starts at the middle station of the one before, so trips can change lines.
     */
    static MetroNetwork grid(int lines, int stationsPerLine) {
        List<Station> stations = new ArrayList<>();
        List<Line> built = new ArrayList<>();
        String interchange = null;
        for (int l = 0; l < lines; l++) {
            List<String> ids = new ArrayList<>();
            for (int s = 0; s < stationsPerLine; s++) {
                String id = s == 0 && interchange != null ? interchange : "L" + l + "S" + s;
                if (!id.equals(interchange)) {
                    stations.add(new Station(id, id, l * 0.01, s * 0.01, 4 + (s * 7 + l * 3) % 9));
                }
                ids.add(id);
            }
            interchange = ids.get(stationsPerLine / 2);
            built.add(new Line("L" + l, "Line " + l, "#888", ids,
                    Collections.nCopies(stationsPerLine - 1, 120), 6, 900));
        }
        return new MetroNetwork("Grid", stations, built);
    }
}
