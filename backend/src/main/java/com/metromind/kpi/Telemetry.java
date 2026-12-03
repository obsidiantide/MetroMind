package com.metromind.kpi;

import com.metromind.sim.SimEvent;
import com.metromind.sim.SimulationSnapshot;

import java.util.List;

/**
 * One message of the telemetry stream, as read back from the retained Kafka backlog to {@link KpiRebuild rebuild}
 * per-minute KPIs. Each kind feeds the {@link KpiAggregator} exactly as the live consumer does.
 */
public sealed interface Telemetry {

    /** Simulated time the message describes. */
    double simTime();

    /** The aggregator source the message belongs to. */
    KpiAggregator.Source source();

    /**
     * Tells apart messages of one source at the same simulated time (the train of a position), so a rebuild can
     * put them in one fixed order: sums of doubles depend on the order they are added in.
     */
    String key();

    /** Feeds the message into {@code aggregator} and returns the minutes it closed. */
    List<MinuteKpi> feed(KpiAggregator aggregator);

    record Position(double simTime, SimulationSnapshot.TrainView train) implements Telemetry {
        @Override
        public KpiAggregator.Source source() {
            return KpiAggregator.Source.POSITIONS;
        }

        @Override
        public String key() {
            return train.id();
        }

        @Override
        public List<MinuteKpi> feed(KpiAggregator aggregator) {
            return aggregator.onPosition(simTime, train);
        }
    }

    record Metrics(double simTime, SimulationSnapshot.Metrics metrics) implements Telemetry {
        @Override
        public KpiAggregator.Source source() {
            return KpiAggregator.Source.METRICS;
        }

        @Override
        public String key() {
            return "";
        }

        @Override
        public List<MinuteKpi> feed(KpiAggregator aggregator) {
            return aggregator.onMetrics(simTime, metrics);
        }
    }

    record Event(SimEvent event) implements Telemetry {
        @Override
        public double simTime() {
            return event.simTime();
        }

        @Override
        public KpiAggregator.Source source() {
            return KpiAggregator.Source.EVENTS;
        }

        @Override
        public String key() {
            return event.type() + "/" + event.subjectId();
        }

        @Override
        public List<MinuteKpi> feed(KpiAggregator aggregator) {
            return aggregator.onEvent(event);
        }
    }
}
