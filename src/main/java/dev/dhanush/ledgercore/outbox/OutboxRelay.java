package dev.dhanush.ledgercore.outbox;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Relays committed outbox rows to Kafka (at-least-once).
 *
 * <p>A batch is claimed with {@code FOR UPDATE SKIP LOCKED}, sent one event at a time, and each event is only
 * marked published after the broker acknowledged it. On the first failure the batch stops, so a poison
 * message cannot be skipped and later events do not overtake it. If the process dies after a send but before the
 * commit, the event is sent again; consumers de-duplicate on the {@code event-id} header.
 *
 * <p>The Kafka key is the aggregate id, so events of one aggregate stay on one partition and keep their order.
 */
@Component
public class OutboxRelay {
    public static final String EVENT_ID_HEADER = "event-id";
    public static final String EVENT_TYPE_HEADER = "event-type";

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final int batchSize;
    private final long sendTimeoutMs;

    public OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafka,
                       @Value("${app.kafka.topic:ledgercore.events}") String topic,
                       @Value("${app.outbox.batch-size:100}") int batchSize,
                       @Value("${app.outbox.send-timeout-ms:10000}") long sendTimeoutMs) {
        this.repository = repository;
        this.kafka = kafka;
        this.topic = topic;
        this.batchSize = batchSize;
        this.sendTimeoutMs = sendTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${app.outbox.fixed-delay-ms:1000}")
    @Transactional
    public int publishPending() {
        List<OutboxEvent> batch = repository.lockNextBatch(batchSize);
        int published = 0;
        for (OutboxEvent event : batch) {
            try {
                ProducerRecord<String, String> record =
                        new ProducerRecord<>(topic, null, event.getAggregateId().toString(), event.getPayload());
                record.headers().add(EVENT_ID_HEADER, event.getId().toString().getBytes(StandardCharsets.UTF_8));
                record.headers().add(EVENT_TYPE_HEADER, event.getEventType().getBytes(StandardCharsets.UTF_8));
                kafka.send(record).get(sendTimeoutMs, TimeUnit.MILLISECONDS);
                event.markPublished(Instant.now());
                published++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                event.markFailed("interrupted");
                break;
            } catch (Exception e) {
                event.markFailed(e.getClass().getSimpleName() + ": " + e.getMessage());
                log.warn("Outbox event {} could not be published (attempt {}): {}", event.getId(), event.getAttempts(), e.toString());
                break;
            }
        }
        if (published > 0) {
            log.debug("Published {} outbox events", published);
        }
        return published;
    }
}
