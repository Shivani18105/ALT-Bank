package com.altbank.dto;

import com.altbank.domain.Channel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

public record TransferRequest(
        @Pattern(regexp = Patterns.TRANSACTION_ID, message = "must be 6-64 characters: letters, digits, '_' or '-'") String transactionId,
        @NotBlank @Pattern(regexp = Patterns.ACCOUNT_NUMBER, message = "invalid account number") String sourceAccount,
        @NotBlank @Pattern(regexp = Patterns.ACCOUNT_NUMBER, message = "invalid account number") String destinationAccount,
        @NotNull BigDecimal amount,
        @NotNull Channel channel) {}
