package com.altbank.exception;

import com.altbank.domain.ErrorCode;

public class ResourceNotFoundException extends AltBankException {
    public ResourceNotFoundException(String message) {
        super(ErrorCode.NOT_FOUND, message);
    }
}
