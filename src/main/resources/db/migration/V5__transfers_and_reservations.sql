-- Week 4: saga-based transfers and balance reservations.

CREATE TABLE transfers (
    id                     UUID PRIMARY KEY,
    -- sha256(actor, endpoint, client key): a retried request can never create a second transfer
    idempotency_key        VARCHAR(64)    NOT NULL UNIQUE,
    request_hash           VARCHAR(64)    NOT NULL,
    source_account_id      UUID           NOT NULL REFERENCES ledger_accounts (id),
    destination_account_id UUID           NOT NULL REFERENCES ledger_accounts (id),
    amount                 NUMERIC(19, 4) NOT NULL,
    currency               VARCHAR(3)     NOT NULL,
    reference              VARCHAR(80),
    status                 VARCHAR(20)    NOT NULL,
    failure_reason         VARCHAR(255),
    journal_entry_id       UUID REFERENCES journal_entries (id),
    reversal_entry_id      UUID REFERENCES journal_entries (id),
    created_by             VARCHAR(100)   NOT NULL,
    created_at             TIMESTAMPTZ    NOT NULL,
    updated_at             TIMESTAMPTZ    NOT NULL,
    CONSTRAINT chk_transfer_amount   CHECK (amount > 0),
    CONSTRAINT chk_transfer_accounts CHECK (source_account_id <> destination_account_id),
    CONSTRAINT chk_transfer_status   CHECK (status IN ('PENDING', 'RESERVED', 'POSTED', 'COMPLETED', 'FAILED', 'COMPENSATED'))
);

-- The recovery sweeper only looks at transfers that are still in flight.
CREATE INDEX idx_transfers_in_flight ON transfers (updated_at) WHERE status IN ('PENDING', 'RESERVED', 'POSTED');

CREATE TABLE balance_reservations (
    id          UUID PRIMARY KEY,
    transfer_id UUID           NOT NULL UNIQUE REFERENCES transfers (id),
    account_id  UUID           NOT NULL REFERENCES ledger_accounts (id),
    amount      NUMERIC(19, 4) NOT NULL,
    status      VARCHAR(20)    NOT NULL,
    created_at  TIMESTAMPTZ    NOT NULL,
    updated_at  TIMESTAMPTZ    NOT NULL,
    CONSTRAINT chk_reservation_amount CHECK (amount > 0),
    CONSTRAINT chk_reservation_status CHECK (status IN ('ACTIVE', 'CONSUMED', 'RELEASED'))
);

CREATE INDEX idx_reservations_active ON balance_reservations (account_id) WHERE status = 'ACTIVE';
