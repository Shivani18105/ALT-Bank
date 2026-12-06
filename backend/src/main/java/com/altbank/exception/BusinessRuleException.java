package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/**
 * A business rule stopped the transaction BEFORE any balance was changed. Such outcomes are recorded
 * (REJECTED/FAILED + reason) and committed; no money has moved so there is nothing to roll back.
 */
public abstract class BusinessRuleException extends AltBankException {
    protected BusinessRuleException(ErrorCode code, String message) {
        super(code, message);
    }
}
