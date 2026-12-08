package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountBalanceService;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import dev.dhanush.ledgercore.transfer.TransferDtos;
import dev.dhanush.ledgercore.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ReconciliationIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired TransferService transfers;
    @Autowired AccountBalanceService balances;
    @Autowired ReconciliationService reconciliation;
    @Autowired JdbcTemplate jdbc;

    private Account a;
    private Account b;

    private void fundedAccountsWithATransfer() {
        a = TestData.account(accounts, "WALLET-A", AccountType.ASSET, "EUR");
        b = TestData.account(accounts, "WALLET-B", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        TestData.fund(posting, a, equity, "100.00");
        transfers.initiate(new TransferDtos.Request(a.getId(), b.getId(), new BigDecimal("40.00"), null),
                "tester", "key-" + UUID.randomUUID());
    }

    private BigDecimal snapshot(Account account) {
        return jdbc.queryForObject("select balance from account_balance_snapshots where id = ?", BigDecimal.class, account.getId());
    }

    private List<ReconciliationDtos.DiscrepancyView> forAccounts(ReconciliationDtos.RunDetail run, Account... of) {
        List<UUID> ids = java.util.Arrays.stream(of).map(Account::getId).toList();
        return run.discrepancies().stream().filter(d -> ids.contains(d.accountId())).toList();
    }

    @Test
    void snapshotsAreMaintainedInTheSameTransactionAsPostings() {
        fundedAccountsWithATransfer();

        assertThat(snapshot(a)).isEqualByComparingTo("60.00");
        assertThat(snapshot(b)).isEqualByComparingTo("40.00");
        assertThat(snapshot(a)).isEqualByComparingTo(balances.ledgerBalance(a.getId(), Instant.now()));
    }

    @Test
    void cleanAccountsProduceNoDiscrepancies() {
        fundedAccountsWithATransfer();

        ReconciliationDtos.RunDetail run = reconciliation.run("test");

        assertThat(forAccounts(run, a, b)).isEmpty();
        assertThat(run.run().accountsChecked()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void tamperedSnapshotIsDetectedAndPersisted() {
        fundedAccountsWithATransfer();
        jdbc.update("update account_balance_snapshots set balance = balance + 5 where id = ?", a.getId());
        try {
            ReconciliationDtos.RunDetail run = reconciliation.run("auditor");

            List<ReconciliationDtos.DiscrepancyView> drift = forAccounts(run, a);
            assertThat(drift).hasSize(1);
            assertThat(drift.get(0).type()).isEqualTo(DiscrepancyType.BALANCE_DRIFT);
            assertThat(drift.get(0).expected()).isEqualByComparingTo("60.00");
            assertThat(drift.get(0).actual()).isEqualByComparingTo("65.00");
            assertThat(forAccounts(run, b)).isEmpty();
            assertThat(run.run().status()).isEqualTo(ReconciliationStatus.DISCREPANCIES_FOUND);

            ReconciliationDtos.RunDetail stored = reconciliation.get(run.run().id());
            assertThat(stored.discrepancies()).hasSize(run.discrepancies().size());
            assertThat(stored.run().triggeredBy()).isEqualTo("auditor");
            assertThat(reconciliation.latest().stream().anyMatch(r -> r.id().equals(run.run().id()))).isTrue();
        } finally {
            jdbc.update("update account_balance_snapshots set balance = balance - 5 where id = ?", a.getId());
        }
    }
}
