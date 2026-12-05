package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/**
 * A valid request that cannot be executed because the (locked) balance is too low.
 * Outcome: FAILED - the verdict depends on the balance seen under the row lock, not on the request itself.
 */
public class InsufficientBalanceException extends BusinessRuleException {
    public InsufficientBalanceException() {
        super(ErrorCode.INSUFFICIENT_BALANCE, "Insufficient balance for this transaction.");
    }

    @Override
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.FAILED;
    }
}
