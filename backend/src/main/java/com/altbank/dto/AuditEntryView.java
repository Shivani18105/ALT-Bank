package com.altbank.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * One audit row. {@code eventType} is STATE_CHANGE for lifecycle transitions, DUPLICATE_REPLAY when the same
 * request was submitted again (stored outcome returned, no balance change) and DUPLICATE_CONFLICT when the
 * transactionId was re-used with a different payload.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditEntryView(String previousStatus, String newStatus, String reason, String actor, String channel,
                             String thread, Long durationMs, String correlationId, Instant at, String eventType) {}
