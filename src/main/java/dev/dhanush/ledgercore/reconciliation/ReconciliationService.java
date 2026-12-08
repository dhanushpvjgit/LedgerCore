package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.balance.AccountBalanceSnapshotRepository;
import dev.dhanush.ledgercore.common.NotFoundException;
import dev.dhanush.ledgercore.journal.JournalEntryRepository;
import dev.dhanush.ledgercore.journal.JournalLineRepository;
import dev.dhanush.ledgercore.journal.PostingDirection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recomputes every balance from the journal and compares it with the stored snapshots.
 * It reports (and persists) three kinds of problems: snapshot drift, unbalanced entries and a trial-balance
 * mismatch. It never changes ledger data. The run executes at REPEATABLE READ, so all queries see one
 * consistent snapshot and a posting that commits mid-run cannot cause a false alarm.
 */
@Service
public class ReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final AccountRepository accounts;
    private final JournalLineRepository lines;
    private final JournalEntryRepository entries;
    private final AccountBalanceSnapshotRepository snapshots;
    private final ReconciliationRunRepository runs;
    private final ReconciliationDiscrepancyRepository discrepancies;

    public ReconciliationService(AccountRepository accounts, JournalLineRepository lines, JournalEntryRepository entries,
                                 AccountBalanceSnapshotRepository snapshots, ReconciliationRunRepository runs,
                                 ReconciliationDiscrepancyRepository discrepancies) {
        this.accounts = accounts;
        this.lines = lines;
        this.entries = entries;
        this.snapshots = snapshots;
        this.runs = runs;
        this.discrepancies = discrepancies;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ReconciliationDtos.RunDetail run(String triggeredBy) {
        ReconciliationRun run = new ReconciliationRun(triggeredBy, Instant.now());
        List<Account> allAccounts = accounts.findAll();

        // Net debits per account, recomputed from the journal.
        Map<UUID, BigDecimal> netDebits = new HashMap<>();
        for (Object[] row : lines.totalsByAccountAndDirection()) {
            UUID accountId = (UUID) row[0];
            PostingDirection direction = (PostingDirection) row[1];
            BigDecimal total = (BigDecimal) row[2];
            netDebits.merge(accountId, direction == PostingDirection.DEBIT ? total : total.negate(), BigDecimal::add);
        }
        Map<UUID, BigDecimal> stored = new HashMap<>();
        snapshots.findAll().forEach(s -> stored.put(s.getId(), s.getBalance()));

        List<ReconciliationDiscrepancy> found = new ArrayList<>();
        for (Account account : allAccounts) {
            BigDecimal net = netDebits.getOrDefault(account.getId(), BigDecimal.ZERO);
            BigDecimal expected = account.getAccountType().isDebitNormal() ? net : net.negate();
            BigDecimal actual = stored.getOrDefault(account.getId(), BigDecimal.ZERO);
            if (expected.compareTo(actual) != 0) {
                found.add(ReconciliationDiscrepancy.balanceDrift(run.getId(), account.getId(), account.getAccountCode(), expected, actual));
            }
        }

        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (Object[] row : lines.totalsByDirection()) {
            BigDecimal total = (BigDecimal) row[1];
            if (row[0] == PostingDirection.DEBIT) {
                debits = debits.add(total);
            } else {
                credits = credits.add(total);
            }
        }
        if (debits.compareTo(credits) != 0) {
            found.add(ReconciliationDiscrepancy.trialBalance(run.getId(), debits, credits));
        }

        for (UUID entryId : lines.unbalancedEntryIds(PostingDirection.DEBIT)) {
            found.add(ReconciliationDiscrepancy.unbalancedEntry(run.getId(), entryId));
        }

        run.finish(Instant.now(), allAccounts.size(), entries.count(), found.size());
        runs.save(run);
        discrepancies.saveAll(found);

        if (found.isEmpty()) {
            log.info("Reconciliation {} clean: {} accounts checked", run.getId(), allAccounts.size());
        } else {
            log.error("Reconciliation {} found {} discrepancies", run.getId(), found.size());
        }
        return detail(run, found);
    }

    @Transactional(readOnly = true)
    public ReconciliationDtos.RunDetail get(UUID runId) {
        ReconciliationRun run = runs.findById(runId)
                .orElseThrow(() -> new NotFoundException("Reconciliation run not found: " + runId));
        return detail(run, discrepancies.findByRunIdOrderByCreatedAtAsc(runId));
    }

    @Transactional(readOnly = true)
    public List<ReconciliationDtos.RunSummary> latest() {
        return runs.findTop20ByOrderByStartedAtDesc().stream().map(ReconciliationService::summary).toList();
    }

    private static ReconciliationDtos.RunDetail detail(ReconciliationRun run, List<ReconciliationDiscrepancy> found) {
        return new ReconciliationDtos.RunDetail(summary(run), found.stream()
                .map(d -> new ReconciliationDtos.DiscrepancyView(d.getId(), d.getType(), d.getAccountId(),
                        d.getJournalEntryId(), d.getExpected(), d.getActual(), d.getDetail()))
                .toList());
    }

    private static ReconciliationDtos.RunSummary summary(ReconciliationRun r) {
        return new ReconciliationDtos.RunSummary(r.getId(), r.getTriggeredBy(), r.getStartedAt(), r.getFinishedAt(),
                r.getAccountsChecked(), r.getEntriesChecked(), r.getDiscrepancyCount(), r.getStatus());
    }
}
