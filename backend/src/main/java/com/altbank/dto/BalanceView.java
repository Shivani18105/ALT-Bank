package com.altbank.dto;

import java.math.BigDecimal;

public record BalanceView(String accountNumber, BigDecimal balance, String currency) {}
