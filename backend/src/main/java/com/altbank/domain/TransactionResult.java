package com.altbank.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

/** Outcome of processing. {@code duplicate=true} means this was an idempotent replay of an earlier request. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransactionResult(
        String transactionId,
        TransactionType type,
        TransactionStatus status,
        BigDecimal amount,
        String currency,
        String sourceAccount,
        String destinationAccount,
        Channel channel,
        String errorCode,
        String failureReason,
        String correlationId,
        Instant processedAt,
        Long durationMs,
        boolean duplicate) {

    public boolean isSuccess() {
        return status == TransactionStatus.SUCCESS;
    }

    /** Same outcome with a different duration (used to report the end-to-end time including the commit). */
    public TransactionResult withDurationMs(long newDurationMs) {
        return new TransactionResult(transactionId, type, status, amount, currency, sourceAccount, destinationAccount,
                channel, errorCode, failureReason, correlationId, processedAt, newDurationMs, duplicate);
    }

    public TransactionResult asDuplicate() {
        return new TransactionResult(transactionId, type, status, amount, currency, sourceAccount, destinationAccount,
                channel, errorCode, failureReason, correlationId, processedAt, durationMs, true);
    }
}
