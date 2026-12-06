package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/** Unexpected technical failure while processing; the database transaction was rolled back. */
public class TransactionProcessingException extends AltBankException {
    public static final String PUBLIC_MESSAGE = "Transaction could not be processed due to an internal error.";

    public TransactionProcessingException(String message, Throwable cause) {
        super(ErrorCode.PROCESSING_ERROR, message, cause);
    }

    public TransactionProcessingException(String message) {
        super(ErrorCode.PROCESSING_ERROR, message);
    }
}
