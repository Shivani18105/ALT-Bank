package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/** The authenticated user may not perform this operation on this account. Not persisted (see docs). */
public class UnauthorizedTransactionException extends AltBankException {
    public UnauthorizedTransactionException() {
        super(ErrorCode.UNAUTHORIZED_TRANSACTION, "You are not permitted to perform this transaction.");
    }
}
