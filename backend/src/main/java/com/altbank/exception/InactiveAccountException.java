package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/** Account exists but is not ACTIVE. Outcome: REJECTED. */
public class InactiveAccountException extends BusinessRuleException {
    public InactiveAccountException() {
        super(ErrorCode.ACCOUNT_INACTIVE, "Account is not active.");
    }

    @Override
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.REJECTED;
    }
}
