package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/** Request is invalid (amount, account combination, currency ...). Outcome: REJECTED. */
public class InvalidTransactionException extends BusinessRuleException {
    public InvalidTransactionException(String message) {
        super(ErrorCode.INVALID_TRANSACTION, message);
    }

    public InvalidTransactionException(ErrorCode code, String message) {
        super(code, message);
    }

    @Override
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.REJECTED;
    }
}
