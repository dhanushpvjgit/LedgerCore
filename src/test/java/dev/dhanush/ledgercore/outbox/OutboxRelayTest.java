package dev.dhanush.ledgercore.outbox;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock OutboxRepository repository;
    @Mock KafkaTemplate<String, String> kafka;

    private OutboxRelay relay;

    @BeforeEach
    void setUp() {
        relay = new OutboxRelay(repository, kafka, "ledgercore.events", 100, 1000);
    }

    private OutboxEvent event(String type) {
        UUID aggregate = UUID.randomUUID();
        return new OutboxEvent(UUID.randomUUID(), "JournalEntry", aggregate, type, "{\"k\":\"v\"}");
    }

    @Test
    @SuppressWarnings("unchecked")
    void marksEventsPublishedAfterTheBrokerAcknowledges() {
        OutboxEvent first = event("A");
        OutboxEvent second = event("B");
        when(repository.lockNextBatch(100)).thenReturn(List.of(first, second));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.<SendResult<String, String>>completedFuture(null));

        int published = relay.publishPending();

        assertEquals(2, published);
        assertNotNull(first.getPublishedAt());
        assertNotNull(second.getPublishedAt());
        verify(kafka, times(2)).send(any(ProducerRecord.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsAtTheFirstFailureAndKeepsLaterEventsUntouched() {
        OutboxEvent first = event("A");
        OutboxEvent second = event("B");
        when(repository.lockNextBatch(100)).thenReturn(List.of(first, second));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(new RuntimeException("broker down")));

        int published = relay.publishPending();

        assertEquals(0, published);
        assertNull(first.getPublishedAt());
        assertEquals(1, first.getAttempts());
        assertNotNull(first.getLastError());
        assertEquals(0, second.getAttempts());
        verify(kafka, times(1)).send(any(ProducerRecord.class));
    }
}
