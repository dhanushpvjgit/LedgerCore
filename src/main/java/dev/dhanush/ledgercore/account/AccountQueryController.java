package dev.dhanush.ledgercore.account;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.Instant;
import java.util.UUID;

/** Read-only balance and statement queries. Timestamps are ISO-8601 instants, e.g. 2026-01-31T23:59:59Z. */
@RestController
@RequestMapping("/api/v1/accounts/{id}")
public class AccountQueryController {
    private final AccountBalanceService balances;

    public AccountQueryController(AccountBalanceService balances) {
        this.balances = balances;
    }

    /** Current balance, or the balance as of {@code asOf} when given. */
    @GetMapping("/balance")
    public AccountDtos.BalanceResponse balance(@PathVariable UUID id, @RequestParam(required = false) Instant asOf) {
        return balances.balance(id, asOf);
    }

    /** Statement for the half-open period [from, to). */
    @GetMapping("/statement")
    public AccountDtos.StatementResponse statement(@PathVariable UUID id, @RequestParam Instant from, @RequestParam Instant to) {
        return balances.statement(id, from, to);
    }
}
