package com.altbank.domain;

import com.altbank.exception.InvalidTransactionException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Money rules: BigDecimal only, scale 2, never silently rounded. */
public final class Money {

    public static final int SCALE = 2;
    public static final String DEFAULT_CURRENCY = "INR";

    private Money() {}

    /** Validates a requested amount and returns it with scale 2. Throws InvalidTransactionException otherwise. */
    public static BigDecimal requireValid(BigDecimal amount, BigDecimal maxAmount) {
        if (amount == null) {
            throw new InvalidTransactionException("Transaction amount is required.");
        }
        if (amount.signum() <= 0) {
            throw new InvalidTransactionException("Transaction amount must be greater than zero.");
        }
        if (amount.stripTrailingZeros().scale() > SCALE) {
            throw new InvalidTransactionException("Transaction amount must have at most 2 decimal places.");
        }
        if (amount.compareTo(maxAmount) > 0) {
            throw new InvalidTransactionException("Transaction amount exceeds the per-transaction limit.");
        }
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    /**
     * Amount as it can be stored in the audit column NUMERIC(19,4): at most 4 decimals and 15 integer digits,
     * otherwise null (the rejection reason still says why). Used so even absurd amounts can be recorded.
     */
    public static BigDecimal storable(BigDecimal amount) {
        if (amount == null) {
            return null;
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > 4 || stripped.precision() - stripped.scale() > 15) {
            return null;
        }
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    /** Display form: at least 2 decimals, trailing zeros beyond that removed (e.g. 100.0000 -> 100.00). */
    public static BigDecimal display(BigDecimal stored) {
        if (stored == null) {
            return null;
        }
        BigDecimal stripped = stored.stripTrailingZeros();
        return stripped.scale() < SCALE ? stripped.setScale(SCALE) : stripped;
    }
}
