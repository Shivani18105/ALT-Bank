package com.altbank.dto;

import com.altbank.domain.AccountStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountView(String accountNumber, String customerNumber, String accountType, BigDecimal balance,
                          String currency, AccountStatus status, Instant createdAt) {}
