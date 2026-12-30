# Roadmap

Work top to bottom. Each item should land as one focused pull request with tests.
Mark items `[x]` when merged.

## Done

- [x] Network model (stations, lines, loop topology) loaded from JSON
- [x] Deterministic simulation engine with fixed-block signalling
- [x] Fluid passenger demand with time-of-day peaks, boarding/alighting, crowding-dependent dwell
- [x] Delay detection events
- [x] 15-minute station overload prediction
- [x] Headway strategies: NO_CONTROL, FORWARD_HOLDING, BALANCED
- [x] Incidents: delay, breakdown
- [x] Counterfactual delay-propagation analysis across strategies
- [x] Kafka telemetry, Redis state cache, PostGIS topology, STOMP WebSocket feed
- [x] Next.js live dashboard with map, incident panel and what-if table
- [x] Docker Compose, CI
- [x] Per-direction passenger queues (one queue per station, line and direction of travel)

## Next

### Simulation fidelity
- [x] Origin–destination matrix instead of a fixed alighting fraction; transfers between lines at interchanges
- [x] Investigate why a delay can *reduce* total waiting under NO_CONTROL in some runs; fix or document
- [x] Platform capacity limits and "passengers left behind" metric
- [x] Scheduled timetable (planned departures) and lateness vs timetable instead of vs nominal run times
- [x] Circular lines (trains run round a ring without reversing), so Moscow-like networks with a ring can be loaded
- [x] Branching lines (a service pattern that splits at a junction, like Baku's Red line towards Bakmil). The
      engine keys platforms, signalling blocks and route tables by one line's loop of stops, so this lands in steps:
  - [x] Service patterns: a line's trains may each follow one of several station sequences sharing the trunk
        (loop stops, run times and the timetable per pattern; existing lines are a single pattern)
  - [x] Shared trunk signalling: blocks keyed by track section rather than by loop stop, so trains of different
        patterns cannot occupy the same section or platform
  - [x] Trunk platforms shared by patterns: passengers for a trunk station board any train, passengers for a
        branch only trains of that branch (route planner aware of patterns)
  - [x] Network files: `branches` on a line (junction station, branch stations, share of trains), JSON and GeoJSON
  - [x] Bundle the Bakmil branch on the Baku network and draw branches on the map
- [x] Cross-platform interchange: changing between the two directions of a ring (or lines sharing an island
      platform) costs no walk, unlike the default 120 s transfer
- [x] Configurable timing points per line (today: terminals, or a ring's first station) for holding to timetable
- [x] Headway control on a shared trunk: regulate the combined headway of a branched line's patterns where they
      run together (today each pattern is regulated on its own, so trains of two patterns can bunch on the trunk)
- [x] Overload forecast on branched lines: count only the free space of trains whose pattern serves each waiting
      passenger's destination (today every train of the line calling at the platform relieves the queue)
- [x] Trunk regularity metric: headway CV of the combined service on each shared trunk, reported next to the
      per-pattern CV in metrics, what-if and benchmark results (today trunk bunching only shows up in waiting)
- [x] Flat junction conflicts: a branch train crossing the opposite track at the junction blocks trains running the
      other way for the crossing time (today branch and main tracks never conflict)
- [x] Time-of-day fleet plan: fewer trains in service off-peak, with scheduled runs to and from the depot (today the
      fleet is constant all day and only adaptive dispatching changes it)
- [x] Seeded run-time variability: each run between stations drawn around its nominal time from the scenario seed, so
      benchmarks reflect everyday irregularity while staying reproducible
- [x] Dwell-time variability: seeded noise on each stop's dwell (door reopenings, a slow boarding), drawn like run
      times so what-if copies share it
- [x] Per-line run-time variability: a line's own `runTimeVariability` overriding the engine-wide spread (older lines
      with more irregular running)
- [x] Depot access runs: trains entering or leaving service spend a configurable time running empty between the depot
      and the first terminal, instead of appearing on the platform at once
- [x] Per-line dwell variability: a line's own `dwellVariability` overriding the engine-wide spread, like run times
      (crowded central lines lose more time at the doors than quiet suburban ones)
- [x] Crew changes: a fixed extra dwell at the terminals or stations where drivers swap, kept in the timetable
- [x] Bundled Baku network: depot access times and per-line run-time spreads, so the default run shows everyday
      irregularity out of the box
- [x] Route planning aware of crew changes: a passenger's route cost includes the crew-change dwell at relief points
      (today routes assume the nominal 25 s dwell at every stop)
- [x] Bundled Baku network: crew changes at the Red and Green line terminals
- [x] Late relief drivers: a seeded share of crew changes overrun their planned time, drawn like dwell noise so
      what-if copies share it (today a swap always takes exactly `crewChangeSeconds`)
- [x] Per-line late reliefs: a line's own share and mean overrun of late relief drivers, overriding the engine-wide
      setting like run-time and dwell spreads
- [x] Late reliefs in the benchmark API: `reliefOverrunShare` and `reliefOverrunSeconds` query parameters, like the
      run-time and dwell spreads, reported in the benchmark result

### Incidents
- [x] Segment / signal failure (track section closed, trains turn back or wait)
- [x] Station closure (trains skip the station, demand redistributes to neighbours)
- [x] Persist incidents and their analysis results to the `incident` table; `GET /api/incidents` history
- [x] Automatic incident clearing timeline in the UI
- [x] Traction power failure: every train on a line stops where it is for the duration, in the incident API, what-if
      and benchmark scenarios
- [x] Sectional power failure: only trains between two stations of a line lose power (a feeder section), the rest of
      the line keeps running up to the dead stretch
- [x] Passengers detrain from a train stuck between stations for longer than a threshold and walk to the nearest
      platform, so a long power failure empties trains instead of keeping passengers on board

### Optimisation and comparison
- [x] Strategy: adaptive dispatching that adds / withdraws trains from depot when overload is predicted
- [x] Strategy: skip-stop / short-turning for recovery (short-turning; skip-stop tracked below)
- [x] Strategy benchmark endpoint: run N random incident scenarios and rank strategies (mean, p95 passenger wait)
- [x] Recovery-time metric: how long until headways return to normal after an incident
- [x] Dynamic headway target that tracks predicted demand (`DEMAND_HOLDING`)
- [x] Strategy: skip-stop (a late train runs through low-demand stations; their passengers ride on to the next stop)
- [x] Benchmark scenarios with track-section and station closures, not only train delays and breakdowns
- [x] Short-turn report: count and location of short turns in what-if and benchmark results
- [x] Skipped-stop report: stops skipped, where, and passengers carried past, in what-if and benchmark results
- [x] What-if analysis for track-section and station closures, not only train delays
- [x] Benchmark ranking metric selectable: platform wait per boarding or total passenger travel time
- [x] Strategy combining short-turning and skip-stop, with short turns taking precedence for very late trains
- [x] Adaptive dispatching on branched lines: send a spare train to the pattern with the worst overload forecast
      (today spare trains always join the main route)
- [x] Short-turning and skip-stop on a shared trunk judge the follower by the platform headway, so a train of the
      other pattern close behind can take over the stations a late train gives up
- [x] Door-fault incident: a train held at its platform for an extra dwell, in the incident API, what-if and
      benchmark scenarios
- [x] Benchmark across times of day: run the same scenarios from several start times (morning peak, midday, late
      evening) so strategies are ranked over the fleet plan's thin and full periods, not just the current moment
- [x] Times-of-day benchmark as a background job (progress, cancel, persisted like strategy benchmark jobs), so the
      benchmark page does not hold a request open for four periods
- [x] Times-of-day benchmark CSV export, one row per strategy and period
- [x] Day benchmark job history on the benchmark page: list recent times-of-day jobs and reopen a finished one, like
      strategy benchmark jobs

### Platform
- [x] Kafka consumer service: aggregate telemetry into per-minute KPIs stored in PostgreSQL
- [x] Redis-backed snapshot replay / time travel (store last N minutes)
- [x] PostGIS queries: nearest station to a point, stations within radius (`ST_DWithin`) exposed via API
- [x] OpenAPI (springdoc) documentation
- [x] Integration tests with Testcontainers (PostGIS, Kafka, Redis)
- [x] Micrometer metrics for simulation tick time and analysis duration
- [x] Run benchmarks as background jobs (`202 Accepted` + job id, poll for progress) so large runs do not hold a request
- [x] KPI aggregation robust to lag between topics: track a watermark per telemetry topic and close a minute only
      when every topic has passed it (today a backlog on positions lets metrics close minutes early and drops samples)
- [x] Cancel a queued or running benchmark job (`DELETE /api/analysis/benchmark/jobs/{id}`)
- [x] Persist finished benchmark jobs in PostgreSQL so results survive restarts
- [x] Service patterns in `GET /api/network` (stations, run times and trains of each) and the pattern of each train
      in the snapshot
- [x] Versioned snapshot payloads in Redis and Kafka telemetry, so replay and the KPI consumer read entries written
      before a snapshot field was added or renamed
- [x] Rebuild per-minute KPIs from the retained telemetry topics on demand (replay the Kafka backlog into a fresh
      `minute_kpi` range), e.g. after a fix to the aggregation

### Engine decomposition

`SimulationEngine` grew to about 2,500 lines holding every responsibility of the simulation. Each step moves one
cohesive part into its own class in `com.metromind.sim`, with no change in behaviour (the existing tests and the
deterministic snapshots prove it). The goal is an engine under 1,200 lines that owns the clock and train movement
and delegates the rest. New behaviour goes into the collaborator it belongs to, not into the engine.

- [x] Network topology: lookups and nominal timings in `NetworkTopology`, built once and shared by every engine copy
- [x] Queue forecast: `predictWaiting`, `nextCallStop`, `secondsUntilStop`, the line and pattern overload forecasts
  and the departure board in `QueueForecaster`, which reads the live state of the engine that built it
- [x] Fleet and depot: fleet plans, depot runs and spare-train dispatching in `FleetManager`, which owns the
  depots and depot runs (copied with the engine) and decides when a train comes out or goes in
- [ ] Incidents: section and station closures, power cuts, door faults and detrainment in an incident state
- [ ] Headway control: holding, short turns and skip-stop decisions in a headway controller
- [ ] Signalling: blocks, platform occupancy and flat crossings in a signalling model
- [ ] Snapshot and metrics assembly in a snapshot builder

### Frontend
- [x] Charts: delay and waiting over time
- [x] Click a train or station for a detail drawer
- [x] Visualise what-if result on the map (heat of extra wait per station)
- [x] Strategy benchmark page
- [x] Load real city networks from GeoJSON (Baku bundled; a Moscow-like network needs ring lines, tracked below)
- [x] Component tests (Vitest + Testing Library) for the charts, detail drawer and benchmark page
- [x] Browser smoke test in CI: dashboard renders the map and opens a station drawer against the standalone backend
- [x] Export a benchmark report as CSV
- [x] Line legend with ring direction arrows on the map
- [x] Train markers and departure boards name the branch a train is bound for (e.g. "to Bakmil")
- [x] Highlight the stations of a train's service pattern on the map when its detail drawer is open
- [x] Browser smoke test of the what-if flow: run a delay analysis from the control panel and see the heat layer
- [x] Pan and zoom the map (wheel, drag, keyboard) for networks larger than Baku
- [x] Inject a delay, breakdown or door fault and run its what-if straight from a train's detail drawer
- [x] Fleet plan chart: planned vs running trains per line over the day, next to the KPI charts
- [x] Zoom the map to a line by clicking it in the legend, and keep the map view across reloads
