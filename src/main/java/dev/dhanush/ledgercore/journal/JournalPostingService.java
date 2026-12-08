package dev.dhanush.ledgercore.journal;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountStatus;
import dev.dhanush.ledgercore.balance.AccountBalanceProjectionService;
import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.common.NotFoundException;
import dev.dhanush.ledgercore.outbox.OutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Validates and persists balanced journal entries.
 *
 * <p>Concurrency: every account touched by the entry is locked with a pessimistic write lock, in ascending
 * UUID order. Writers to the same account are therefore serialised, and because all writers acquire locks in
 * the same global order, two postings that touch the same pair of accounts in opposite directions cannot deadlock.
 *
 * <p>In the same transaction every posted entry also updates the balance snapshots and records a
 * {@code JournalEntryPosted} event in the outbox.
 */
@Service
@Transactional
public class JournalPostingService {
    private final AccountRepository accounts;
    private final JournalEntryRepository entries;
    private final OutboxService outbox;
    private final AccountBalanceProjectionService projection;

    public JournalPostingService(AccountRepository accounts, JournalEntryRepository entries, OutboxService outbox,
                                 AccountBalanceProjectionService projection) {
        this.accounts = accounts;
        this.entries = entries;
        this.outbox = outbox;
        this.projection = projection;
    }

    public JournalDtos.EntryResponse post(JournalDtos.PostRequest request, String actor) {
        if (request.lines() == null || request.lines().size() < 2) {
            throw new BusinessRuleException("At least two journal lines are required");
        }

        // 1. Cheap validation that needs no database access.
        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (JournalDtos.LineRequest line : request.lines()) {
            if (line.amount() == null || line.amount().signum() <= 0) {
                throw new BusinessRuleException("Amounts must be positive");
            }
            if (line.amount().stripTrailingZeros().scale() > 4) {
                throw new BusinessRuleException("Amounts support at most 4 decimal places");
            }
            if (line.direction() == null) {
                throw new BusinessRuleException("Posting direction is required");
            }
            if (line.direction() == PostingDirection.DEBIT) {
                debits = debits.add(line.amount());
            } else {
                credits = credits.add(line.amount());
            }
        }
        if (debits.compareTo(credits) != 0) {
            throw new BusinessRuleException("Debits must equal credits");
        }

        // 2. Lock all accounts in a deterministic order.
        Map<UUID, Account> locked = new HashMap<>();
        request.lines().stream().map(JournalDtos.LineRequest::accountId).distinct().sorted()
                .forEach(id -> locked.put(id, accounts.findByIdForUpdate(id)
                        .orElseThrow(() -> new NotFoundException("Account not found: " + id))));

        // 3. Validate account state now that the rows cannot change underneath us.
        String currency = null;
        for (JournalDtos.LineRequest line : request.lines()) {
            Account account = locked.get(line.accountId());
            if (account.getStatus() != AccountStatus.ACTIVE) {
                throw new BusinessRuleException("Inactive account cannot be posted: " + account.getAccountCode());
            }
            if (currency == null) {
                currency = account.getCurrency();
            } else if (!currency.equals(account.getCurrency())) {
                throw new BusinessRuleException("All lines must use one currency");
            }
        }

        JournalEntry entry = new JournalEntry(request.description().trim(), request.reference(), currency, actor);
        for (int i = 0; i < request.lines().size(); i++) {
            JournalDtos.LineRequest l = request.lines().get(i);
            entry.addLine(new JournalLine(locked.get(l.accountId()), i + 1, l.direction(), l.amount(), l.description()));
        }
        JournalEntry saved = entries.save(entry);
        projection.apply(saved);
        outbox.record("JournalEntry", saved.getId(), "JournalEntryPosted", eventData(saved));
        return map(saved);
    }

    /** Event payload; amounts are strings so no precision is lost in JSON. */
    private Map<String, Object> eventData(JournalEntry entry) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("journalEntryId", entry.getId().toString());
        data.put("description", entry.getDescription());
        data.put("reference", entry.getReference());
        data.put("currency", entry.getCurrency());
        data.put("postedAt", entry.getPostedAt().toString());
        data.put("postedBy", entry.getCreatedBy());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (JournalLine l : entry.getLines()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("accountId", l.getAccount().getId().toString());
            line.put("direction", l.getDirection().name());
            line.put("amount", l.getAmount().toPlainString());
            lines.add(line);
        }
        data.put("lines", lines);
        return data;
    }

    @Transactional(readOnly = true)
    public JournalDtos.EntryResponse get(UUID id) {
        return entries.findById(id).map(this::map)
                .orElseThrow(() -> new NotFoundException("Journal entry not found: " + id));
    }

    private JournalDtos.EntryResponse map(JournalEntry e) {
        List<JournalDtos.LineResponse> lines = e.getLines().stream()
                .map(l -> new JournalDtos.LineResponse(l.getId(), l.getAccount().getId(),
                        l.getAccount().getAccountCode(), l.getAccount().getName(),
                        l.getDirection(), l.getAmount(), l.getDescription()))
                .toList();
        return new JournalDtos.EntryResponse(e.getId(), e.getDescription(), e.getReference(),
                e.getCurrency(), e.getStatus(), e.getPostedAt(), lines);
    }
}
