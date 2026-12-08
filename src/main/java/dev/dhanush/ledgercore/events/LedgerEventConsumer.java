package dev.dhanush.ledgercore.events;

import dev.dhanush.ledgercore.outbox.OutboxRelay;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Idempotent consumer. Because the relay is at-least-once, the same event can arrive twice.
 * Each event id is inserted into {@code processed_events} in the same transaction as the handling logic;
 * a duplicate delivery inserts zero rows and is skipped.
 */
@Component
public class LedgerEventConsumer {
    private static final Logger log = LoggerFactory.getLogger(LedgerEventConsumer.class);

    private final JdbcTemplate jdbc;

    public LedgerEventConsumer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @KafkaListener(topics = "${app.kafka.topic:ledgercore.events}", groupId = "${app.kafka.consumer-group:ledgercore-audit}")
    @Transactional
    public void onEvent(ConsumerRecord<String, String> record) {
        UUID eventId = UUID.fromString(header(record, OutboxRelay.EVENT_ID_HEADER, null));
        String eventType = header(record, OutboxRelay.EVENT_TYPE_HEADER, "unknown");

        int inserted = jdbc.update(
                "insert into processed_events(event_id, event_type, processed_at) values (?, ?, now()) on conflict (event_id) do nothing",
                eventId, eventType);
        if (inserted == 0) {
            log.debug("Skipping duplicate delivery of event {}", eventId);
            return;
        }
        log.info("Handled {} event {} for aggregate {}", eventType, eventId, record.key());
    }

    private static String header(ConsumerRecord<String, String> record, String name, String fallback) {
        Header header = record.headers().lastHeader(name);
        if (header == null) {
            if (fallback == null) {
                throw new IllegalArgumentException("Missing required Kafka header: " + name);
            }
            return fallback;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
