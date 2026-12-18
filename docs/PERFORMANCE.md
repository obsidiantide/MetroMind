# Performance notes

How fast the simulation engine is, how it is measured, and what has been tuned. Numbers are only comparable when
taken on the same machine with the same command.

## Running the benchmarks

The microbenchmarks are [JMH](https://github.com/openjdk/jmh) classes in
`backend/src/test/java/com/metromind/bench`. They are compiled with the tests but are not tests: `mvn verify` does
not run them. Run them by hand:

```bash
cd backend
mvn -B -q -DskipTests test-compile
mvn -B -q dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/cp.txt
java -cp "target/test-classes:target/classes:$(cat target/cp.txt)" org.openjdk.jmh.Main SnapshotBenchmark
```

Add `-p network=baku` to run one network only, or `-prof gc` to see allocation per operation.

`SnapshotBenchmark` measures the two halves of a live tick of `SimulationService`:

- `step`: one simulated second (demand, train movement, signalling, dispatching);
- `snapshot`: the state published after the tick, including a 15-minute queue forecast for every station that
  drives the overload alerts and the dashboard's risk colours;
- `copy`: the deep copy of the live engine that every what-if run starts from (two per strategy compared).

Each runs on the bundled Baku network (25 stations, 3 lines, a branch) and on a synthetic grid of ten 20-station
lines linked at interchanges (191 stations), both at the morning peak after half an hour of simulation.

## Snapshot forecast: one pass instead of one per queue

**Measured first.** A profile of the live loop showed `snapshot` costing about 80 times a simulation step on Baku,
nearly all of it in the queue forecast (`predictQueueGroups`). Three things made it slow:

1. Each queue's forecast divides its own boarding rate by the line-wide rate, and summed that over every station of
   the line again for every queue: forecasting all stations was quadratic in the network size.
2. The snapshot forecast every station twice, once for the overload alerts and once for the station views.
3. `MetroNetwork.station(id)` scans the station list, and the forecast looked a station up for every queue.

**Change.** `predictWaitingAll` forecasts every station in one pass, memoising the line-wide rate per line and
direction for that pass; the snapshot reuses the forecast the overload alerts computed; the engine keeps its own
station index. The line-wide rate is still summed in the line's station order, so every forecast is bit-for-bit the
value it was before: `ForecastPassTest` checks the pass against forecasting each station alone, and a snapshot hash
over a simulated day for every bundled network and strategy was unchanged. The public
`predictWaiting(stationId, horizon)` keeps its contract; the memo never outlives one pass, because the rates
change as soon as the engine steps.

**Result** (JMH average time, 1 fork, 5 × 2 s after 3 × 2 s warm-up; Java 21, 4-core Xeon 2.3 GHz):

| Benchmark  | Network | Before      | After      | Speed-up |
|------------|---------|-------------|------------|----------|
| `snapshot` | Baku    | 353.9 µs    | 101.7 µs   | 3.5×     |
| `snapshot` | grid    | 21 857 µs   | 1 588 µs   | 13.8×    |
| `step`     | Baku    | 2.7 µs      | 2.7 µs     | –        |
| `step`     | grid    | 55.9 µs     | 56.9 µs    | –        |

On Baku the gain is modest in absolute terms (a tick every 500 ms has plenty of headroom), but the grid shows the
point: at 191 stations a snapshot took 22 ms, which no longer fit comfortably beside the WebSocket, Redis and Kafka
publishing of a tick, and it grew with the square of the network. `step` was not targeted and did not change.

What is left in `snapshot` on the grid is per train and queue (`nextCallStop`, `passengersAboardAfter`); indexing
each pattern's stops by station would be the next step if larger networks need it.

## Engine copy: shared network topology

**Change.** Everything the engine derives from the network file and never changes while it runs (station and
pattern lookups, nominal stop timings, track alignments, neighbours, flat crossings, routes and demand shares) moved
out of `SimulationEngine` into `NetworkTopology`. Copies of an engine now share that one object instead of copying
eleven maps each time. This was a refactor first (see the roadmap's "Engine decomposition"); the speed-up is a side
effect, measured with the new `copy` benchmark.

**Result** (JMH average time, 1 fork, 5 × 1 s after 3 × 1 s warm-up, same container before and after):

| Benchmark | Network | Before    | After     | Speed-up |
|-----------|---------|-----------|-----------|----------|
| `copy`    | Baku    | 9.4 µs    | 7.4 µs    | 1.3×     |
| `copy`    | grid    | 189.4 µs  | 169.4 µs  | 1.1×     |

The gain is small because most of a copy is the moving state (every station's queues by destination, every train's
passengers by destination), which has to be copied. On the grid that state dominates.
