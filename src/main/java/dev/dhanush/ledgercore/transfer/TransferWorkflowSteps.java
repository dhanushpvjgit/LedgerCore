package dev.dhanush.ledgercore.transfer;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountBalanceService;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountStatus;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.common.ConflictException;
import dev.dhanush.ledgercore.common.NotFoundException;
import dev.dhanush.ledgercore.journal.JournalDtos;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.journal.PostingDirection;
import dev.dhanush.ledgercore.outbox.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The individual saga steps. Each step is its own short transaction ({@code REQUIRES_NEW}) that first takes a
 * pessimistic lock on the transfer row, so steps of one transfer (including the recovery sweeper's) never interleave
 * and every step is idempotent. Lock order is always: transfer row, then account rows (sorted by id).
 *
 * <pre>
 *   createPending -> reserve -> post  ==== pivot ====  confirm
 *        |             |         |                       (retried / completed by recovery)
 *        +-------------+---------+--> abort  (release reservation, status FAILED)
 *   completed transfers can later be reversed by an operator: reverse (status COMPENSATED)
 * </pre>
 * The pivot is the journal posting: before it a failure is compensated by {@link #abort}; after it the
 * money has moved, so the saga only ever moves forward ({@link #confirm}).
 */
@Component
public class TransferWorkflowSteps {
    private static final Logger log = LoggerFactory.getLogger(TransferWorkflowSteps.class);

    private final TransferRepository transfers;
    private final BalanceReservationRepository reservations;
    private final AccountRepository accounts;
    private final AccountBalanceService balances;
    private final JournalPostingService posting;
    private final OutboxService outbox;

    public TransferWorkflowSteps(TransferRepository transfers, BalanceReservationRepository reservations,
                                 AccountRepository accounts, AccountBalanceService balances,
                                 JournalPostingService posting, OutboxService outbox) {
        this.transfers = transfers;
        this.reservations = reservations;
        this.accounts = accounts;
        this.balances = balances;
        this.posting = posting;
        this.outbox = outbox;
    }

    /** Looks up an earlier request with the same key; rejects the key if it was used with another payload. */
    @Transactional(readOnly = true)
    public Optional<TransferDtos.Response> findExisting(String idempotencyKey, String requestHash) {
        Optional<Transfer> existing = transfers.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent() && !existing.get().getRequestHash().equals(requestHash)) {
            throw new ConflictException("Idempotency-Key was already used with a different request");
        }
        return existing.map(this::map);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID createPending(TransferDtos.Request request, String actor, String idempotencyKey, String requestHash) {
        if (request.sourceAccountId().equals(request.destinationAccountId())) {
            throw new BusinessRuleException("Source and destination accounts must differ");
        }
        if (request.amount().stripTrailingZeros().scale() > 4) {
            throw new BusinessRuleException("Amounts support at most 4 decimal places");
        }
        Account source = account(request.sourceAccountId());
        Account destination = account(request.destinationAccountId());
        requireTransferable(source);
        requireTransferable(destination);
        if (!source.getCurrency().equals(destination.getCurrency())) {
            throw new BusinessRuleException("Source and destination must use the same currency");
        }
        Transfer transfer = new Transfer(idempotencyKey, requestHash, source.getId(), destination.getId(),
                request.amount(), source.getCurrency(), request.reference(), actor);
        // Flush now so a duplicate idempotency key fails here, inside this method, as a constraint violation.
        return transfers.saveAndFlush(transfer).getId();
    }

    /** Step 1: hold the funds on the source account. Fails when the available balance is too small. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserve(UUID transferId) {
        Transfer transfer = lock(transferId);
        if (transfer.getStatus() == TransferStatus.RESERVED) {
            return;
        }
        requireStatus(transfer, TransferStatus.PENDING, "reserve");

        Account source = accounts.findByIdForUpdate(transfer.getSourceAccountId())
                .orElseThrow(() -> new NotFoundException("Account not found: " + transfer.getSourceAccountId()));
        if (source.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessRuleException("Source account is not active");
        }
        BigDecimal available = balances.availableBalance(source.getId());
        if (available.compareTo(transfer.getAmount()) < 0) {
            throw new BusinessRuleException("Insufficient funds: available " + available.toPlainString()
                    + ", requested " + transfer.getAmount().toPlainString());
        }
        reservations.save(new BalanceReservation(transfer.getId(), source.getId(), transfer.getAmount()));
        transfer.markReserved();
    }

    /**
     * Step 2 (the pivot): post the journal entry and consume the reservation in one transaction, so the
     * funds are never counted twice (once as a reservation and once as a posted debit).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void post(UUID transferId, String actor) {
        Transfer transfer = lock(transferId);
        if (transfer.getStatus() == TransferStatus.POSTED || transfer.getStatus() == TransferStatus.COMPLETED) {
            return;
        }
        requireStatus(transfer, TransferStatus.RESERVED, "post");

        JournalDtos.EntryResponse entry = posting.post(new JournalDtos.PostRequest(
                "Transfer " + transfer.getId(), "TRANSFER:" + transfer.getId(), List.of(
                new JournalDtos.LineRequest(transfer.getDestinationAccountId(), PostingDirection.DEBIT, transfer.getAmount(), "transfer in"),
                new JournalDtos.LineRequest(transfer.getSourceAccountId(), PostingDirection.CREDIT, transfer.getAmount(), "transfer out"))),
                actor);

        BalanceReservation reservation = reservations.findByTransferId(transferId)
                .orElseThrow(() -> new IllegalStateException("Reserved transfer without reservation: " + transferId));
        reservation.consume();
        transfer.markPosted(entry.id());
    }

    /** Step 3: mark the transfer complete and announce it. Safe to retry; finished by recovery if it was interrupted. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void confirm(UUID transferId) {
        Transfer transfer = lock(transferId);
        if (transfer.getStatus() == TransferStatus.COMPLETED) {
            return;
        }
        requireStatus(transfer, TransferStatus.POSTED, "confirm");
        transfer.markCompleted();
        outbox.record("Transfer", transfer.getId(), "TransferCompleted", eventData(transfer));
    }

    /**
     * Compensation for a failure before the pivot: release the held funds and mark the transfer FAILED.
     * Does nothing once the journal has been posted (the saga must then move forward instead).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void abort(UUID transferId, String reason) {
        Transfer transfer = lock(transferId);
        if (transfer.getStatus() != TransferStatus.PENDING && transfer.getStatus() != TransferStatus.RESERVED) {
            log.info("Not aborting transfer {}: already {}", transferId, transfer.getStatus());
            return;
        }
        reservations.findByTransferId(transferId).ifPresent(r -> {
            if (r.getStatus() == ReservationStatus.ACTIVE) {
                r.release();
            }
        });
        transfer.markFailed(reason);
        outbox.record("Transfer", transfer.getId(), "TransferFailed", eventData(transfer));
    }

    /** Business reversal of a finished transfer (operator action): posts the opposite entry. Idempotent. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reverse(UUID transferId, String actor) {
        Transfer transfer = lock(transferId);
        if (transfer.getStatus() == TransferStatus.COMPENSATED) {
            return;
        }
        if (transfer.getStatus() != TransferStatus.COMPLETED && transfer.getStatus() != TransferStatus.POSTED) {
            throw new BusinessRuleException("Only a posted or completed transfer can be reversed (status is "
                    + transfer.getStatus() + ")");
        }
        JournalDtos.EntryResponse reversal = posting.post(new JournalDtos.PostRequest(
                "Reversal of transfer " + transfer.getId(), "REVERSAL:" + transfer.getId(), List.of(
                new JournalDtos.LineRequest(transfer.getSourceAccountId(), PostingDirection.DEBIT, transfer.getAmount(), "reversal in"),
                new JournalDtos.LineRequest(transfer.getDestinationAccountId(), PostingDirection.CREDIT, transfer.getAmount(), "reversal out"))),
                actor);
        transfer.markCompensated(reversal.id());
        outbox.record("Transfer", transfer.getId(), "TransferCompensated", eventData(transfer));
    }

    @Transactional(readOnly = true)
    public TransferDtos.Response view(UUID transferId) {
        return transfers.findById(transferId).map(this::map)
                .orElseThrow(() -> new NotFoundException("Transfer not found: " + transferId));
    }

    private Transfer lock(UUID transferId) {
        return transfers.findByIdForUpdate(transferId)
                .orElseThrow(() -> new NotFoundException("Transfer not found: " + transferId));
    }

    private Account account(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new NotFoundException("Account not found: " + id));
    }

    private static void requireTransferable(Account account) {
        if (account.getAccountType() != AccountType.ASSET) {
            throw new BusinessRuleException("Transfers are only supported between ASSET accounts: " + account.getAccountCode());
        }
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessRuleException("Account is not active: " + account.getAccountCode());
        }
    }

    private static void requireStatus(Transfer transfer, TransferStatus expected, String step) {
        if (transfer.getStatus() != expected) {
            throw new BusinessRuleException("Cannot " + step + " transfer " + transfer.getId()
                    + ": status is " + transfer.getStatus() + ", expected " + expected);
        }
    }

    private static Map<String, Object> eventData(Transfer t) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("transferId", t.getId().toString());
        data.put("sourceAccountId", t.getSourceAccountId().toString());
        data.put("destinationAccountId", t.getDestinationAccountId().toString());
        data.put("amount", t.getAmount().toPlainString());
        data.put("currency", t.getCurrency());
        data.put("status", t.getStatus().name());
        data.put("failureReason", t.getFailureReason());
        return data;
    }

    private TransferDtos.Response map(Transfer t) {
        return new TransferDtos.Response(t.getId(), t.getSourceAccountId(), t.getDestinationAccountId(), t.getAmount(),
                t.getCurrency(), t.getReference(), t.getStatus(), t.getFailureReason(), t.getJournalEntryId(),
                t.getReversalEntryId(), t.getCreatedAt(), t.getUpdatedAt());
    }
}
