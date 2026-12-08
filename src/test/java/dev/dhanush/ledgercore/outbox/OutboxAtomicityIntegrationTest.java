package dev.dhanush.ledgercore.outbox;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.journal.JournalDtos;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.journal.PostingDirection;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The outbox row must commit or roll back together with the journal entry it describes. */
@Testcontainers(disabledWithoutDocker = true)
class OutboxAtomicityIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired OutboxService outbox;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private int outboxRows(UUID aggregateId) {
        return jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class, aggregateId);
    }

    private int journalRows(UUID entryId) {
        return jdbc.queryForObject("select count(*) from journal_entries where id = ?", Integer.class, entryId);
    }

    @Test
    void committedPostingWritesExactlyOneOutboxEvent() {
        Account cash = TestData.account(accounts, "CASH", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");

        UUID entryId = TestData.fund(posting, cash, equity, "75.00").id();

        assertThat(outboxRows(entryId)).isEqualTo(1);
        String type = jdbc.queryForObject("select event_type from outbox_events where aggregate_id = ?", String.class, entryId);
        String payload = jdbc.queryForObject("select payload from outbox_events where aggregate_id = ?", String.class, entryId);
        assertThat(type).isEqualTo("JournalEntryPosted");
        assertThat(payload).contains(entryId.toString());
        assertThat(jdbc.queryForObject("select published_at is null from outbox_events where aggregate_id = ?", Boolean.class, entryId)).isTrue();
    }

    @Test
    void rolledBackPostingLeavesNeitherJournalEntryNorOutboxEvent() {
        Account cash = TestData.account(accounts, "CASH", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        TransactionTemplate tx = new TransactionTemplate(txManager);
        UUID[] posted = new UUID[1];

        tx.executeWithoutResult(status -> {
            posted[0] = TestData.fund(posting, cash, equity, "10.00").id();
            status.setRollbackOnly();
        });

        assertThat(journalRows(posted[0])).isZero();
        assertThat(outboxRows(posted[0])).isZero();
    }

    @Test
    void rejectedPostingWritesNoOutboxEvent() {
        Account cash = TestData.account(accounts, "CASH", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        int before = jdbc.queryForObject("select count(*) from outbox_events", Integer.class);

        assertThrows(BusinessRuleException.class, () -> posting.post(new JournalDtos.PostRequest("bad", null, List.of(
                new JournalDtos.LineRequest(cash.getId(), PostingDirection.DEBIT, new BigDecimal("5.00"), null),
                new JournalDtos.LineRequest(equity.getId(), PostingDirection.CREDIT, new BigDecimal("4.00"), null))), "test"));

        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isEqualTo(before);
    }

    @Test
    void recordingAnEventOutsideATransactionIsRefused() {
        assertThrows(IllegalTransactionStateException.class,
                () -> outbox.record("Test", UUID.randomUUID(), "Orphan", java.util.Map.of("k", "v")));
    }
}
