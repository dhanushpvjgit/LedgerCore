package dev.dhanush.ledgercore.account;

import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.common.NotFoundException;
import dev.dhanush.ledgercore.journal.JournalLine;
import dev.dhanush.ledgercore.journal.JournalLineRepository;
import dev.dhanush.ledgercore.journal.PostingDirection;
import dev.dhanush.ledgercore.transfer.BalanceReservationRepository;
import dev.dhanush.ledgercore.transfer.ReservationStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Balances are always derived from the journal (the source of truth).
 * <pre>
 *   ledger balance    = debits - credits for debit-normal accounts (credits - debits otherwise)
 *   available balance = ledger balance - funds reserved by in-flight transfers
 * </pre>
 * "As of" queries use each entry's {@code posted_at}. An entry that commits late keeps its original timestamp,
 * so a past point in time can change slightly until all in-flight postings have committed; closing a period
 * would need period locks, which are out of scope.
 */
@Service
@Transactional(readOnly = true)
public class AccountBalanceService {
    static final int MAX_STATEMENT_LINES = 5000;

    private final AccountRepository accounts;
    private final JournalLineRepository lines;
    private final BalanceReservationRepository reservations;

    public AccountBalanceService(AccountRepository accounts, JournalLineRepository lines,
                                 BalanceReservationRepository reservations) {
        this.accounts = accounts;
        this.lines = lines;
        this.reservations = reservations;
    }

    /** Ledger balance counting journal entries posted at or before {@code asOf}. */
    public BigDecimal ledgerBalance(UUID accountId, Instant asOf) {
        Account account = account(accountId);
        BigDecimal debits = zeroIfNull(lines.sumUpTo(accountId, PostingDirection.DEBIT, asOf));
        BigDecimal credits = zeroIfNull(lines.sumUpTo(accountId, PostingDirection.CREDIT, asOf));
        return signed(account, debits, credits);
    }

    public BigDecimal reservedAmount(UUID accountId) {
        return zeroIfNull(reservations.sumByAccountAndStatus(accountId, ReservationStatus.ACTIVE));
    }

    public BigDecimal availableBalance(UUID accountId) {
        return ledgerBalance(accountId, Instant.now()).subtract(reservedAmount(accountId));
    }

    /** Balance as of a point in time; without {@code asOf} it is the current balance including reservations. */
    public AccountDtos.BalanceResponse balance(UUID accountId, Instant asOf) {
        Account account = account(accountId);
        if (asOf != null) {
            return new AccountDtos.BalanceResponse(accountId, account.getCurrency(), asOf,
                    ledgerBalance(accountId, asOf), null, null);
        }
        Instant now = Instant.now();
        BigDecimal ledger = ledgerBalance(accountId, now);
        BigDecimal reserved = reservedAmount(accountId);
        return new AccountDtos.BalanceResponse(accountId, account.getCurrency(), now, ledger, reserved, ledger.subtract(reserved));
    }

    /**
     * Statement for [from, to). Runs at REPEATABLE READ so the opening balance and the lines come from one
     * consistent snapshot, which guarantees opening + movements = closing.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AccountDtos.StatementResponse statement(UUID accountId, Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new BusinessRuleException("'from' must be before 'to'");
        }
        Account account = account(accountId);
        BigDecimal opening = signed(account,
                zeroIfNull(lines.sumBefore(accountId, PostingDirection.DEBIT, from)),
                zeroIfNull(lines.sumBefore(accountId, PostingDirection.CREDIT, from)));

        List<JournalLine> window = lines.findStatementLines(accountId, from, to);
        if (window.size() > MAX_STATEMENT_LINES) {
            throw new BusinessRuleException("Statement has more than " + MAX_STATEMENT_LINES + " lines; narrow the period");
        }

        BigDecimal running = opening;
        BigDecimal totalDebits = BigDecimal.ZERO;
        BigDecimal totalCredits = BigDecimal.ZERO;
        List<AccountDtos.StatementLine> result = new ArrayList<>();
        for (JournalLine line : window) {
            boolean debit = line.getDirection() == PostingDirection.DEBIT;
            BigDecimal debitAmount = debit ? line.getAmount() : BigDecimal.ZERO;
            BigDecimal creditAmount = debit ? BigDecimal.ZERO : line.getAmount();
            totalDebits = totalDebits.add(debitAmount);
            totalCredits = totalCredits.add(creditAmount);
            running = running.add(signed(account, debitAmount, creditAmount));
            result.add(new AccountDtos.StatementLine(line.getEntry().getPostedAt(), line.getEntry().getId(),
                    line.getEntry().getDescription(), line.getEntry().getReference(),
                    debitAmount, creditAmount, running));
        }
        return new AccountDtos.StatementResponse(accountId, account.getAccountCode(), account.getCurrency(), from, to,
                opening, running, totalDebits, totalCredits, result);
    }

    private Account account(UUID accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new NotFoundException("Account not found: " + accountId));
    }

    private static BigDecimal signed(Account account, BigDecimal debits, BigDecimal credits) {
        return account.getAccountType().isDebitNormal() ? debits.subtract(credits) : credits.subtract(debits);
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
