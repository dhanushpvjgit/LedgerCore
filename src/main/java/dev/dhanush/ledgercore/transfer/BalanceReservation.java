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

/** Funds held on the source account while a transfer is in flight, so they cannot be spent twice. */
@Entity
@Table(name = "balance_reservations")
public class BalanceReservation extends BaseEntity {

    @Column(name = "transfer_id", nullable = false, unique = true)
    private UUID transferId;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BalanceReservation() {
    }

    public BalanceReservation(UUID transferId, UUID accountId, BigDecimal amount) {
        super(UUID.randomUUID());
        this.transferId = transferId;
        this.accountId = accountId;
        this.amount = amount;
        this.status = ReservationStatus.ACTIVE;
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
    }

    public void consume() {
        this.status = ReservationStatus.CONSUMED;
        this.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void release() {
        this.status = ReservationStatus.RELEASED;
        this.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getTransferId() { return transferId; }
    public UUID getAccountId() { return accountId; }
    public BigDecimal getAmount() { return amount; }
    public ReservationStatus getStatus() { return status; }
}
