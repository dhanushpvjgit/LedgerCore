package dev.dhanush.ledgercore.balance;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.journal.JournalEntry;
import dev.dhanush.ledgercore.journal.JournalLine;
import dev.dhanush.ledgercore.journal.PostingDirection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;

/**
 * Keeps {@code account_balance_snapshots} in step with the journal. It runs inside the posting transaction
 * (MANDATORY) while the affected account rows are already locked, so updates to one snapshot are serialised.
 */
@Service
public class AccountBalanceProjectionService {
    private final AccountBalanceSnapshotRepository snapshots;

    public AccountBalanceProjectionService(AccountBalanceSnapshotRepository snapshots) {
        this.snapshots = snapshots;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(JournalEntry entry) {
        for (JournalLine line : entry.getLines()) {
            Account account = line.getAccount();
            boolean increases = account.getAccountType().isDebitNormal()
                    ? line.getDirection() == PostingDirection.DEBIT
                    : line.getDirection() == PostingDirection.CREDIT;
            BigDecimal delta = increases ? line.getAmount() : line.getAmount().negate();
            AccountBalanceSnapshot snapshot = snapshots.findById(account.getId())
                    .orElseGet(() -> new AccountBalanceSnapshot(account.getId()));
            snapshot.add(delta);
            snapshots.save(snapshot);
        }
    }
}
