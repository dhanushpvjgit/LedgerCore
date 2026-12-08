-- Week 5: balance snapshots (a read-optimised projection) and reconciliation history.

-- The journal is the source of truth. This table is a projection maintained in the same transaction as each
-- posting; reconciliation proves it still agrees with the journal. (id = ledger_accounts.id)
CREATE TABLE account_balance_snapshots (
    id         UUID PRIMARY KEY REFERENCES ledger_accounts (id),
    balance    NUMERIC(19, 4) NOT NULL,
    updated_at TIMESTAMPTZ    NOT NULL
);

CREATE TABLE reconciliation_runs (
    id                UUID PRIMARY KEY,
    triggered_by      VARCHAR(100) NOT NULL,
    started_at        TIMESTAMPTZ  NOT NULL,
    finished_at       TIMESTAMPTZ  NOT NULL,
    accounts_checked  INTEGER      NOT NULL,
    entries_checked   BIGINT       NOT NULL,
    discrepancy_count INTEGER      NOT NULL,
    status            VARCHAR(30)  NOT NULL,
    CONSTRAINT chk_reconciliation_status CHECK (status IN ('CLEAN', 'DISCREPANCIES_FOUND'))
);

CREATE INDEX idx_reconciliation_runs_started ON reconciliation_runs (started_at DESC);

CREATE TABLE reconciliation_discrepancies (
    id               UUID PRIMARY KEY,
    run_id           UUID         NOT NULL REFERENCES reconciliation_runs (id),
    type             VARCHAR(30)  NOT NULL,
    account_id       UUID,
    journal_entry_id UUID,
    expected         NUMERIC(19, 4),
    actual           NUMERIC(19, 4),
    detail           VARCHAR(255) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_discrepancy_type CHECK (type IN ('BALANCE_DRIFT', 'UNBALANCED_ENTRY', 'TRIAL_BALANCE'))
);

CREATE INDEX idx_discrepancies_run ON reconciliation_discrepancies (run_id);
