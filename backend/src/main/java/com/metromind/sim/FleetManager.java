package com.metromind.sim;

import com.metromind.network.Line;
import com.metromind.network.ServicePattern;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Each line's depot: the spare trains waiting in it and the trains running empty between it and the line's first
 * terminal, either way.
 *
 * <p>The fleet manager belongs to one {@link SimulationEngine}, which builds it and calls it every step. It owns
 * the depot state and copies it when the engine is copied for a what-if run, but it reads the trains, platforms
 * and track of that engine, which still owns them: a train only enters service through the engine. It uses no
 * randomness, so the simulation stays deterministic for a given seed.
 */
final class FleetManager {

    private final SimulationEngine engine;
    private final NetworkTopology topo;
    /** Spare trains waiting in each line's depot. */
    private final Map<String, Integer> depot = new LinkedHashMap<>();
    /** Trains each line has brought out of its depot so far; numbers new trains so ids are never reused. */
    private final Map<String, Integer> dispatchedCount = new LinkedHashMap<>();
    /** Trains running empty between a depot and its first terminal, in the order they set off. */
    private final List<DepotRun> depotRuns = new ArrayList<>();

    FleetManager(SimulationEngine engine, NetworkTopology topo) {
        this.engine = engine;
        this.topo = topo;
        for (Line line : topo.lines()) {
            // The depot holds the spares plus whatever the busiest period of the fleet plan needs on top of the
            // trains placed at the start.
            depot.put(line.id(), line.spareTrains() + line.peakPlannedTrains() - line.trainCount());
            dispatchedCount.put(line.id(), 0);
        }
    }

    /** A copy of {@code other}'s depots and depot runs for {@code engine}, a copy of the engine that built it. */
    FleetManager(SimulationEngine engine, FleetManager other) {
        this.engine = engine;
        this.topo = other.topo;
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
     * Takes in {@code train}, just withdrawn from service at the line's first terminal: it joins the depot's spares
     * at once, or first runs empty for the line's depot access time.
     */
    void returnToDepot(Line line, TrainState train) {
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
