package dev.dhanush.ledgercore.transfer;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.idempotency.IdempotencyKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates the transfer saga. This class is deliberately NOT transactional: each step runs in its own short
 * transaction (see {@link TransferWorkflowSteps}), so no database connection is held open across steps.
 *
 * <p>Idempotency: the scoped key is stored on the transfer row (unique), so a retried or duplicated request can
 * never create a second transfer, even if the first attempt died half way. A repeated request returns the
 * existing transfer in its current state. A FAILED transfer is final; use a new key to try again.
 */
@Service
public class TransferService {
    public static final String ENDPOINT = "POST /api/v1/transfers";
    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    public record Result(TransferDtos.Response transfer, boolean replayed) {
    }

    private final TransferWorkflowSteps steps;
    private final TransferFaultInjector faults;
    private final ObjectMapper mapper;

    public TransferService(TransferWorkflowSteps steps, TransferFaultInjector faults, ObjectMapper mapper) {
        this.steps = steps;
        this.faults = faults;
        this.mapper = mapper;
    }

    public Result initiate(TransferDtos.Request request, String actor, String rawKey) {
        String key = IdempotencyKeys.scope(actor, ENDPOINT, rawKey);
        String hash = IdempotencyKeys.fingerprint(mapper, request);

        Optional<TransferDtos.Response> existing = steps.findExisting(key, hash);
        if (existing.isPresent()) {
            return new Result(existing.get(), true);
        }

        UUID id;
        try {
            id = steps.createPending(request, actor, key, hash);
        } catch (DataIntegrityViolationException duplicate) {
            // A concurrent request with the same key won the race; return its transfer.
            return steps.findExisting(key, hash).map(r -> new Result(r, true)).orElseThrow(() -> duplicate);
        }

        // Before the pivot: any failure is compensated by releasing the held funds.
        try {
            steps.reserve(id);
            faults.afterStep(TransferFaultInjector.Step.RESERVE);
            steps.post(id, actor);
        } catch (BusinessRuleException e) {
            steps.abort(id, e.getMessage());
            return new Result(steps.view(id), false);
        } catch (RuntimeException e) {
            steps.abort(id, "Aborted after unexpected error: " + e.getClass().getSimpleName());
            throw e;
        }

        // After the pivot the money has moved: never roll back, only move forward. If confirmation is
        // interrupted the transfer stays POSTED and TransferRecoveryService completes it.
        try {
            faults.afterStep(TransferFaultInjector.Step.POST);
            steps.confirm(id);
        } catch (RuntimeException e) {
            log.error("Transfer {} is posted but not yet confirmed; recovery will complete it", id, e);
            throw e;
        }
        return new Result(steps.view(id), false);
    }

    public TransferDtos.Response get(UUID id) {
        return steps.view(id);
    }

    /** Operator action: reverse a posted/completed transfer with a compensating journal entry. */
    public TransferDtos.Response compensate(UUID id, String actor) {
        steps.reverse(id, actor);
        return steps.view(id);
    }
}
