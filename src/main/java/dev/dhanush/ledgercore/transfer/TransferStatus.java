package dev.dhanush.ledgercore.transfer;

/**
 * PENDING -> RESERVED -> POSTED -> COMPLETED is the happy path.
 * Failure before the journal is posted ends in FAILED (funds released).
 * An operator can reverse a finished transfer, ending in COMPENSATED.
 */
public enum TransferStatus { PENDING, RESERVED, POSTED, COMPLETED, FAILED, COMPENSATED }
