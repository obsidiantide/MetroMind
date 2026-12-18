package com.metromind.sim;

import com.metromind.network.Branch;
import com.metromind.network.Line;
import com.metromind.network.LineTrack;
import com.metromind.network.MetroNetwork;
import com.metromind.network.ServicePattern;
import com.metromind.network.Station;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The static side of a simulated network: lookups and nominal timings derived from a {@link MetroNetwork} once,
 * before the first tick, and never changed afterwards.
 *
 * <p>{@link SimulationEngine} keeps everything that moves (trains, queues, incidents, the depot) and reads the
 * network through this class. Because nothing here changes while the simulation runs, every copy of an engine
 * made for a what-if run shares one instance instead of copying a dozen maps.
 *
 * <p>Immutable once built, so safe to share; the arrays returned by {@link #cumulativeStopSeconds(String)} must
 * not be modified by callers.
 */
final class NetworkTopology {

    /**
     * A flat junction: a train running from {@code junctionId} to the branch's first station
     * {@code branchFirstId} crosses the track that main-route trains run on from {@code mainNextId} back into the
     * junction, and occupies the crossing for its first {@code seconds}; a main-route train occupies it for its
     * last {@code seconds} before the junction platform.
     */
    record FlatCrossing(String lineId, String junctionId, String branchFirstId, String mainNextId,
                        double seconds) {
        String key() {
            return lineId + "@" + junctionId;
        }
    }

    private final MetroNetwork network;
    private final double nominalDwell;
    /**
     * The network's stations by id. {@link MetroNetwork#station(String)} scans the station list, which the forecast
     * and the demand step would otherwise do once per queue and tick.
     */
    private final Map<String, Station> stationIndex = new HashMap<>();
    private final Map<String, Line> lines = new LinkedHashMap<>();
    /** Service patterns by id, in network order; a train's loop stops index the pattern it follows. */
    private final Map<String, ServicePattern> patterns = new LinkedHashMap<>();
    private final Map<String, List<ServicePattern>> patternsByLine = new LinkedHashMap<>();
    /** Per service pattern: nominal seconds from loop stop 0 to each stop, run plus dwell (last = whole loop). */
    private final Map<String, double[]> cumulativeStopSeconds = new LinkedHashMap<>();
    /**
     * Track alignments of each line, main route first, then its branches, where the network file gives them; trains
     * elsewhere run on the chord between stations.
     */
    private final Map<String, List<LineTrack>> tracks = new LinkedHashMap<>();
    /** Lines calling at each station, in network order. */
    private final Map<String, List<String>> linesByStation = new LinkedHashMap<>();
    /** Stations next to each station on any line, in network order; where a closed station's passengers go. */
    private final Map<String, List<String>> neighbours = new LinkedHashMap<>();
    /** Last station of each branched line's shared trunk: the first junction along its main route. */
    private final Map<String, String> trunkEnds = new LinkedHashMap<>();
    /** Flat junctions of every line, where trains leaving for a branch cross the opposite main track. */
    private final List<FlatCrossing> flatCrossings = new ArrayList<>();
    private final RoutePlanner routes;
    private final OdMatrix od;

    /**
     * @param nominalDwell dwell the timetable allows at an ordinary stop, before crew changes
     */
    NetworkTopology(MetroNetwork network, double nominalDwell) {
        this.network = network;
        this.nominalDwell = nominalDwell;
        network.stations().forEach(st -> stationIndex.put(st.id(), st));
        for (Line line : network.lines()) {
            lines.put(line.id(), line);
            patternsByLine.put(line.id(), line.patterns());
            line.stationIds().stream()
                    .filter(id -> line.branches().stream().anyMatch(b -> b.junctionStationId().equals(id)))
                    .findFirst().ifPresent(junction -> trunkEnds.put(line.id(), junction));
            for (Branch b : line.branches()) {
                if (b.flatJunction()) {
                    String mainNext = line.stationIds().get(line.stationIds().indexOf(b.junctionStationId()) + 1);
                    flatCrossings.add(new FlatCrossing(line.id(), b.junctionStationId(), b.stationIds().get(0),
                            mainNext, b.crossingSeconds()));
                }
            }
            for (ServicePattern p : line.patterns()) {
                patterns.put(p.id(), p);
                double[] cum = new double[p.loopLength() + 1];
                for (int k = 0; k < p.loopLength(); k++) {
                    cum[k + 1] = cum[k] + nominalDwell(p, k) + p.runSecondsFromStop(k);
                }
                cumulativeStopSeconds.put(p.id(), cum);
            }
            List<LineTrack> own = new ArrayList<>();
            Optional.ofNullable(LineTrack.of(line, network)).ifPresent(own::add);
            line.branches().forEach(b -> Optional.ofNullable(LineTrack.of(b, network)).ifPresent(own::add));
            tracks.put(line.id(), List.copyOf(own));
            for (String sid : line.allStationIds()) {
                linesByStation.computeIfAbsent(sid, k -> new ArrayList<>()).add(line.id());
            }
        }
        for (Station s : network.stations()) {
            List<String> adjacent = new ArrayList<>();
            for (Station other : network.stations()) {
                boolean next = patterns.values().stream().anyMatch(p ->
                        p.sectionBetween(p.stationIds().indexOf(s.id()), p.stationIds().indexOf(other.id())) >= 0);
                if (next) {
                    adjacent.add(other.id());
                }
            }
            neighbours.put(s.id(), List.copyOf(adjacent));
        }
        this.routes = new RoutePlanner(network, nominalDwell);
        this.od = new OdMatrix(network, routes);
    }

    MetroNetwork network() {
        return network;
    }

    RoutePlanner routes() {
        return routes;
    }

    OdMatrix od() {
        return od;
    }

    /** The station {@code id}, as {@link MetroNetwork#station(String)} gives it (same error for an unknown id). */
    Station station(String id) {
        Station s = stationIndex.get(id);
        if (s == null) {
            throw new IllegalArgumentException("Unknown station " + id);
        }
        return s;
    }

    String stationName(String stationId) {
        return station(stationId).name();
    }

    boolean hasLine(String lineId) {
        return lines.containsKey(lineId);
    }

    /** The line {@code lineId}, or null if the network has none by that id. */
    Line line(String lineId) {
        return lines.get(lineId);
    }

    /** Every line, in network order. */
    Collection<Line> lines() {
        return lines.values();
    }

    /** Every line id, in network order. */
    Set<String> lineIds() {
        return lines.keySet();
    }

    /** The service pattern {@code patternId}, or null. */
    ServicePattern pattern(String patternId) {
        return patterns.get(patternId);
    }

    /** Every service pattern, in network order. */
    Collection<ServicePattern> patterns() {
        return patterns.values();
    }

    /** Service patterns of line {@code lineId}, main pattern first, or null for an unknown line. */
    List<ServicePattern> patternsOf(String lineId) {
        return patternsByLine.get(lineId);
    }

    /** Nominal seconds from loop stop 0 to each stop of pattern {@code patternId}; the last entry is the loop. */
    double[] cumulativeStopSeconds(String patternId) {
        return cumulativeStopSeconds.get(patternId);
    }

    /** Nominal time round a pattern's loop, dwells included. */
    double loopTotal(ServicePattern p) {
        return cumulativeStopSeconds.get(p.id())[p.loopLength()];
    }

    /**
     * Dwell the timetable allows at stop {@code k} of {@code p}: the nominal dwell, plus the line's crew-change
     * time where drivers swap (see {@link Line#crewChangeStationIds()}).
     */
    double nominalDwell(ServicePattern p, int k) {
        return nominalDwell + lines.get(p.lineId()).crewChangeSecondsAt(p.stationAtStop(k));
    }

    /** Track alignments of line {@code lineId}, main route first; empty where the network file gives none. */
    List<LineTrack> tracks(String lineId) {
        return tracks.get(lineId);
    }

    /** Lines calling at {@code stationId}, in network order (empty for a station no line serves). */
    List<String> linesAt(String stationId) {
        return linesByStation.getOrDefault(stationId, List.of());
    }

    /** Stations next to {@code stationId} on any line, in network order. */
    List<String> neighbours(String stationId) {
        return neighbours.get(stationId);
    }

    /** Last station of line {@code lineId}'s shared trunk, or null if the line has no branches. */
    String trunkEnd(String lineId) {
        return trunkEnds.get(lineId);
    }

    boolean hasFlatCrossings() {
        return !flatCrossings.isEmpty();
    }

    /**
     * The flat crossing a run from {@code from} to {@code to} on line {@code lineId} uses, or null: as the train
     * leaving for the branch ({@code diverging}) or as the main-route train running into the junction.
     */
    FlatCrossing crossing(String lineId, String from, String to, boolean diverging) {
        for (FlatCrossing c : flatCrossings) {
            if (c.lineId().equals(lineId) && (diverging
                    ? c.junctionId().equals(from) && c.branchFirstId().equals(to)
                    : c.mainNextId().equals(from) && c.junctionId().equals(to))) {
                return c;
            }
        }
        return null;
    }

    /** Loop stop of {@code p} at which trains call at {@code stationId} leaving in {@code direction}, or -1. */
    static int callingStop(ServicePattern p, String stationId, int direction) {
        for (int k = 0; k < p.loopLength(); k++) {
            if (p.directionAtStop(k) == direction && p.stationAtStop(k).equals(stationId)) {
                return k;
            }
        }
        return -1;
    }

    /**
     * Stations of line {@code lineId} from {@code from} to {@code to}, ends included, along the first service
     * pattern that has both: between them on an ordinary line or branch, round the ring in its direction on a ring.
     */
    List<String> stretch(String lineId, String from, String to) {
        if (from.equals(to)) {
            throw new IllegalArgumentException("A dead feeder section needs two different stations");
        }
        for (ServicePattern p : patternsByLine.get(lineId)) {
            List<String> ids = p.stationIds();
            int a = ids.indexOf(from);
            int b = ids.indexOf(to);
            if (a < 0 || b < 0) {
                continue;
            }
            if (!p.ring()) {
                return List.copyOf(ids.subList(Math.min(a, b), Math.max(a, b) + 1));
            }
            List<String> walk = new ArrayList<>();
            for (int i = a; ; i = (i + 1) % ids.size()) {
                walk.add(ids.get(i));
                if (i == b) {
                    return walk;
                }
            }
        }
        throw new IllegalArgumentException(
                "Stations %s and %s are not both on line %s".formatted(from, to, lineId));
    }
}
