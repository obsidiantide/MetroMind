package com.metromind.kpi;

import java.util.List;

/**
 * The telemetry still retained by the message broker, read back from the start to rebuild KPIs. Implemented over
 * the Kafka topics by {@code KafkaTelemetryBacklog}; absent when Kafka is disabled.
 */
public interface TelemetryBacklog {

    /**
     * Reads every message retained up to now whose simulated time falls in {@code [fromMinute, toMinute]}, in any
     * order. {@code progress} is told how many messages have been read so far.
     */
    Snapshot read(long fromMinute, long toMinute, ReadProgress progress);

    /** Told how far reading the backlog has got. */
    @FunctionalInterface
    interface ReadProgress {
        void read(long messages);
    }

    /**
     * What the backlog held.
     *
     * @param messages      the messages in the requested range
     * @param scanned       messages read in total, in or out of range, including unreadable ones
     * @param malformed     messages skipped because they could not be parsed
     * @param completeFrom  simulated time from which the backlog is known to be complete: the latest first retained
     *                      message of any partition the broker has already trimmed by retention, or
     *                      {@code -Infinity} if nothing has been trimmed. Minutes starting before it may be missing
     *                      samples.
     */
    record Snapshot(List<Telemetry> messages, long scanned, long malformed, double completeFrom) {
        public Snapshot {
            messages = List.copyOf(messages);
        }
    }
}
