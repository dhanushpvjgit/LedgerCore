package dev.dhanush.ledgercore.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Producer side of the transactional outbox.
 *
 * <p>{@link Propagation#MANDATORY} makes it impossible to record an event outside a business transaction:
 * the event row commits or rolls back together with the change it describes, so an event is never lost and
 * never published for a rolled-back change.
 */
@Service
public class OutboxService {
    private final OutboxRepository repository;
    private final ObjectMapper mapper;

    public OutboxService(OutboxRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("aggregateType", aggregateType);
        envelope.put("aggregateId", aggregateId.toString());
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("data", data);
        try {
            repository.save(new OutboxEvent(eventId, aggregateType, aggregateId, eventType, mapper.writeValueAsString(envelope)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Outbox payload cannot be serialised", e);
        }
        return eventId;
    }
}
