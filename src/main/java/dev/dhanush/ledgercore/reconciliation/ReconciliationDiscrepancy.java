package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_discrepancies")
public class ReconciliationDiscrepancy extends BaseEntity {

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DiscrepancyType type;

    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "journal_entry_id")
    private UUID journalEntryId;

    @Column(precision = 19, scale = 4)
    private BigDecimal expected;

    @Column(precision = 19, scale = 4)
    private BigDecimal actual;

    @Column(nullable = false, length = 255)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ReconciliationDiscrepancy() {
    }

    private ReconciliationDiscrepancy(UUID runId, DiscrepancyType type, UUID accountId, UUID journalEntryId,
                                      BigDecimal expected, BigDecimal actual, String detail) {
        super(UUID.randomUUID());
        this.runId = runId;
        this.type = type;
        this.accountId = accountId;
        this.journalEntryId = journalEntryId;
        this.expected = expected;
        this.actual = actual;
        this.detail = detail.substring(0, Math.min(detail.length(), 255));
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public static ReconciliationDiscrepancy balanceDrift(UUID runId, UUID accountId, String accountCode,
                                                         BigDecimal expectedFromJournal, BigDecimal snapshot) {
        return new ReconciliationDiscrepancy(runId, DiscrepancyType.BALANCE_DRIFT, accountId, null,
                expectedFromJournal, snapshot,
                "Account " + accountCode + ": journal says " + expectedFromJournal.toPlainString()
                        + " but the stored balance is " + snapshot.toPlainString());
    }

    public static ReconciliationDiscrepancy unbalancedEntry(UUID runId, UUID journalEntryId) {
        return new ReconciliationDiscrepancy(runId, DiscrepancyType.UNBALANCED_ENTRY, null, journalEntryId, null, null,
                "Journal entry " + journalEntryId + " has unequal debits and credits");
    }

    public static ReconciliationDiscrepancy trialBalance(UUID runId, BigDecimal totalDebits, BigDecimal totalCredits) {
        return new ReconciliationDiscrepancy(runId, DiscrepancyType.TRIAL_BALANCE, null, null, totalDebits, totalCredits,
                "Trial balance: total debits " + totalDebits.toPlainString() + " differ from total credits " + totalCredits.toPlainString());
    }

    public UUID getRunId() { return runId; }
    public DiscrepancyType getType() { return type; }
    public UUID getAccountId() { return accountId; }
    public UUID getJournalEntryId() { return journalEntryId; }
    public BigDecimal getExpected() { return expected; }
    public BigDecimal getActual() { return actual; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
