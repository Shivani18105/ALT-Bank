package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/** Referenced account does not exist. Outcome: REJECTED. */
public class AccountNotFoundException extends BusinessRuleException {
    public AccountNotFoundException() {
        super(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found.");
    }

    @Override
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.REJECTED;
    }
}
