package com.metromind.sim;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record SimulationSnapshot(double simTime, String clock, String strategy, List<TrainView> trains,
                                 List<StationView> stations, List<SimEvent> recentEvents, Metrics metrics,
                                 List<ClosedSectionView> closedSections, List<ActiveIncidentView> activeIncidents) {

    /**
     * @param patternId        service pattern the train follows: the line id, or {@code line/branch-terminal} on a
     *                         branch
     * @param towardsStationId terminal the train is bound for on its current run (on a branch pattern, the branch
     *                         terminal while heading out); on a ring, the next station, as on the platform signs
     */
    public record TrainView(String id, String lineId, String patternId, String fromStationId, String toStationId,
                            String towardsStationId, double progress, double lat, double lon, TrainPhase phase, double delaySeconds,
                            double load, int capacity, boolean failed) {
    }

    /**
     * @param heldAtEntrance passengers kept outside because the platforms are full (not included in {@code waiting})
     * @param leftBehind     passengers so far who could not board a full train in their direction (counted per train)
     * @param queues         waiting passengers broken down by line and direction of travel
     * @param closed         trains run through without stopping; its passengers use the neighbouring stations
     */
    public record StationView(String id, double waiting, double predictedWaiting15m, String overloadRisk,
                              double heldAtEntrance, double leftBehind, List<QueueView> queues, boolean closed) {
    }

    /** @param towardsStationId terminal the queued passengers are travelling towards */
    public record QueueView(String lineId, String towardsStationId, double waiting) {
    }

    /**
     * A closed stretch of track. {@code fromStationId} is the end nearer the line's first station.
     *
     * @param response         what trains do on reaching the closure
     * @param remainingSeconds time until the section reopens
     */
    public record ClosedSectionView(String lineId, String fromStationId, String toStationId,
                                    ClosureResponse response, double remainingSeconds) {
    }

    public enum IncidentKind { TRAIN_DELAY, BREAKDOWN, SECTION_CLOSURE, STATION_CLOSURE, DOOR_FAULT, POWER_FAILURE }

    /**
     * An incident still in force, with its automatic clearing time.
     *
     * @param subjectId        train id, line id (track section) or station id
     * @param startedAt        simulated time the incident began
     * @param clearsAt         simulated time it is expected to clear on its own
     * @param remainingSeconds {@code clearsAt - simTime}
     */
    public record ActiveIncidentView(IncidentKind kind, String subjectId, String description, double startedAt,
                                     double clearsAt, double remainingSeconds) {
    }

    /**
     * @param passengersServed    boardings so far, counting each line of a journey with transfers
     * @param passengersDelivered passengers who reached their destination
     * @param transfers           line changes made at interchanges
     * @param passengersLeftBehind passengers who could not board a full train, counted once per train missed
     * @param passengersHeldAtEntrance passengers currently kept outside stations with full platforms
     * @param trainsInService    trains running on all lines, including any brought out of a depot
     * @param trainsInDepot      spare trains waiting in the depots
     * @param stopsSkipped       stops trains ran through under a skip-stop strategy
     * @param passengersCarriedPast passengers whose train ran through their destination, who rode back from the
     *                           next stop (not counted as transfers)
     * @param trunkHeadwayCv     per branched line, headway CV of the combined service of all its patterns where they
     *                           share the trunk (see {@link SimulationEngine#trunkHeadwayCv()}); the overall
     *                           {@code headwayCoefficientOfVariation} looks at each pattern on its own
     * @param trainsOnDepotRuns  trains running empty between a depot and its line's first terminal, in or out of
     *                           service (neither in service nor in a depot)
     * @param reliefOverruns     crew changes that took longer than planned because the relief driver was late (see
     *                           {@link ReliefOverrun}), since the engine started
     * @param passengersDetrained passengers led off trains stuck between stations (see {@link Detrainment}), since
     *                           the engine started
     * @param passengersWalking  detrained passengers still walking along a tunnel to a platform
     * @param trainsInServiceByLine trains running on each line (every line of the network, 0 when none runs), so
     *                           the fleet actually in service can be set against the line's fleet plan; empty in
     *                           payloads written before it was added
     */
    public record Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                          double passengersServed, double passengersDelivered, double transfers,
                          double passengersLeftBehind, double passengersHeldAtEntrance,
                          double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                          int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv,
                          int trainsOnDepotRuns, int reliefOverruns, double passengersDetrained,
                          double passengersWalking, Map<String, Integer> trainsInServiceByLine) {

        public Metrics {
            trunkHeadwayCv = trunkHeadwayCv == null ? Map.of() : Map.copyOf(trunkHeadwayCv);
            // Sorted by line id so the JSON written to Kafka and Redis lists lines in a stable order.
            trainsInServiceByLine = trainsInServiceByLine == null ? Map.of()
                    : Collections.unmodifiableSortedMap(new TreeMap<>(trainsInServiceByLine));
        }

        /** Metrics without a per-line count of trains in service. */
        public Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                       double passengersServed, double passengersDelivered, double transfers,
                       double passengersLeftBehind, double passengersHeldAtEntrance,
                       double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                       int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv,
                       int trainsOnDepotRuns, int reliefOverruns, double passengersDetrained,
                       double passengersWalking) {
            this(averageDelaySeconds, maxDelaySeconds, totalWaiting, passengersServed, passengersDelivered, transfers,
                    passengersLeftBehind, passengersHeldAtEntrance, headwayCoefficientOfVariation, trainsInService,
                    trainsInDepot, stopsSkipped, passengersCarriedPast, trunkHeadwayCv, trainsOnDepotRuns,
                    reliefOverruns, passengersDetrained, passengersWalking, Map.of());
        }

        /** Metrics of a network where no train has been detrained, with trains in service per line. */
        public Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                       double passengersServed, double passengersDelivered, double transfers,
                       double passengersLeftBehind, double passengersHeldAtEntrance,
                       double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                       int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv,
                       int trainsOnDepotRuns, int reliefOverruns, Map<String, Integer> trainsInServiceByLine) {
            this(averageDelaySeconds, maxDelaySeconds, totalWaiting, passengersServed, passengersDelivered, transfers,
                    passengersLeftBehind, passengersHeldAtEntrance, headwayCoefficientOfVariation, trainsInService,
                    trainsInDepot, stopsSkipped, passengersCarriedPast, trunkHeadwayCv, trainsOnDepotRuns,
                    reliefOverruns, 0, 0, trainsInServiceByLine);
        }

        /** Metrics of a network where no train has been detrained. */
        public Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                       double passengersServed, double passengersDelivered, double transfers,
                       double passengersLeftBehind, double passengersHeldAtEntrance,
                       double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                       int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv,
                       int trainsOnDepotRuns, int reliefOverruns) {
            this(averageDelaySeconds, maxDelaySeconds, totalWaiting, passengersServed, passengersDelivered, transfers,
                    passengersLeftBehind, passengersHeldAtEntrance, headwayCoefficientOfVariation, trainsInService,
                    trainsInDepot, stopsSkipped, passengersCarriedPast, trunkHeadwayCv, trainsOnDepotRuns,
                    reliefOverruns, 0, 0);
        }

        /** Metrics of a network with no train on a depot run. */
        public Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                       double passengersServed, double passengersDelivered, double transfers,
                       double passengersLeftBehind, double passengersHeldAtEntrance,
                       double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                       int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv) {
            this(averageDelaySeconds, maxDelaySeconds, totalWaiting, passengersServed, passengersDelivered, transfers,
                    passengersLeftBehind, passengersHeldAtEntrance, headwayCoefficientOfVariation, trainsInService,
                    trainsInDepot, stopsSkipped, passengersCarriedPast, trunkHeadwayCv, 0);
        }

        /** Metrics of a network whose crew changes all ran to plan. */
        public Metrics(double averageDelaySeconds, double maxDelaySeconds, double totalWaiting,
                       double passengersServed, double passengersDelivered, double transfers,
                       double passengersLeftBehind, double passengersHeldAtEntrance,
                       double headwayCoefficientOfVariation, int trainsInService, int trainsInDepot,
                       int stopsSkipped, double passengersCarriedPast, Map<String, Double> trunkHeadwayCv,
                       int trainsOnDepotRuns) {
            this(averageDelaySeconds, maxDelaySeconds, totalWaiting, passengersServed, passengersDelivered, transfers,
                    passengersLeftBehind, passengersHeldAtEntrance, headwayCoefficientOfVariation, trainsInService,
                    trainsInDepot, stopsSkipped, passengersCarriedPast, trunkHeadwayCv, trainsOnDepotRuns, 0);
        }
    }
}
