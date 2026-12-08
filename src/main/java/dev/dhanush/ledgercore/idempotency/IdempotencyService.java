package dev.dhanush.ledgercore.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dhanush.ledgercore.common.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Makes single-transaction write operations safe to retry.
 *
 * <p>The first request with a given (actor, endpoint, key) runs the action and stores its response in the
 * same transaction as the action's own writes. Later requests with the same key and the same payload get the
 * stored response; the same key with a different payload is rejected (409).
 *
 * <p>Concurrent duplicates are serialised with a PostgreSQL transaction-level advisory lock on the hashed key,
 * which needs no pre-existing row to lock and is released automatically on commit or rollback.
 * If the action fails, the transaction rolls back and nothing is stored, so the client may retry with the same key.
 */
@Service
public class IdempotencyService {
    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    public record Outcome<T>(T body, boolean replayed) {
    }

    private final IdempotencyRepository repository;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final Duration retention;

    public IdempotencyService(IdempotencyRepository repository, ObjectMapper mapper, JdbcTemplate jdbc,
                              @Value("${app.idempotency.retention-hours:72}") long retentionHours) {
        this.repository = repository;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.retention = Duration.ofHours(retentionHours);
    }

    @Transactional
    public <T> Outcome<T> execute(String actor, String endpoint, String rawKey, Object request,
                                  Class<T> responseType, Supplier<T> action) {
        String keyHash = IdempotencyKeys.scope(actor, endpoint, rawKey);
        lock(keyHash);

        String requestHash = IdempotencyKeys.fingerprint(mapper, request);
        Optional<IdempotencyRecord> previous = repository.findByKeyHash(keyHash);
        if (previous.isPresent()) {
            IdempotencyRecord record = previous.get();
            if (!record.getRequestHash().equals(requestHash)) {
                throw new ConflictException("Idempotency-Key was already used with a different request");
            }
            return new Outcome<>(read(record.getResponseBody(), responseType), true);
        }

        T result = action.get();
        repository.save(new IdempotencyRecord(keyHash, endpoint, actor, requestHash, write(result)));
        return new Outcome<>(result, false);
    }

    @Scheduled(cron = "${app.idempotency.cleanup-cron:0 30 3 * * *}")
    @Transactional
    public void purgeExpired() {
        int deleted = repository.deleteOlderThan(Instant.now().minus(retention));
        if (deleted > 0) {
            log.info("Purged {} expired idempotency records", deleted);
        }
    }

    private void lock(String keyHash) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, keyHash);
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Response cannot be serialised for idempotency storage", e);
        }
    }

    private <T> T read(String body, Class<T> type) {
        try {
            return mapper.readValue(body, type);
        } catch (Exception e) {
            throw new IllegalStateException("Stored idempotency response cannot be read", e);
        }
    }
}
