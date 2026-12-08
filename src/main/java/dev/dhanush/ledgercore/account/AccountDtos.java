package dev.dhanush.ledgercore.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AccountDtos {
    private AccountDtos() {
    }

    public record CreateRequest(
            @NotBlank @Size(max = 40) String accountCode,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter upper-case ISO currency code") String currency,
            @NotNull AccountType accountType) {
    }

    public record Response(UUID id, String accountCode, String name, String currency,
                           AccountType accountType, AccountStatus status, long version, Instant createdAt) {
    }

    /** {@code reserved} and {@code available} are only filled for the current balance (no {@code asOf}). */
    public record BalanceResponse(UUID accountId, String currency, Instant asOf, BigDecimal ledgerBalance,
                                  BigDecimal reserved, BigDecimal available) {
    }

    public record StatementLine(Instant postedAt, UUID journalEntryId, String description, String reference,
                                BigDecimal debit, BigDecimal credit, BigDecimal runningBalance) {
    }

    /** Statement for the half-open period [from, to). */
    public record StatementResponse(UUID accountId, String accountCode, String currency, Instant from, Instant to,
                                    BigDecimal openingBalance, BigDecimal closingBalance,
                                    BigDecimal totalDebits, BigDecimal totalCredits, List<StatementLine> lines) {
    }
}
