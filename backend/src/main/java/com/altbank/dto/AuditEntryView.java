package com.altbank.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditEntryView(String previousStatus, String newStatus, String reason, String actor, String channel,
                             String thread, Long durationMs, String correlationId, Instant at) {}
