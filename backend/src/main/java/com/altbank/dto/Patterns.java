package com.altbank.dto;

public final class Patterns {
    public static final String TRANSACTION_ID = "^[A-Za-z0-9_-]{6,64}$";
    public static final String ACCOUNT_NUMBER = "^ALT[0-9A-Z]{6,16}$";

    private Patterns() {}
}
