package com.altbank.domain;

/** Stable machine-readable error categories; also stored as error_category for failed transactions. */
public enum ErrorCode {
    INVALID_TRANSACTION(400),
    CURRENCY_MISMATCH(422),
    ACCOUNT_NOT_FOUND(404),
    ACCOUNT_INACTIVE(422),
    INSUFFICIENT_BALANCE(422),
    DUPLICATE_TRANSACTION(409),
    UNAUTHORIZED_TRANSACTION(403),
    PROCESSING_ERROR(500),
    SERVICE_BUSY(503),
    VALIDATION_ERROR(400),
    AUTHENTICATION_FAILED(401),
    ACCESS_DENIED(403),
    NOT_FOUND(404),
    CONFLICT(409),
    RATE_LIMITED(429),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
