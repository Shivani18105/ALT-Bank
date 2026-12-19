package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/**
 * A valid request that cannot be executed because the (locked) balance is too low.
 *
 * Outcome: REJECTED. The Newgen assignment lists "insufficient-balance transactions" among the transactions that
 * must be rejected, and its validation gate ("account exists / amount valid / account active / balance sufficient")
 * produces REJECTED outcomes. FAILED is reserved for technical failures (processing error after a rollback).
 * The balance is still evaluated under the row lock, so the verdict is race-free.
 */
public class InsufficientBalanceException extends BusinessRuleException {
    public InsufficientBalanceException() {
        super(ErrorCode.INSUFFICIENT_BALANCE, "Insufficient balance for this transaction.");
    }

    @Override
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.REJECTED;
    }
}
