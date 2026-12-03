package com.metromind.kpi;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Runs {@link KpiRebuild KPI rebuilds} in the background: reading a few hours of telemetry back from Kafka takes
 * longer than an HTTP request should stay open, so a rebuild is submitted, returns a job id and is polled.
 * <p>
 * Only one rebuild runs at a time: two over overlapping ranges would race to overwrite the same minutes. A rebuild
 * may only cover minutes the live pipeline has already closed, because the live aggregator drops samples for those
 * and so can never overwrite a rebuilt minute; a minute still open live would be written by both. The last
 * {@value #RETAINED} jobs are kept in memory for polling.
 */
@Component
public class KpiRebuildJobs {

    static final int RETAINED = 10;

    public enum Status { QUEUED, RUNNING, SUCCEEDED, FAILED }

    /** Reading the backlog from the broker, then feeding the range through the aggregator. */
    public enum Phase { READING, AGGREGATING }

    /**
     * A rebuild as seen by a poller. {@code result} is set once it has {@link Status#SUCCEEDED}, {@code error} once
     * it has {@link Status#FAILED}. While reading, {@code messagesRead} counts up; the aggregation total is only
     * known once reading is done.
     */
    public record Job(String id, Status status, long fromMinute, long toMinute, Phase phase, long messagesRead,
                      long messagesAggregated, long messagesToAggregate, Instant submittedAt, Instant startedAt,
                      Instant finishedAt, KpiRebuild.Result result, String error) {

        public boolean finished() {
            return status == Status.SUCCEEDED || status == Status.FAILED;
        }
    }

    /** The request cannot be served in the current state: no backlog, a rebuild running, or minutes still open. */
    public static final class ConflictException extends IllegalStateException {
        ConflictException(String message) {
            super(message);
        }
    }

    private final Supplier<TelemetryBacklog> backlog;
    private final KpiStore store;
    private final Supplier<OptionalLong> lastClosedLive;
    private final ExecutorService executor;
    private final Clock clock;
    private final Map<String, Job> jobs = new LinkedHashMap<>();

    @Autowired
    public KpiRebuildJobs(ObjectProvider<TelemetryBacklog> backlog, KpiStore store, KpiRecorder live) {
        this(backlog::getIfAvailable, store, live::lastClosedMinute,
                Executors.newSingleThreadExecutor(Thread.ofPlatform().name("kpi-rebuild").daemon().factory()),
                Clock.systemUTC());
    }

    /** {@code backlog} may supply {@code null} when there is no broker to read from. */
    public KpiRebuildJobs(Supplier<TelemetryBacklog> backlog, KpiStore store, Supplier<OptionalLong> lastClosedLive,
                          ExecutorService executor, Clock clock) {
        this.backlog = backlog;
        this.store = store;
        this.lastClosedLive = lastClosedLive;
        this.executor = executor;
        this.clock = clock;
    }

    /**
     * Queues a rebuild of {@code [fromMinute, toMinute]} and returns the job as queued.
     *
     * @throws IllegalArgumentException if the range is invalid or too long
     * @throws ConflictException        if there is no telemetry backlog, another rebuild is still running, or the
     *                                  range reaches a minute the live pipeline has not closed yet
     */
    public Job submit(long fromMinute, long toMinute) {
        KpiRebuild.validate(fromMinute, toMinute);
        TelemetryBacklog source = backlog.get();
        if (source == null) {
            throw new ConflictException("KPIs can only be rebuilt from the Kafka telemetry topics, and Kafka is disabled");
        }
        OptionalLong closed = lastClosedLive.get();
        if (closed.isEmpty() || toMinute > closed.getAsLong()) {
            throw new ConflictException(closed.isEmpty()
                    ? "Live aggregation has not closed a minute yet; try again shortly"
                    : "Minute %d is still being aggregated live; the newest closed minute is %d"
                            .formatted(toMinute, closed.getAsLong()));
        }
        String id = UUID.randomUUID().toString();
        Job queued = new Job(id, Status.QUEUED, fromMinute, toMinute, Phase.READING, 0, 0, 0, clock.instant(), null,
                null, null, null);
        synchronized (jobs) {
            if (jobs.values().stream().anyMatch(j -> !j.finished())) {
                throw new ConflictException("A KPI rebuild is already running; wait for it to finish");
            }
            jobs.put(id, queued);
            // Every other job is finished here, so evicting the oldest never drops a running one.
            while (jobs.size() > RETAINED) {
                jobs.remove(jobs.keySet().iterator().next());
            }
        }
        executor.execute(() -> run(id, source, fromMinute, toMinute));
        return queued;
    }

    public Optional<Job> get(String id) {
        synchronized (jobs) {
            return Optional.ofNullable(jobs.get(id));
        }
    }

    /** Jobs still kept, newest first. */
    public List<Job> recent() {
        synchronized (jobs) {
            return new ArrayList<>(jobs.values()).reversed();
        }
    }

    private void run(String id, TelemetryBacklog source, long fromMinute, long toMinute) {
        update(id, j -> new Job(id, Status.RUNNING, j.fromMinute(), j.toMinute(), Phase.READING, 0, 0, 0,
                j.submittedAt(), clock.instant(), null, null, null));
        try {
            TelemetryBacklog.Snapshot snapshot = source.read(fromMinute, toMinute, read ->
                    update(id, j -> new Job(id, j.status(), j.fromMinute(), j.toMinute(), Phase.READING, read, 0, 0,
                            j.submittedAt(), j.startedAt(), null, null, null)));
            KpiRebuild.Result result = KpiRebuild.run(snapshot, fromMinute, toMinute, store,
                    (done, total) -> {
                        // Report every thousandth message: polling only needs a rough figure.
                        if (done % 1000 == 0 || done == total) {
                            update(id, j -> new Job(id, j.status(), j.fromMinute(), j.toMinute(), Phase.AGGREGATING,
                                    j.messagesRead(), done, total, j.submittedAt(), j.startedAt(), null, null, null));
                        }
                    });
            update(id, j -> new Job(id, Status.SUCCEEDED, j.fromMinute(), j.toMinute(), Phase.AGGREGATING,
                    snapshot.scanned(), result.messagesAggregated(), result.messagesAggregated(), j.submittedAt(),
                    j.startedAt(), clock.instant(), result, null));
        } catch (RuntimeException e) {
            update(id, j -> new Job(id, Status.FAILED, j.fromMinute(), j.toMinute(), j.phase(), j.messagesRead(),
                    j.messagesAggregated(), j.messagesToAggregate(), j.submittedAt(), j.startedAt(), clock.instant(),
                    null, String.valueOf(e.getMessage())));
        }
    }

    /** Replaces a job's state. Only finished jobs are ever evicted, so the job being run is always still held. */
    private void update(String id, UnaryOperator<Job> change) {
        synchronized (jobs) {
            jobs.computeIfPresent(id, (k, now) -> change.apply(now));
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
