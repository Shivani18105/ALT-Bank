package com.altbank.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Tracks one transaction's status and records every transition (becomes the audit trail). */
public final class TransactionLifecycle {

    public record StatusChange(TransactionStatus from, TransactionStatus to, String reason) {}

    private TransactionStatus current = TransactionStatus.RECEIVED;
    private final List<StatusChange> changes = new ArrayList<>();

    public TransactionStatus current() {
        return current;
    }

    public void moveTo(TransactionStatus next, String reason) {
        current.requireTransitionTo(next);
        changes.add(new StatusChange(current, next, reason));
        current = next;
    }

    public List<StatusChange> changes() {
        return Collections.unmodifiableList(changes);
    }
}
