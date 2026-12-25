# Changelog

All notable changes to MetroMind are listed here. The project follows [Semantic Versioning](https://semver.org/)
and the format of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [1.0.0] - 2026-12-18

First tagged release: about 550 commits of work since November 2026.

### Simulation engine
- Deterministic discrete-time engine (1 s step) with fixed-block signalling by track section and platform.
- Lines with loops, two-way rings, branches with their own service patterns and flat junctions.
- Scheduled timetable, fleet plans by time of day, depot access runs and crew changes at terminals.
- Seeded, reproducible run-time and dwell-time variability, globally or per line.

### Passengers
- Fluid demand with morning and evening peaks and an origin-destination matrix (gravity model or weights).
- Fastest-route assignment with transfers, cross-platform interchanges and service patterns.
- Directional platform queues, platform capacity limits and a "left behind" metric.
- Passengers detrain and walk out of trains stuck between stations.

### Operations and incidents
- Delay detection and recovery events, 15-minute overload forecast per station.
- Headway strategies: `NO_CONTROL`, `FORWARD_HOLDING`, `BALANCED`, `ADAPTIVE_DISPATCH`, `SHORT_TURN`,
  `DEMAND_HOLDING`, `SKIP_STOP`, `SHORT_TURN_SKIP_STOP`.
- Incidents: delays, breakdowns, door faults, track section and station closures, line and sectional
  traction power failures, late relief drivers.

### Analysis
- Delay-propagation what-if: fork the live engine and compare baseline and incident runs for every strategy.
- Strategy benchmarks over many seeded scenarios and across times of day, run as background jobs with
  progress, cancel and CSV export.

### Platform
- Spring Boot API with OpenAPI docs and a STOMP WebSocket feed.
- PostGIS topology, versioned Kafka telemetry and Redis snapshots, KPI rebuilds from retained topics.
- Next.js dashboard: live map with pan, zoom and line legend, train and station drawers, control panel,
  incident timeline, KPI and fleet plan charts, benchmark page.
- Bundled networks: Baku metro and Ringtown (a network with a two-way ring line).
- Docker Compose setup, CI with unit, API, integration (Testcontainers) and browser smoke tests,
  JaCoCo coverage report and badge.

[1.0.0]: https://github.com/obsidiantide/MetroMind/releases/tag/v1.0.0
