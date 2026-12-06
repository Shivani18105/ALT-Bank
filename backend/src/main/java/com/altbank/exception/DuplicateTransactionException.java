package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/**
 * The transactionId was already used for a DIFFERENT request (other payload or other requester).
 * A true idempotent retry never raises this: it simply returns the stored outcome.
 */
public class DuplicateTransactionException extends AltBankException {
    public DuplicateTransactionException() {
        super(ErrorCode.DUPLICATE_TRANSACTION, "Transaction ID already used for a different request.");
    }
}
