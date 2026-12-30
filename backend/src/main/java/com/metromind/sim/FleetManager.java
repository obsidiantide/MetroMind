package com.metromind.sim;

import com.metromind.network.Line;
import com.metromind.network.ServicePattern;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Each line's depot: the spare trains waiting in it, the trains running empty between it and the line's first
 * terminal, either way, and the line's fleet plan: bringing trains out as a busier period starts and taking
 * surplus ones in as it ends.
 *
 * <p>The fleet manager belongs to one {@link SimulationEngine}, which builds it and calls it every step. It owns
 * the depot state and copies it when the engine is copied for a what-if run, but it reads the trains, platforms
 * and track of that engine, which still owns them: a train only enters service through the engine. It uses no
 * randomness, so the simulation stays deterministic for a given seed.
 */
final class FleetManager {

    private final SimulationEngine engine;
    private final NetworkTopology topo;
    /** The engine's trains in service; a withdrawn train leaves this list. */
    private final List<TrainState> trains;
    /** The engine's stations; passengers aboard a withdrawn train rejoin the first terminal's queue. */
    private final Map<String, StationState> stations;
    /** Spare trains waiting in each line's depot. */
    private final Map<String, Integer> depot = new LinkedHashMap<>();
    /** Trains each line has brought out of its depot so far; numbers new trains so ids are never reused. */
    private final Map<String, Integer> dispatchedCount = new LinkedHashMap<>();
    /** Trains running empty between a depot and its first terminal, in the order they set off. */
    private final List<DepotRun> depotRuns = new ArrayList<>();

    FleetManager(SimulationEngine engine, NetworkTopology topo, List<TrainState> trains,
                 Map<String, StationState> stations) {
        this.engine = engine;
        this.topo = topo;
        this.trains = trains;
        this.stations = stations;
        for (Line line : topo.lines()) {
            // The depot holds the spares plus whatever the busiest period of the fleet plan needs on top of the
            // trains placed at the start.
            depot.put(line.id(), line.spareTrains() + line.peakPlannedTrains() - line.trainCount());
            dispatchedCount.put(line.id(), 0);
        }
    }

    /**
     * A copy of {@code other}'s depots and depot runs for {@code engine}, a copy of the engine that built
     * {@code other}, over that copy's own trains and stations.
     */
    FleetManager(SimulationEngine engine, List<TrainState> trains, Map<String, StationState> stations,
                 FleetManager other) {
        this.engine = engine;
        this.topo = other.topo;
        this.trains = trains;
        this.stations = stations;
        this.depot.putAll(other.depot);
        this.dispatchedCount.putAll(other.dispatchedCount);
        other.depotRuns.forEach(r -> this.depotRuns.add(r.copy()));
    }

    /** Spare trains waiting in the depot of line {@code lineId}. */
    int depotTrains(String lineId) {
        return depot.getOrDefault(lineId, 0);
    }

    /** Spare trains waiting in every depot. */
    int trainsInDepot() {
        return depot.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Trains running empty between a depot and its first terminal, on every line. */
    int trainsOnDepotRuns() {
        return depotRuns.size();
    }

    /** Trains of a line running empty between its depot and its first terminal, either way. */
    int trainsOnDepotRuns(String lineId) {
        return (int) depotRuns.stream().filter(r -> r.lineId.equals(lineId)).count();
    }

    /** Trains of a line on their way out of the depot, not yet in service. */
    int trainsComingOut(String lineId) {
        int n = 0;
        for (DepotRun run : depotRuns) {
            if (!run.inbound && run.lineId.equals(lineId)) {
                n++;
            }
        }
        return n;
    }

    /** Whether a train may run from the depot onto the first terminal now: its platform and the track in are free. */
    private boolean depotExitClear(Line line) {
        String first = line.stationIds().get(0);
        if (engine.stationClosed(first)) {
            return false;
        }
        return !engine.platformTaken(null, line.id(), first, 1)
                && !engine.sectionTaken(null, line.id(), line.stationIds().get(1), first);
    }

    /**
     * Whether a train may set off from the line's depot now: at once when it has an access run to make first (the
     * platform only has to be free when it gets there), otherwise only when the platform and the track into it are.
     */
    boolean canLeaveDepot(Line line) {
        return line.depotAccessSeconds() > 0 || depotExitClear(line);
    }

    /**
     * Takes a spare train out of the depot to run service pattern {@code pattern}: straight onto the first
     * terminal's platform, or, when the line has a depot access time, first running empty for that long. The event
     * reads "Train <id> {@code reason}" once the train enters service.
     */
    void leaveDepot(Line line, ServicePattern pattern, String reason) {
        int number = line.trainCount() + dispatchedCount.merge(line.id(), 1, Integer::sum);
        String id = line.id() + "-" + number;
        depot.merge(line.id(), -1, Integer::sum);
        if (line.depotAccessSeconds() > 0) {
            depotRuns.add(new DepotRun(line.id(), pattern.id(), id, false, reason, line.depotAccessSeconds()));
        } else {
            engine.enterService(line, pattern, id, reason);
        }
    }

    /**
     * Scheduled runs to and from the depot: a line with a fleet plan running fewer trains than the period in force
     * brings one out (to the service pattern furthest below its share of the planned fleet), one train per line and
     * review, under every strategy. Surplus trains go back through {@link #returnSurplusTrains()}.
     */
    void followFleetPlans() {
        for (Line line : topo.lines()) {
            if (line.fleetPlan().isEmpty()) {
                continue;
            }
            int planned = line.plannedTrains(engine.simTime());
            int running = runningTrains(line.id()) + trainsComingOut(line.id());
            if (running < planned && depotTrains(line.id()) > 0 && canLeaveDepot(line)) {
                ServicePattern pattern = patternShortOfShare(line, planned);
                leaveDepot(line, pattern, "entered service on line %s towards %s as planned (%d trains)".formatted(
                        line.id(), topo.station(pattern.towardsStationId(0, 1)).name(), planned));
            }
        }
    }

    /**
     * Sends surplus trains of every line running more than its fleet plan back to the depot as they call at the
     * first terminal, checked every step so none runs another round trip because it called between two dispatch
     * reviews. A strategy that dispatches from the depot withdraws surplus trains itself, once the line's forecast
     * allows: cutting the fleet to plan while overload is forecast would only send the train straight back out.
     */
    void returnSurplusTrains() {
        if (engine.strategy().dispatchesFromDepot()) {
            return;
        }
        for (Line line : topo.lines()) {
            if (line.fleetPlan().isEmpty()) {
                continue;
            }
            int planned = line.plannedTrains(engine.simTime());
            while (runningTrains(line.id()) > planned && withdrawAtDepot(line, planned)) {
                // one more train has gone in
            }
        }
    }

    /** The service pattern furthest below its share of {@code planned}; the main route on a tie. */
    private ServicePattern patternShortOfShare(Line line, int planned) {
        ServicePattern best = null;
        double worst = Double.NEGATIVE_INFINITY;
        for (ServicePattern p : topo.patternsOf(line.id())) {
            double deficit = plannedShare(line, p, planned) - runningOnPattern(p.id());
            if (deficit > worst + 1e-9) {
                worst = deficit;
                best = p;
            }
        }
        return best;
    }

    /** Trains currently running on a line. */
    int runningTrains(String lineId) {
        return (int) trains.stream().filter(t -> t.lineId.equals(lineId)).count();
    }

    /**
     * Sends back to the depot a train standing at the first terminal, if there is one and it is free to move: of
     * the pattern running most trains above its share of {@code planned}, and never a pattern's last train.
     * Anyone already aboard for the outbound trip steps off and waits for the next train. Returns whether a train
     * went in.
     */
    boolean withdrawAtDepot(Line line, int planned) {
        TrainState chosen = null;
        double chosenSurplus = Double.NEGATIVE_INFINITY;
        for (TrainState t : trains) {
            if (t.lineId.equals(line.id()) && t.stop == 0 && t.phase != TrainPhase.RUNNING
                    && t.blockedRemaining <= 0 && runningOnPattern(t.patternId) > 1) {
                double surplus = runningOnPattern(t.patternId) - plannedShare(line, topo.pattern(t.patternId), planned);
                if (surplus > chosenSurplus) {
                    chosen = t;
                    chosenSurplus = surplus;
                }
            }
        }
        if (chosen == null) {
            return false;
        }
        StationState st = stations.get(line.stationIds().get(0));
        double[] queue = st.waiting.get(new StationState.QueueKey(line.id(), line.directionAtStop(0)));
        for (int d = 0; d < chosen.onboard.length; d++) {
            queue[d] += chosen.onboard[d];
        }
        trains.remove(chosen);
        returnToDepot(line, chosen);
        engine.emit(SimEvent.Type.TRAIN_WITHDRAWN, chosen.id, "Train %s returned to the depot of line %s".formatted(
                chosen.id, line.id()));
        return true;
    }

    /** Trains of {@code planned} that pattern {@code p} should run: its share of the line's base fleet. */
    static double plannedShare(Line line, ServicePattern p, int planned) {
        return (double) p.trainCount() * planned / line.trainCount();
    }

    /** Trains currently following a service pattern. */
    int runningOnPattern(String patternId) {
        return (int) trains.stream().filter(t -> t.patternId.equals(patternId)).count();
    }

    /**
     * Takes in {@code train}, just withdrawn from service at the line's first terminal: it joins the depot's spares
     * at once, or first runs empty for the line's depot access time.
     */
    private void returnToDepot(Line line, TrainState train) {
        if (line.depotAccessSeconds() > 0) {
            depotRuns.add(new DepotRun(line.id(), train.patternId, train.id, true, "", line.depotAccessSeconds()));
        } else {
            depot.merge(line.id(), 1, Integer::sum);
        }
    }

    /**
     * Moves trains along their depot access runs. A train coming out enters service once its run is over and the
     * first terminal's platform and the track into it are clear, waiting at the signal until then; a train going
     * in joins the depot's spares when it gets there.
     */
    void advanceDepotRuns(double dt) {
        for (Iterator<DepotRun> it = depotRuns.iterator(); it.hasNext(); ) {
            DepotRun run = it.next();
            run.remaining = Math.max(0, run.remaining - dt);
            if (run.remaining > 0) {
                continue;
            }
            Line line = topo.line(run.lineId);
            if (run.inbound) {
                depot.merge(run.lineId, 1, Integer::sum);
                it.remove();
            } else if (depotExitClear(line)) {
                it.remove();
                engine.enterService(line, topo.pattern(run.patternId), run.trainId, run.reason);
            }
        }
    }

    /**
     * A train running empty between a line's depot and its first terminal.
     *
     * @see Line#depotAccessSeconds()
     */
    private static final class DepotRun {
        final String lineId;
        final String patternId;
        final String trainId;
        /** Going back into the depot; otherwise coming out to enter service. */
        final boolean inbound;
        /** Why the train is coming out, for the event when it enters service. */
        final String reason;
        double remaining;

        DepotRun(String lineId, String patternId, String trainId, boolean inbound, String reason, double remaining) {
            this.lineId = lineId;
            this.patternId = patternId;
            this.trainId = trainId;
            this.inbound = inbound;
            this.reason = reason;
            this.remaining = remaining;
        }

        DepotRun copy() {
            return new DepotRun(lineId, patternId, trainId, inbound, reason, remaining);
        }
    }
}
