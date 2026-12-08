package dev.dhanush.ledgercore.idempotency;

import dev.dhanush.ledgercore.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord extends BaseEntity {

    @Column(name = "key_hash", nullable = false, unique = true, length = 64)
    private String keyHash;

    @Column(nullable = false, length = 120)
    private String endpoint;

    @Column(nullable = false, length = 100)
    private String actor;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "response_body", nullable = false, columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(String keyHash, String endpoint, String actor, String requestHash, String responseBody) {
        super(UUID.randomUUID());
        this.keyHash = keyHash;
        this.endpoint = endpoint;
        this.actor = actor;
        this.requestHash = requestHash;
        this.responseBody = responseBody;
        this.createdAt = Instant.now();
    }

    public String getRequestHash() { return requestHash; }
    public String getResponseBody() { return responseBody; }
}
