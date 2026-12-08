package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.balance.AccountBalanceSnapshot;
import dev.dhanush.ledgercore.balance.AccountBalanceSnapshotRepository;
import dev.dhanush.ledgercore.journal.JournalEntryRepository;
import dev.dhanush.ledgercore.journal.JournalLineRepository;
import dev.dhanush.ledgercore.journal.PostingDirection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock AccountRepository accounts;
    @Mock JournalLineRepository lines;
    @Mock JournalEntryRepository entries;
    @Mock AccountBalanceSnapshotRepository snapshots;
    @Mock ReconciliationRunRepository runs;
    @Mock ReconciliationDiscrepancyRepository discrepancies;
    @InjectMocks ReconciliationService service;

    private final Account cash = new Account("CASH", "Cash", "EUR", AccountType.ASSET);
    private final Account equity = new Account("EQ", "Equity", "EUR", AccountType.EQUITY);

    private static AccountBalanceSnapshot snapshot(Account account, String balance) {
        AccountBalanceSnapshot s = new AccountBalanceSnapshot(account.getId());
        s.add(new BigDecimal(balance));
        return s;
    }

    private static Object[] row(Object... values) {
        return values;
    }

    /** Ledger: 100.00 debited to cash, 100.00 credited to equity. */
    private void ledgerWithHundred(String cashSnapshot, String equitySnapshot) {
        when(accounts.findAll()).thenReturn(List.of(cash, equity));
        when(lines.totalsByAccountAndDirection()).thenReturn(List.<Object[]>of(
                row(cash.getId(), PostingDirection.DEBIT, new BigDecimal("100.00")),
                row(equity.getId(), PostingDirection.CREDIT, new BigDecimal("100.00"))));
        when(lines.totalsByDirection()).thenReturn(List.<Object[]>of(
                row(PostingDirection.DEBIT, new BigDecimal("100.00")),
                row(PostingDirection.CREDIT, new BigDecimal("100.00"))));
        when(snapshots.findAll()).thenReturn(List.of(snapshot(cash, cashSnapshot), snapshot(equity, equitySnapshot)));
    }

    @Test
    void cleanLedgerHasNoDiscrepancies() {
        ledgerWithHundred("100.00", "100.00");

        ReconciliationDtos.RunDetail result = service.run("test");

        assertEquals(ReconciliationStatus.CLEAN, result.run().status());
        assertEquals(0, result.discrepancies().size());
        assertEquals(2, result.run().accountsChecked());
    }

    @Test
    void detectsSnapshotDrift() {
        ledgerWithHundred("90.00", "100.00");

        ReconciliationDtos.RunDetail result = service.run("test");

        assertEquals(ReconciliationStatus.DISCREPANCIES_FOUND, result.run().status());
        assertEquals(1, result.discrepancies().size());
        ReconciliationDtos.DiscrepancyView drift = result.discrepancies().get(0);
        assertEquals(DiscrepancyType.BALANCE_DRIFT, drift.type());
        assertEquals(cash.getId(), drift.accountId());
        assertEquals(0, new BigDecimal("100.00").compareTo(drift.expected()));
        assertEquals(0, new BigDecimal("90.00").compareTo(drift.actual()));
    }

    @Test
    void aMissingSnapshotCountsAsZero() {
        when(accounts.findAll()).thenReturn(List.of(cash));
        when(lines.totalsByAccountAndDirection()).thenReturn(List.<Object[]>of(
                row(cash.getId(), PostingDirection.DEBIT, new BigDecimal("5.00"))));

        ReconciliationDtos.RunDetail result = service.run("test");

        assertEquals(1, result.discrepancies().size());
        assertEquals(DiscrepancyType.BALANCE_DRIFT, result.discrepancies().get(0).type());
    }

    @Test
    void detectsUnbalancedEntriesAndTrialBalanceMismatch() {
        UUID badEntry = UUID.randomUUID();
        ledgerWithHundred("100.00", "100.00");
        when(lines.totalsByDirection()).thenReturn(List.<Object[]>of(
                row(PostingDirection.DEBIT, new BigDecimal("101.00")),
                row(PostingDirection.CREDIT, new BigDecimal("100.00"))));
        when(lines.unbalancedEntryIds(PostingDirection.DEBIT)).thenReturn(List.of(badEntry));

        ReconciliationDtos.RunDetail result = service.run("test");

        assertEquals(2, result.discrepancies().size());
        assertEquals(DiscrepancyType.TRIAL_BALANCE, result.discrepancies().get(0).type());
        assertEquals(DiscrepancyType.UNBALANCED_ENTRY, result.discrepancies().get(1).type());
        assertEquals(badEntry, result.discrepancies().get(1).journalEntryId());
    }
}
