package dev.dhanush.ledgercore.transfer;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class TransferDtos {
    private TransferDtos() {
    }

    public record Request(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @DecimalMin("0.0001") @Digits(integer = 15, fraction = 4) BigDecimal amount,
            @Size(max = 80) String reference) {
    }

    public record Response(UUID id, UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount,
                           String currency, String reference, TransferStatus status, String failureReason,
                           UUID journalEntryId, UUID reversalEntryId, Instant createdAt, Instant updatedAt) {
    }
}
