package com.altbank.domain;

public enum Role {
    CUSTOMER, BANK_EMPLOYEE, ADMIN, AUDITOR;

    /** Roles allowed to act on any account (branch/back-office operations). */
    public boolean isOperator() {
        return this == BANK_EMPLOYEE || this == ADMIN;
    }

    /** Roles allowed to read any transaction. */
    public boolean canReadAll() {
        return this != CUSTOMER;
    }
}
