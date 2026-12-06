package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/** Same message for unknown user, wrong password and locked account (no user enumeration). */
public class AuthenticationFailedException extends AltBankException {
    public AuthenticationFailedException() {
        super(ErrorCode.AUTHENTICATION_FAILED, "Invalid username or password.");
    }
}
