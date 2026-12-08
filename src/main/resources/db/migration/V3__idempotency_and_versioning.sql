-- Week 2: optimistic-locking version column and idempotency storage.

ALTER TABLE ledger_accounts ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE idempotency_records (
    id            UUID PRIMARY KEY,
    key_hash      VARCHAR(64)  NOT NULL UNIQUE,   -- sha256(actor, endpoint, client key)
    endpoint      VARCHAR(120) NOT NULL,
    actor         VARCHAR(100) NOT NULL,
    request_hash  VARCHAR(64)  NOT NULL,
    response_body TEXT         NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_idempotency_created_at ON idempotency_records (created_at);
