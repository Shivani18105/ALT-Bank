package com.altbank.transaction;

import com.altbank.domain.TransactionCommand;

/**
 * Test seam for fault injection and deterministic interleaving in integration tests (rollback, retry and
 * forced-ordering tests). Production wiring is {@link NoOpProcessingHooks}, whose methods do nothing.
 * All methods are called INSIDE the database transaction.
 */
public interface ProcessingHooks {

    /** After the source account was debited (withdrawal, transfer), before anything else is written. */
    void afterDebit(TransactionCommand command);

    /** After the destination account was credited (deposit, transfer), before the final status and audit rows. */
    default void afterCredit(TransactionCommand command) {
    }

    /** After every account row needed by the operation is locked (FOR UPDATE), before the balance is evaluated. */
    default void afterLock(TransactionCommand command) {
    }
}
