package com.metromind.infra;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.metromind.infra.VersionedPayloads.Kind;
import com.metromind.kpi.Telemetry;
import com.metromind.kpi.TelemetryBacklog;
import com.metromind.sim.SimEvent;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Reads the retained telemetry topics back from the start for a {@link com.metromind.kpi.KpiRebuild KPI rebuild}.
 * <p>
 * It uses a consumer of its own that is assigned every partition directly rather than joining a group, and commits
 * nothing, so it never disturbs the live {@code metromind-kpi} group's offsets. The end offsets are fixed when
 * reading starts: telemetry the simulator writes meanwhile is left for the live consumer. Partitions are read in a
 * fixed order (positions, metrics, events; partition; offset) so the same backlog always yields the same list.
 * <p>
 * A partition whose first retained offset is above zero has lost older messages to retention. The simulated time of
 * its first retained message is where its data starts; the latest of those is reported as
 * {@link Snapshot#completeFrom()}.
 */
@Component
@ConditionalOnProperty(name = "metromind.kafka.enabled", havingValue = "true")
public class KafkaTelemetryBacklog implements TelemetryBacklog {

    private static final List<String> TOPICS = List.of(KafkaSnapshotPublisher.POSITIONS_TOPIC,
            KafkaSnapshotPublisher.METRICS_TOPIC, KafkaSnapshotPublisher.EVENTS_TOPIC);
    private static final Duration POLL = Duration.ofMillis(500);
    /** Give up if the broker returns nothing for this long while messages are still due. */
    private static final Duration STALL_TIMEOUT = Duration.ofSeconds(30);

    private final ConsumerFactory<String, String> consumers;
    private final VersionedPayloads payloads;

    public KafkaTelemetryBacklog(ConsumerFactory<String, String> consumers, ObjectMapper mapper) {
        this.consumers = consumers;
        this.payloads = new VersionedPayloads(mapper);
    }

    @Override
    public Snapshot read(long fromMinute, long toMinute, ReadProgress progress) {
        Properties props = new Properties();
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "5000");
        try (Consumer<String, String> consumer = consumers.createConsumer(null, "metromind-kpi-rebuild", null, props)) {
            List<TopicPartition> partitions = partitions(consumer);
            consumer.assign(partitions);
            Map<TopicPartition, Long> beginning = consumer.beginningOffsets(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            consumer.seekToBeginning(partitions);

            // Only messages in range are kept, so memory follows the range asked for, not the whole retention.
            List<Kept> kept = new ArrayList<>();
            Set<TopicPartition> started = new HashSet<>();
            double completeFrom = Double.NEGATIVE_INFINITY;
            long scanned = 0;
            long malformed = 0;
            long deadline = System.nanoTime() + STALL_TIMEOUT.toNanos();
            while (!caughtUp(consumer, partitions, end)) {
                long before = scanned;
                for (ConsumerRecord<String, String> r : consumer.poll(POLL)) {
                    TopicPartition tp = new TopicPartition(r.topic(), r.partition());
                    if (r.offset() >= end.get(tp)) {
                        continue;
                    }
                    scanned++;
                    Telemetry t = parse(r);
                    if (t == null) {
                        malformed++;
                        continue;
                    }
                    // A partition's records arrive in offset order, so the first readable one is its oldest.
                    if (started.add(tp) && beginning.getOrDefault(tp, 0L) > 0) {
                        completeFrom = Math.max(completeFrom, t.simTime());
                    }
                    long minute = (long) Math.floor(t.simTime() / 60);
                    if (minute >= fromMinute && minute <= toMinute) {
                        kept.add(new Kept(TOPICS.indexOf(r.topic()), r.partition(), r.offset(), t));
                    }
                }
                if (scanned > before) {
                    progress.read(scanned);
                    deadline = System.nanoTime() + STALL_TIMEOUT.toNanos();
                } else if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Kafka returned no telemetry for " + STALL_TIMEOUT.toSeconds()
                            + " s while reading the backlog");
                }
            }
            kept.sort(Comparator.comparingInt(Kept::topic).thenComparingInt(Kept::partition)
                    .thenComparingLong(Kept::offset));
            return new Snapshot(kept.stream().map(Kept::message).toList(), scanned, malformed, completeFrom);
        }
    }

    /** A message in range with where it came from, to put messages in a fixed order whatever order polls return. */
    private record Kept(int topic, int partition, long offset, Telemetry message) {
    }

    private Telemetry parse(ConsumerRecord<String, String> r) {
        try {
            return switch (r.topic()) {
                case KafkaSnapshotPublisher.POSITIONS_TOPIC -> {
                    var p = payloads.read(r.value(), Kind.POSITION, KafkaSnapshotPublisher.Position.class);
                    yield new Telemetry.Position(p.simTime(), p.train());
                }
                case KafkaSnapshotPublisher.METRICS_TOPIC -> {
                    var m = payloads.read(r.value(), Kind.NETWORK_METRICS, KafkaSnapshotPublisher.NetworkMetrics.class);
                    yield new Telemetry.Metrics(m.simTime(), m.metrics());
                }
                default -> new Telemetry.Event(payloads.read(r.value(), Kind.EVENT, SimEvent.class));
            };
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null;
        }
    }

    private static List<TopicPartition> partitions(Consumer<String, String> consumer) {
        List<TopicPartition> out = new ArrayList<>();
        for (String topic : TOPICS) {
            List<PartitionInfo> infos = consumer.partitionsFor(topic);
            if (infos != null) {
                infos.forEach(i -> out.add(new TopicPartition(i.topic(), i.partition())));
            }
        }
        return out;
    }

    private static boolean caughtUp(Consumer<String, String> consumer, List<TopicPartition> partitions,
                                    Map<TopicPartition, Long> end) {
        for (TopicPartition tp : partitions) {
            if (consumer.position(tp) < end.get(tp)) {
                return false;
            }
        }
        return true;
    }
}
