package com.metromind.infra;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.metromind.sim.HeadwayStrategy;
import com.metromind.sim.SimulationEngine;
import com.metromind.sim.TestNetworks;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class KafkaSnapshotPublisherTest {

    @Test
    @SuppressWarnings("unchecked")
    void publishesEachIncidentOnceEvenWhenTheClockStandsStill() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        KafkaSnapshotPublisher publisher = new KafkaSnapshotPublisher(kafka, new ObjectMapper());
        SimulationEngine engine = new SimulationEngine(TestNetworks.singleLine(), 8 * 3600, HeadwayStrategy.NO_CONTROL);
        engine.run(10, 1);
        publisher.onSnapshot(engine.snapshot());

        engine.injectDelay("L1-1", 120);
        publisher.onSnapshot(engine.snapshot());
        engine.injectDelay("L1-2", 60);
        publisher.onSnapshot(engine.snapshot());
        publisher.onSnapshot(engine.snapshot());

        verify(kafka, times(1)).send(eq(KafkaSnapshotPublisher.EVENTS_TOPIC), eq("L1-1"), anyString());
        verify(kafka, times(1)).send(eq(KafkaSnapshotPublisher.EVENTS_TOPIC), eq("L1-2"), anyString());
    }
}
