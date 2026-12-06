package com.altbank.exception;

import com.altbank.domain.ErrorCode;

/** Bounded worker queue is full: back-pressure instead of unbounded memory/threads. */
public class ServiceBusyException extends AltBankException {
    public ServiceBusyException() {
        super(ErrorCode.SERVICE_BUSY, "Service is busy. Please retry shortly.");
    }
}
