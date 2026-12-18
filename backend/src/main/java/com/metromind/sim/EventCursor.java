package com.metromind.sim;

import java.util.List;
import java.util.function.Consumer;

/**
 * Picks the events of a snapshot that a listener has not forwarded yet.
 *
 * <p>Every snapshot carries the engine's last {@code MAX_EVENTS} events, so a listener that streams events
 * (to Kafka, to the KPI recorder) has to skip the ones it already sent. Simulated time cannot tell them apart:
 * several events share a time, and an incident injected between two ticks, or while the simulation is paused, is
 * stamped with the time of the snapshot that was already published. The event log is append-only and holds the same
 * immutable {@link SimEvent} objects from one snapshot to the next, so the cursor remembers the last event it handed
 * out and returns everything after it. If that event has since been evicted from the log, everything still in it is
 * newer, so all of it is returned.
 *
 * <p>The cursor moves past an event only once the consumer has handled it, so if forwarding throws, that event and
 * the ones after it are offered again with the next snapshot.
 *
 * <p>Not thread-safe: one cursor belongs to one listener, which the simulation service calls from its tick thread.
 */
public final class EventCursor {

    private SimEvent last;

    /**
     * Hands {@code consumer} each event of {@code recent} (oldest first, as in a snapshot) that follows the last one
     * it handled, in order.
     */
    public void forEachFresh(List<SimEvent> recent, Consumer<SimEvent> consumer) {
        int from = 0;
        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i) == last) {
                from = i + 1;
                break;
            }
        }
        for (SimEvent e : recent.subList(from, recent.size())) {
            consumer.accept(e);
            last = e;
        }
    }
}
