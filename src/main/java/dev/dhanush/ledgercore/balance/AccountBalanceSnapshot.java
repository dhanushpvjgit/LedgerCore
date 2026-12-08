package dev.dhanush.ledgercore.balance;

import dev.dhanush.ledgercore.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Current balance of one account, in the account's normal direction. Its id is the account id. */
@Entity
@Table(name = "account_balance_snapshots")
public class AccountBalanceSnapshot extends BaseEntity {

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AccountBalanceSnapshot() {
    }

    public AccountBalanceSnapshot(UUID accountId) {
        super(accountId);
        this.balance = BigDecimal.ZERO;
        this.updatedAt = now();
    }

    public void add(BigDecimal delta) {
        this.balance = this.balance.add(delta);
        this.updatedAt = now();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public BigDecimal getBalance() { return balance; }
    public Instant getUpdatedAt() { return updatedAt; }
}
