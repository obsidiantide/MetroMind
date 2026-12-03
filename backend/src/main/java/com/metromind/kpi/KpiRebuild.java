package com.metromind.kpi;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Re-aggregates a range of minutes from the retained telemetry backlog and overwrites them in the {@link KpiStore},
 * e.g. after a fix to the aggregation.
 * <p>
 * The live consumer has to cope with topics arriving at different speeds; a rebuild has the whole backlog in hand,
 * so it sorts the messages by simulated time first and feeds them through a fresh {@link KpiAggregator}. Using the
 * same aggregator keeps the definitions of every KPI in one place, and with the messages in order no sample is ever
 * late: the result is what a consumer without any lag would have stored. Messages with the same simulated time are
 * ordered by source and {@linkplain Telemetry#key() key} (the train), so the result depends only on which messages
 * the backlog holds, never on the order Kafka hands them over in.
 * <p>
 * Minutes the broker may already have trimmed in part are left alone: everything up to and including the minute of
 * the backlog's {@link TelemetryBacklog.Snapshot#completeFrom() first complete time}. Minutes for which the backlog
 * holds nothing are not written either, so a rebuild never replaces stored values with emptier ones.
 */
public final class KpiRebuild {

    /** Six simulated hours: the backlog of a range is held in memory while it is sorted. */
    public static final int MAX_MINUTES = 360;

    /**
     * What a rebuild did.
     *
     * @param fromMinute          first minute asked for
     * @param toMinute            last minute asked for
     * @param minutesRebuilt      minutes re-aggregated and overwritten
     * @param minutesIncomplete   minutes at the start of the range skipped because retention has trimmed them
     * @param messagesScanned     messages read from the backlog, in or out of range
     * @param messagesAggregated  messages fed into the aggregator
     * @param messagesMalformed   messages skipped because they could not be parsed
     * @param rebuilt             the minutes written, oldest first
     */
    public record Result(long fromMinute, long toMinute, int minutesRebuilt, long minutesIncomplete,
                         long messagesScanned, long messagesAggregated, long messagesMalformed,
                         List<Long> rebuilt) {
    }

    /** Told after each message fed into the aggregator. */
    @FunctionalInterface
    public interface Progress {
        void aggregated(long done, long total);
    }

    private static final Comparator<Telemetry> BY_SIM_TIME =
            Comparator.comparingDouble(Telemetry::simTime).thenComparing(Telemetry::source).thenComparing(Telemetry::key);

    private KpiRebuild() {
    }

    /** Checks that {@code [fromMinute, toMinute]} is a range a rebuild accepts. */
    public static void validate(long fromMinute, long toMinute) {
        if (fromMinute < 0) {
            throw new IllegalArgumentException("fromMinute must be >= 0");
        }
        if (toMinute < fromMinute) {
            throw new IllegalArgumentException("toMinute must not be before fromMinute");
        }
        if (toMinute - fromMinute + 1 > MAX_MINUTES) {
            throw new IllegalArgumentException("At most %d minutes can be rebuilt at once".formatted(MAX_MINUTES));
        }
    }

    /** Re-aggregates {@code [fromMinute, toMinute]} from {@code backlog} and saves every rebuilt minute. */
    public static Result run(TelemetryBacklog.Snapshot backlog, long fromMinute, long toMinute, KpiStore store,
                             Progress progress) {
        validate(fromMinute, toMinute);
        long firstComplete = Double.isFinite(backlog.completeFrom())
                ? Math.max(fromMinute, minuteOf(backlog.completeFrom()) + 1)
                : fromMinute;
        long incomplete = Math.min(firstComplete, toMinute + 1) - fromMinute;

        List<Telemetry> inRange = new ArrayList<>();
        for (Telemetry t : backlog.messages()) {
            long minute = minuteOf(t.simTime());
            if (minute >= firstComplete && minute <= toMinute) {
                inRange.add(t);
            }
        }
        inRange.sort(BY_SIM_TIME);

        KpiAggregator aggregator = new KpiAggregator();
        List<MinuteKpi> closed = new ArrayList<>();
        long done = 0;
        for (Telemetry t : inRange) {
            closed.addAll(t.feed(aggregator));
            progress.aggregated(++done, inRange.size());
        }
        closed.addAll(aggregator.flush());

        List<Long> rebuilt = new ArrayList<>(closed.size());
        for (MinuteKpi kpi : closed) {
            store.save(kpi);
            rebuilt.add(kpi.minute());
        }
        return new Result(fromMinute, toMinute, rebuilt.size(), incomplete, backlog.scanned(), inRange.size(),
                backlog.malformed(), List.copyOf(rebuilt));
    }

    static long minuteOf(double simTime) {
        return (long) Math.floor(simTime / 60);
    }
}
