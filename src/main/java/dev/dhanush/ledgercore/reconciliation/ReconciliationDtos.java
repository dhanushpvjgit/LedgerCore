package dev.dhanush.ledgercore.reconciliation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReconciliationDtos {
    private ReconciliationDtos() {
    }

    public record RunSummary(UUID id, String triggeredBy, Instant startedAt, Instant finishedAt, int accountsChecked,
                             long entriesChecked, int discrepancyCount, ReconciliationStatus status) {
    }

    public record DiscrepancyView(UUID id, DiscrepancyType type, UUID accountId, UUID journalEntryId,
                                  BigDecimal expected, BigDecimal actual, String detail) {
    }

    public record RunDetail(RunSummary run, List<DiscrepancyView> discrepancies) {
    }
}
