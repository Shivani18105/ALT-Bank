package com.altbank.dto;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionStatus;
import com.altbank.domain.TransactionType;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransactionView(String transactionId, TransactionType type, TransactionStatus status, BigDecimal amount,
                              String currency, String sourceAccount, String destinationAccount, Channel channel,
                              String errorCode, String failureReason, String correlationId, Instant createdAt,
                              Instant processedAt, Long durationMs) {}
