package dev.dhanush.ledgercore.balance;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface AccountBalanceSnapshotRepository extends JpaRepository<AccountBalanceSnapshot, UUID> {
}
