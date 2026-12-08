package dev.dhanush.ledgercore.transfer;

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
@Table(name = "transfers")
public class Transfer extends BaseEntity {

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 64)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "source_account_id", nullable = false)
    private UUID sourceAccountId;

    @Column(name = "destination_account_id", nullable = false)
    private UUID destinationAccountId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 80)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransferStatus status;

    @Column(name = "failure_reason", length = 255)
    private String failureReason;

    @Column(name = "journal_entry_id")
    private UUID journalEntryId;

    @Column(name = "reversal_entry_id")
    private UUID reversalEntryId;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Transfer() {
    }

    public Transfer(String idempotencyKey, String requestHash, UUID sourceAccountId, UUID destinationAccountId,
                    BigDecimal amount, String currency, String reference, String createdBy) {
        super(UUID.randomUUID());
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.amount = amount;
        this.currency = currency;
        this.reference = reference;
        this.createdBy = createdBy;
        this.status = TransferStatus.PENDING;
        this.createdAt = now();
        this.updatedAt = this.createdAt;
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private void transitionTo(TransferStatus next) {
        this.status = next;
        this.updatedAt = now();
    }

    public void markReserved() { transitionTo(TransferStatus.RESERVED); }

    public void markPosted(UUID journalEntryId) {
        this.journalEntryId = journalEntryId;
        transitionTo(TransferStatus.POSTED);
    }

    public void markCompleted() { transitionTo(TransferStatus.COMPLETED); }

    public void markFailed(String reason) {
        this.failureReason = reason == null ? null : reason.substring(0, Math.min(reason.length(), 255));
        transitionTo(TransferStatus.FAILED);
    }

    public void markCompensated(UUID reversalEntryId) {
        this.reversalEntryId = reversalEntryId;
        transitionTo(TransferStatus.COMPENSATED);
    }

    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public UUID getSourceAccountId() { return sourceAccountId; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getReference() { return reference; }
    public TransferStatus getStatus() { return status; }
    public String getFailureReason() { return failureReason; }
    public UUID getJournalEntryId() { return journalEntryId; }
    public UUID getReversalEntryId() { return reversalEntryId; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
