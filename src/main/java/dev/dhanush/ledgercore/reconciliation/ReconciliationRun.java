package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRun extends BaseEntity {

    @Column(name = "triggered_by", nullable = false, length = 100)
    private String triggeredBy;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at", nullable = false)
    private Instant finishedAt;

    @Column(name = "accounts_checked", nullable = false)
    private int accountsChecked;

    @Column(name = "entries_checked", nullable = false)
    private long entriesChecked;

    @Column(name = "discrepancy_count", nullable = false)
    private int discrepancyCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ReconciliationStatus status;

    protected ReconciliationRun() {
    }

    public ReconciliationRun(String triggeredBy, Instant startedAt) {
        super(UUID.randomUUID());
        this.triggeredBy = triggeredBy;
        this.startedAt = startedAt.truncatedTo(ChronoUnit.MICROS);
        this.finishedAt = this.startedAt;
        this.status = ReconciliationStatus.CLEAN;
    }

    public void finish(Instant finishedAt, int accountsChecked, long entriesChecked, int discrepancyCount) {
        this.finishedAt = finishedAt.truncatedTo(ChronoUnit.MICROS);
        this.accountsChecked = accountsChecked;
        this.entriesChecked = entriesChecked;
        this.discrepancyCount = discrepancyCount;
        this.status = discrepancyCount == 0 ? ReconciliationStatus.CLEAN : ReconciliationStatus.DISCREPANCIES_FOUND;
    }

    public String getTriggeredBy() { return triggeredBy; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getAccountsChecked() { return accountsChecked; }
    public long getEntriesChecked() { return entriesChecked; }
    public int getDiscrepancyCount() { return discrepancyCount; }
    public ReconciliationStatus getStatus() { return status; }
}
