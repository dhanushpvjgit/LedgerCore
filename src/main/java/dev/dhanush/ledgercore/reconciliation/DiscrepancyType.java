package dev.dhanush.ledgercore.reconciliation;

public enum DiscrepancyType {
    /** An account's stored snapshot differs from the balance recomputed from the journal. */
    BALANCE_DRIFT,
    /** A journal entry whose debits and credits differ. */
    UNBALANCED_ENTRY,
    /** Total debits and total credits across the whole ledger differ: money was created or lost. */
    TRIAL_BALANCE
}
