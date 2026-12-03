package com.altbank.domain;

import java.math.BigDecimal;

/** A request to move money, independent of the transport (REST, simulator, performance runner). */
public record TransactionCommand(
        String transactionId,
        TransactionType type,
        String sourceAccount,
        String destinationAccount,
        BigDecimal amount,
        String currency,
        Channel channel,
        String correlationId,
        String requestedBy) {

    public static TransactionCommand deposit(String id, String destination, BigDecimal amount, Channel channel,
                                             String correlationId, String requestedBy) {
        return new TransactionCommand(id, TransactionType.DEPOSIT, null, destination, amount,
                Money.DEFAULT_CURRENCY, channel, correlationId, requestedBy);
    }

    public static TransactionCommand withdrawal(String id, String source, BigDecimal amount, Channel channel,
                                                String correlationId, String requestedBy) {
        return new TransactionCommand(id, TransactionType.WITHDRAWAL, source, null, amount,
                Money.DEFAULT_CURRENCY, channel, correlationId, requestedBy);
    }

    public static TransactionCommand transfer(String id, String source, String destination, BigDecimal amount,
                                              Channel channel, String correlationId, String requestedBy) {
        return new TransactionCommand(id, TransactionType.TRANSFER, source, destination, amount,
                Money.DEFAULT_CURRENCY, channel, correlationId, requestedBy);
    }
}
