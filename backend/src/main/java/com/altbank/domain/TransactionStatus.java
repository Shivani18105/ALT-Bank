package com.altbank.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Transaction lifecycle (state machine).
 * <pre>
 * RECEIVED -> PROCESSING -> SUCCESS
 *     |            |-----> FAILED
 *     |            '-----> REJECTED
 *     |-----> REJECTED   (static validation failed before any account access)
 *     '-----> FAILED     (technical failure recorded after rollback)
 * </pre>
 * SUCCESS, FAILED and REJECTED are terminal.
 */
public enum TransactionStatus {
    RECEIVED, PROCESSING, SUCCESS, FAILED, REJECTED;

    private static final Map<TransactionStatus, Set<TransactionStatus>> ALLOWED = new EnumMap<>(TransactionStatus.class);

    static {
        ALLOWED.put(RECEIVED, EnumSet.of(PROCESSING, REJECTED, FAILED));
        ALLOWED.put(PROCESSING, EnumSet.of(SUCCESS, FAILED, REJECTED));
        ALLOWED.put(SUCCESS, EnumSet.noneOf(TransactionStatus.class));
        ALLOWED.put(FAILED, EnumSet.noneOf(TransactionStatus.class));
        ALLOWED.put(REJECTED, EnumSet.noneOf(TransactionStatus.class));
    }

    public boolean canTransitionTo(TransactionStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.get(this).isEmpty();
    }

    public void requireTransitionTo(TransactionStatus next) {
        if (!canTransitionTo(next)) {
            throw new IllegalStateException("Illegal transaction status transition " + this + " -> " + next);
        }
    }
}
