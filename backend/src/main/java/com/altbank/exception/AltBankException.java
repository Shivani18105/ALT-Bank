package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionStatus;

/** Base of all ALT Bank business/technical exceptions: carries a stable code and the audit outcome. */
public abstract class AltBankException extends RuntimeException {

    private final ErrorCode code;

    protected AltBankException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    protected AltBankException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }

    /** Status a transaction ends in when this exception ends it (REJECTED or FAILED). */
    public TransactionStatus outcomeStatus() {
        return TransactionStatus.FAILED;
    }
}
