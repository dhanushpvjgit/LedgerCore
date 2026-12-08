package dev.dhanush.ledgercore.idempotency;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Builds HTTP responses for idempotent creates: 201 for a first execution, 200 plus a header for a replay. */
public final class IdempotentResponses {
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private IdempotentResponses() {
    }

    public static <T> ResponseEntity<T> created(IdempotencyService.Outcome<T> outcome) {
        HttpStatus status = outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header(REPLAYED_HEADER, String.valueOf(outcome.replayed()))
                .body(outcome.body());
    }
}
