package dev.dhanush.ledgercore.reconciliation;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReconciliationRunRepository extends JpaRepository<ReconciliationRun, UUID> {
    List<ReconciliationRun> findTop20ByOrderByStartedAtDesc();

    Optional<ReconciliationRun> findTopByOrderByStartedAtDesc();
}
