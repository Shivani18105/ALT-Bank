package com.altbank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateAccountRequest(
        @NotBlank @Pattern(regexp = "^CUST[0-9A-Z]{4,16}$", message = "invalid customer number") String customerNumber,
        @NotNull AccountType accountType) {
    public enum AccountType { SAVINGS, CURRENT }
}
