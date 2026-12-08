package dev.dhanush.ledgercore.transfer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.List;

/**
 * Answers "what happens if the service crashes between steps of a saga?".
 *
 * <p>A scheduled sweeper finds transfers stuck in a non-final status for longer than the stale threshold:
 * <ul>
 *   <li>PENDING / RESERVED (before the pivot): abort, releasing any held funds;</li>
 *   <li>POSTED (after the pivot): confirm, moving the saga forward.</li>
 * </ul>
 * Every step re-checks the status under a row lock, so the sweeper is safe to run on several instances and
 * safe against a request that is still in flight.
 */
@Service
public class TransferRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(TransferRecoveryService.class);

    private final TransferRepository transfers;
    private final TransferWorkflowSteps steps;
    private final long staleAfterSeconds;

    public TransferRecoveryService(TransferRepository transfers, TransferWorkflowSteps steps,
                                   @Value("${app.transfer.stale-after-seconds:60}") long staleAfterSeconds) {
        this.transfers = transfers;
        this.steps = steps;
        this.staleAfterSeconds = staleAfterSeconds;
    }

    @Scheduled(fixedDelayString = "${app.transfer.recovery-interval-ms:30000}")
    public int recoverStuckTransfers() {
        return recover(Instant.now().minusSeconds(staleAfterSeconds));
    }

    /** Recovers every in-flight transfer last touched before {@code olderThan}; returns how many were handled. */
    public int recover(Instant olderThan) {
        List<Transfer> stuck = transfers.findByStatusInAndUpdatedAtBefore(
                List.of(TransferStatus.PENDING, TransferStatus.RESERVED, TransferStatus.POSTED), olderThan);
        int handled = 0;
        for (Transfer transfer : stuck) {
            try {
                if (transfer.getStatus() == TransferStatus.POSTED) {
                    steps.confirm(transfer.getId());
                } else {
                    steps.abort(transfer.getId(), "Abandoned in status " + transfer.getStatus() + "; aborted by recovery");
                }
                handled++;
            } catch (RuntimeException e) {
                log.warn("Recovery of transfer {} failed; will retry on the next sweep: {}", transfer.getId(), e.toString());
            }
        }
        if (handled > 0) {
            log.info("Recovered {} stuck transfers", handled);
        }
        return handled;
    }
}
