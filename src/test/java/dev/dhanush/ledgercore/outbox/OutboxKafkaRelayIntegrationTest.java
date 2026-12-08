package dev.dhanush.ledgercore.outbox;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import static org.assertj.core.api.Assertions.assertThat;

/** End to end: journal posting -> outbox row -> relay -> Kafka -> idempotent consumer -> processed_events. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.admin.auto-create=true",
        "app.kafka.consumer-group=ledgercore-it-audit"
})
class OutboxKafkaRelayIntegrationTest extends PostgresIntegrationTestBase {

    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            KAFKA.start();
        }
    }

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired OutboxRelay relay;
    @Autowired OutboxRepository outboxRepository;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcTemplate jdbc;

    private static boolean waitFor(BooleanSupplier condition, long timeoutSeconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(250);
        }
        return condition.getAsBoolean();
    }

    @Test
    void postedEntryReachesTheConsumerExactlyOnceEvenWhenRedelivered() throws Exception {
        Account cash = TestData.account(accounts, "CASH", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        UUID entryId = TestData.fund(posting, cash, equity, "33.00").id();
        UUID eventId = jdbc.queryForObject("select id from outbox_events where aggregate_id = ?", UUID.class, entryId);

        // Relay: outbox row -> Kafka. The scheduler is effectively off in tests, so trigger it directly.
        assertThat(waitFor(() -> {
            relay.publishPending();
            return jdbc.queryForObject("select published_at is not null from outbox_events where id = ?", Boolean.class, eventId);
        }, 30)).isTrue();

        // Consumer: Kafka -> processed_events.
        assertThat(waitFor(() -> jdbc.queryForObject(
                "select count(*) from processed_events where event_id = ?", Integer.class, eventId) == 1, 30)).isTrue();

        // Simulate at-least-once redelivery of the same event.
        ProducerRecord<String, String> duplicate = new ProducerRecord<>("ledgercore.events", null, entryId.toString(), "{}");
        duplicate.headers().add(OutboxRelay.EVENT_ID_HEADER, eventId.toString().getBytes(StandardCharsets.UTF_8));
        duplicate.headers().add(OutboxRelay.EVENT_TYPE_HEADER, "JournalEntryPosted".getBytes(StandardCharsets.UTF_8));
        kafka.send(duplicate).get(10, TimeUnit.SECONDS);
        Thread.sleep(3000);

        assertThat(jdbc.queryForObject("select count(*) from processed_events where event_id = ?", Integer.class, eventId)).isEqualTo(1);
    }
}
