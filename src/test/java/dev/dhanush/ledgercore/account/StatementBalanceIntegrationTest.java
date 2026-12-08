package dev.dhanush.ledgercore.account;

import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import dev.dhanush.ledgercore.transfer.TransferDtos;
import dev.dhanush.ledgercore.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class StatementBalanceIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired AccountBalanceService balances;
    @Autowired TransferService transfers;

    private Account a;
    private Account b;
    private Account equity;
    private Instant between;

    /** A funded with 100.00 at time t1, then (after `between`) 30.00 moved from A to B at time t2. */
    private void scenario() throws InterruptedException {
        a = TestData.account(accounts, "WALLET-A", AccountType.ASSET, "EUR");
        b = TestData.account(accounts, "WALLET-B", AccountType.ASSET, "EUR");
        equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        TestData.fund(posting, a, equity, "100.00");
        Thread.sleep(25);
        between = Instant.now();
        Thread.sleep(25);
        transfers.initiate(new TransferDtos.Request(a.getId(), b.getId(), new BigDecimal("30.00"), "rent"),
                "tester", "key-" + UUID.randomUUID());
    }

    @Test
    void fullStatementListsMovementsWithRunningBalance() throws Exception {
        scenario();

        AccountDtos.StatementResponse statement = balances.statement(a.getId(), Instant.EPOCH, Instant.now().plusSeconds(60));

        assertThat(statement.openingBalance()).isEqualByComparingTo("0");
        assertThat(statement.lines()).hasSize(2);
        assertThat(statement.lines().get(0).debit()).isEqualByComparingTo("100.00");
        assertThat(statement.lines().get(0).runningBalance()).isEqualByComparingTo("100.00");
        assertThat(statement.lines().get(1).credit()).isEqualByComparingTo("30.00");
        assertThat(statement.lines().get(1).runningBalance()).isEqualByComparingTo("70.00");
        assertThat(statement.totalDebits()).isEqualByComparingTo("100.00");
        assertThat(statement.totalCredits()).isEqualByComparingTo("30.00");
        assertThat(statement.closingBalance()).isEqualByComparingTo("70.00");
    }

    @Test
    void statementForALaterPeriodStartsFromTheCorrectOpeningBalance() throws Exception {
        scenario();

        AccountDtos.StatementResponse statement = balances.statement(a.getId(), between, Instant.now().plusSeconds(60));

        assertThat(statement.openingBalance()).isEqualByComparingTo("100.00");
        assertThat(statement.lines()).hasSize(1);
        assertThat(statement.closingBalance()).isEqualByComparingTo("70.00");
    }

    @Test
    void creditNormalAccountsGrowWithCredits() throws Exception {
        scenario();

        AccountDtos.StatementResponse statement = balances.statement(equity.getId(), Instant.EPOCH, Instant.now().plusSeconds(60));

        assertThat(statement.closingBalance()).isEqualByComparingTo("100.00");
        assertThat(balances.statement(b.getId(), Instant.EPOCH, Instant.now().plusSeconds(60)).closingBalance())
                .isEqualByComparingTo("30.00");
    }

    @Test
    void balanceAsOfAPastInstantIgnoresLaterPostings() throws Exception {
        scenario();

        AccountDtos.BalanceResponse past = balances.balance(a.getId(), between);
        AccountDtos.BalanceResponse current = balances.balance(a.getId(), null);

        assertThat(past.ledgerBalance()).isEqualByComparingTo("100.00");
        assertThat(past.reserved()).isNull();
        assertThat(current.ledgerBalance()).isEqualByComparingTo("70.00");
        assertThat(current.reserved()).isEqualByComparingTo("0");
        assertThat(current.available()).isEqualByComparingTo("70.00");
    }

    @Test
    void rejectsAnEmptyOrReversedPeriod() throws Exception {
        scenario();
        Instant now = Instant.now();
        assertThrows(BusinessRuleException.class, () -> balances.statement(a.getId(), now, now));
        assertThrows(BusinessRuleException.class, () -> balances.statement(a.getId(), now, now.minusSeconds(1)));
    }
}
