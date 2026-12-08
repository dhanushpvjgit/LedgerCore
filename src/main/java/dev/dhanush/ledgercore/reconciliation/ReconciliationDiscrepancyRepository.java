package dev.dhanush.ledgercore.reconciliation;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ReconciliationDiscrepancyRepository extends JpaRepository<ReconciliationDiscrepancy, UUID> {
    List<ReconciliationDiscrepancy> findByRunIdOrderByCreatedAtAsc(UUID runId);
}
