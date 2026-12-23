package com.metromind.sim;

import com.metromind.network.Line;
import com.metromind.network.ServicePattern;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Forecasts of the platform queues and the departure boards: how many passengers will still be waiting at a
 * station after a horizon, given the trains due to call there and the room they have left, and when each of those
 * trains is due to leave.
 *
 * <p>The forecaster holds no state of its own. It reads the live trains and stations of one
 * {@link SimulationEngine}, which it is built with and which owns them, so a copy of the engine for a what-if run
 * builds its own forecaster over its own copies. Every forecast is a pure function of that state, so it never
 * changes the run and the simulation stays deterministic for a given seed.
 */
final class QueueForecaster {

    private final SimulationEngine engine;
    private final NetworkTopology topo;
    private final List<TrainState> trains;
    private final Map<String, StationState> stations;
    /** Closed stations: no train can relieve their queues, so line-wide forecasts leave them out. */
    private final Map<String, Double> closedStations;

    QueueForecaster(SimulationEngine engine, NetworkTopology topo, List<TrainState> trains,
                    Map<String, StationState> stations, Map<String, Double> closedStations) {
        this.engine = engine;
        this.topo = topo;
        this.trains = trains;
        this.stations = stations;
        this.closedStations = closedStations;
    }

    /**
     * Predicts how many passengers will be waiting at a station after {@code horizon} seconds. Each platform
     * queue (line + direction) is forecast separately: current queue + expected arrivals (new trips routed to
     * this queue plus recent transfers into it) − the share of free space of the trains that will call at the
     * station in that direction within the horizon. A train travelling the other way cannot relieve a queue, so
     * a surplus in one direction never offsets a backlog in the other. Passengers held at the entrance of a full
     * station are added on top: they are waiting too, and will only reach the platform as it clears.
     */
    double predictWaiting(String stationId, double horizon) {
        return predictWaiting(stations.get(stationId), horizon, new HashMap<>());
    }

    /**
     * Forecasts for every station at once, by id in network order: the same values as {@link #predictWaiting} for
     * each, but the line-wide boarding rates every queue's forecast divides by are summed once per line and
     * direction rather than once per queue, so the pass grows linearly with the network instead of quadratically.
     */
    Map<String, Double> predictWaitingAll(double horizon) {
        Map<StationState.QueueKey, Double> lineRates = new HashMap<>();
        Map<String, Double> predicted = new LinkedHashMap<>();
        for (StationState st : stations.values()) {
            predicted.put(st.id, predictWaiting(st, horizon, lineRates));
        }
        return predicted;
    }

    /**
     * {@link #predictWaiting(String, double)} for one station. {@code lineRates} memoises
     * {@link #lineBoardingRate}; it holds for one demand multiplier (one horizon) and one engine state, so callers
     * share it only within a single forecast pass.
     */
    private double predictWaiting(StationState st, double horizon, Map<StationState.QueueKey, Double> lineRates) {
        double mult = DemandProfile.multiplier(engine.simTime() + horizon / 2);
        double predicted = 0;
        for (StationState.QueueKey key : st.waiting.keySet()) {
            predicted += predictQueue(st, key, horizon, mult, lineRates);
        }
        return predicted + st.heldAtEntrance;
    }

    /**
     * Highest forecast over {@code horizon} seconds among the line's own platform queues, so overload on a crossing
     * line does not draw trains onto this one. Closed stations are left out: no train can relieve them.
     */
    double lineForecast(Line line, double horizon) {
        double mult = DemandProfile.multiplier(engine.simTime() + horizon / 2);
        Map<StationState.QueueKey, Double> lineRates = new HashMap<>();
        double worst = 0;
        for (String sid : line.allStationIds()) {
            if (closedStations.containsKey(sid)) {
                continue;
            }
            StationState st = stations.get(sid);
            double atStation = 0;
            for (StationState.QueueKey key : st.waiting.keySet()) {
                if (key.lineId().equals(line.id())) {
                    atStation += predictQueue(st, key, horizon, mult, lineRates);
                }
            }
            worst = Math.max(worst, atStation);
        }
        return worst;
    }

    /**
     * Highest forecast over {@code horizon} seconds of the passengers that trains of pattern {@code p} would take,
     * over the line's stations: a passenger bound for a branch only weighs on that branch's pattern, one bound for a
     * trunk station on every pattern. Closed stations are left out.
     */
    double patternForecast(Line line, ServicePattern p, double horizon) {
        double mult = DemandProfile.multiplier(engine.simTime() + horizon / 2);
        int bit = 1 << topo.patternsOf(line.id()).indexOf(p);
        Map<StationState.QueueKey, Double> lineRates = new HashMap<>();
        double worst = 0;
        for (String sid : line.allStationIds()) {
            if (closedStations.containsKey(sid)) {
                continue;
            }
            StationState st = stations.get(sid);
            double atStation = 0;
            for (StationState.QueueKey key : st.waiting.keySet()) {
                if (key.lineId().equals(line.id())) {
                    for (Map.Entry<Integer, Double> g
                            : predictQueueGroups(st, key, horizon, mult, lineRates).entrySet()) {
                        if ((g.getKey() & bit) != 0) {
                            atStation += g.getValue();
                        }
                    }
                }
            }
            worst = Math.max(worst, atStation);
        }
        return worst;
    }

    /**
     * Forecast for one platform queue of a station; see {@link #predictWaiting(String, double)}. On the trunk of a
     * branched line not every train takes every passenger: someone bound for the branch waits for a branch train.
     * The queue is therefore split by the set of service patterns that would board each passenger, and a train's
     * free space only relieves the groups its pattern boards, in proportion to their demand. On an unbranched line
     * every train boards everyone, so there is one group.
     */
    double predictQueue(StationState st, StationState.QueueKey key, double horizon, double mult,
                                Map<StationState.QueueKey, Double> lineRates) {
        double expected = 0;
        for (double left : predictQueueGroups(st, key, horizon, mult, lineRates).values()) {
            expected += left;
        }
        return expected;
    }

    /**
     * Forecast of one platform queue per group of passengers, keyed by the bit mask (over the line's service
     * patterns) of the patterns whose trains would board them; see {@link #predictQueue}.
     */
    Map<Integer, Double> predictQueueGroups(StationState st, StationState.QueueKey key, double horizon,
                                                    double mult, Map<StationState.QueueKey, Double> lineRates) {
        double rate = boardingRate(st, key, mult);
        Double memo = lineRates.get(key);
        double lineRate = memo != null ? memo : lineBoardingRate(key, mult);
        if (memo == null) {
            lineRates.put(key, lineRate);
        }
        // A train's spare room is shared by every station it serves in this direction, roughly in proportion
        // to demand, so this queue can only count on its share of it.
        double share = lineRate > 0 ? rate / lineRate : 0;
        Map<Integer, Double> demand = groupDemand(st, key, horizon, mult);
        Map<Integer, Double> relief = new HashMap<>();
        List<ServicePattern> own = topo.patternsOf(key.lineId());
        for (TrainState t : trains) {
            if (!t.lineId.equals(key.lineId())) {
                continue;
            }
            ServicePattern p = topo.pattern(t.patternId);
            int stop = nextCallStop(t, p, st.id, key.direction());
            if (stop < 0 || secondsUntilStop(t, p, stop) > horizon) {
                continue;
            }
            double residual = Math.max(0, t.capacity - passengersAboardAfter(t, p, stop)) * share;
            int bit = 1 << own.indexOf(p);
            double eligible = 0;
            for (Map.Entry<Integer, Double> g : demand.entrySet()) {
                if ((g.getKey() & bit) != 0) {
                    eligible += g.getValue();
                }
            }
            if (eligible <= 0) {
                continue;
            }
            for (Map.Entry<Integer, Double> g : demand.entrySet()) {
                if ((g.getKey() & bit) != 0) {
                    relief.merge(g.getKey(), residual * g.getValue() / eligible, Double::sum);
                }
            }
        }
        Map<Integer, Double> left = new TreeMap<>();
        for (Map.Entry<Integer, Double> g : demand.entrySet()) {
            left.put(g.getKey(), Math.max(0, g.getValue() - relief.getOrDefault(g.getKey(), 0.0)));
        }
        return left;
    }

    /**
     * Passengers expected in queue {@code key} over the horizon (waiting now plus arrivals), grouped by the set of
     * the line's service patterns whose trains would board them, as a bit mask over {@code patternsByLine}. Transfer
     * inflow is split like the passengers queueing now, or like new arrivals when the queue is empty.
     */
    private Map<Integer, Double> groupDemand(StationState st, StationState.QueueKey key, double horizon,
                                             double mult) {
        double[] queued = st.waiting.get(key);
        double[] arrivals = st.arrivalShare.getOrDefault(key, new double[queued.length]);
        double queuedTotal = StationState.sum(queued);
        double arrivalTotal = StationState.sum(arrivals);
        double perSecond = topo.station(st.id).baseArrivalsPerMinute() * mult / 60.0;
        double transfers = st.recentTransfers.getOrDefault(key, 0.0) / SimulationEngine.TRANSFER_RATE_WINDOW_SECONDS;
        List<ServicePattern> own = topo.patternsOf(key.lineId());
        List<boolean[]> boards = new ArrayList<>();
        int all = 0;
        for (int i = 0; i < own.size(); i++) {
            int stop = NetworkTopology.callingStop(own.get(i), st.id, key.direction());
            boards.add(stop < 0 ? null : topo.routes().boards(topo.routes().patternIndex(own.get(i).id()), stop));
            all |= stop < 0 ? 0 : 1 << i;
        }
        Map<Integer, Double> demand = new TreeMap<>();
        for (int d = 0; d < queued.length; d++) {
            double transferShare = queuedTotal > 0 ? queued[d] / queuedTotal
                    : arrivalTotal > 0 ? arrivals[d] / arrivalTotal : 0;
            double amount = queued[d] + (perSecond * arrivals[d] + transfers * transferShare) * horizon;
            if (amount <= 0) {
                continue;
            }
            int mask = 0;
            for (int i = 0; i < own.size(); i++) {
                if (boards.get(i) != null && boards.get(i)[d]) {
                    mask |= 1 << i;
                }
            }
            demand.merge(mask, amount, Double::sum);
        }
        if (queuedTotal <= 0 && arrivalTotal <= 0 && transfers > 0) {
            demand.merge(all, transfers * horizon, Double::sum); // nothing says where they go: any train will do
        }
        return demand;
    }

    /**
     * Expected passengers per second joining queues {@code key} over all of the line's stations, summed in the
     * line's station order so the result does not depend on which queue asked first.
     */
    private double lineBoardingRate(StationState.QueueKey key, double mult) {
        double lineRate = 0;
        for (String sid : topo.line(key.lineId()).allStationIds()) {
            lineRate += boardingRate(stations.get(sid), key, mult);
        }
        return lineRate;
    }

    /** Expected passengers per second joining queue {@code key} at a station (0 if it has no such queue). */
    private double boardingRate(StationState st, StationState.QueueKey key, double demandMultiplier) {
        if (!st.waiting.containsKey(key)) {
            return 0;
        }
        double newTrips = topo.station(st.id).baseArrivalsPerMinute() * demandMultiplier / 60.0
                * st.arrivalShare(key);
        double transfers = st.recentTransfers.getOrDefault(key, 0.0) / SimulationEngine.TRANSFER_RATE_WINDOW_SECONDS;
        return newTrips + transfers;
    }

    /** Loop stop at which {@code t} next calls at {@code stationId} ready to leave in {@code direction}. */
    int nextCallStop(TrainState t, ServicePattern p, String stationId, int direction) {
        double[] cum = topo.cumulativeStopSeconds(p.id());
        double total = cum[p.loopLength()];
        double pos = engine.loopPosition(t);
        double best = Double.MAX_VALUE;
        int bestStop = -1;
        for (int k = 0; k < p.loopLength(); k++) {
            if (p.stationAtStop(k).equals(stationId) && p.directionAtStop(k) == direction) {
                double d = cum[k] - pos;
                if (d <= 0) {
                    d += total;
                }
                if (d < best) {
                    best = d;
                    bestStop = k;
                }
            }
        }
        return bestStop;
    }

    /** Nominal seconds until {@code t} reaches loop stop {@code stop}, plus any time it is blocked. */
    double secondsUntilStop(TrainState t, ServicePattern p, int stop) {
        double[] cum = topo.cumulativeStopSeconds(p.id());
        double d = cum[stop] - engine.loopPosition(t);
        if (d <= 0) {
            d += cum[p.loopLength()];
        }
        return d + Math.max(0, t.blockedRemaining);
    }

    /**
     * Passengers currently on {@code t} who will still be aboard after it has called at loop stop {@code stop}
     * (everyone alighting at or before that stop frees their place).
     */
    double passengersAboardAfter(TrainState t, ServicePattern p, int stop) {
        int patternIdx = topo.routes().patternIndex(t.patternId);
        boolean[] aboard = new boolean[t.onboard.length];
        Arrays.fill(aboard, true);
        int k = t.stop;
        do {
            k = (k + 1) % p.loopLength();
            boolean[] stays = topo.routes().staysAboard(patternIdx, k);
            for (int d = 0; d < aboard.length; d++) {
                aboard[d] &= stays[d];
            }
        } while (k != stop);
        double remaining = 0;
        for (int d = 0; d < aboard.length; d++) {
            if (aboard[d]) {
                remaining += t.onboard[d];
            }
        }
        return remaining;
    }

    // ------------------------------------------------------------------ departure board

    /**
     * Departure board for a station: every train due to leave it within {@code horizon} seconds, in either
     * direction, with its timetabled and expected departure, soonest expected first. A train counts once per
     * call, at the first time it leaves the station. A closed station's board is empty: trains run through.
     */
    List<Departure> departures(String stationId, double horizon) {
        topo.station(stationId); // validate
        List<Departure> board = new ArrayList<>();
        if (closedStations.containsKey(stationId)) {
            return board; // trains run through without stopping
        }
        for (TrainState t : trains) {
            ServicePattern p = topo.pattern(t.patternId);
            double[] cum = topo.cumulativeStopSeconds(p.id());
            double loop = cum[p.loopLength()];
            int best = -1;
            double bestAhead = Double.MAX_VALUE;
            for (int k = 0; k < p.loopLength(); k++) {
                if (!p.stationAtStop(k).equals(stationId)) {
                    continue;
                }
                double ahead = cum[k] - cum[t.stop];
                boolean atPlatform = t.phase != TrainPhase.RUNNING && k == t.stop;
                if (ahead < 0 || (ahead == 0 && !atPlatform)) {
                    ahead += loop;
                }
                if (ahead < bestAhead) {
                    bestAhead = ahead;
                    best = k;
                }
            }
            if (best < 0) {
                continue;
            }
            double planned = engine.plannedDeparture(t) + bestAhead;
            double expected = bestAhead == 0
                    ? engine.simTime() + Math.max(0, t.blockedRemaining) + remainingAtPlatform(t)
                    : engine.simTime() + secondsUntilStop(t, p, best) + topo.nominalDwell(p, best);
            if (expected - engine.simTime() > horizon) {
                continue;
            }
            String towards = p.towardsStationId(p.positionAtStop(best), p.directionAtStop(best));
            board.add(new Departure(t.id, t.lineId, towards, planned, SimulationEngine.clock(planned), expected,
                    expected - planned));
        }
        board.sort(Comparator.comparingDouble(Departure::expectedTime));
        return board;
    }

    /** Seconds before a train standing at a platform is free to leave (ignoring signals). */
    private double remainingAtPlatform(TrainState t) {
        double remaining = t.phase == TrainPhase.WAITING_SIGNAL ? 0 : Math.max(0, t.phaseRemaining);
        if (!t.holdDecided && topo.pattern(t.patternId).isTimingStop(t.stop)) {
            remaining = Math.max(remaining, engine.plannedDeparture(t) - engine.simTime());
        }
        return remaining;
    }
}
