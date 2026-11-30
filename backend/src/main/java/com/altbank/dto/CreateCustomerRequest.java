package com.altbank.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCustomerRequest(
        @NotBlank @Size(max = 100) String firstName,
        @NotBlank @Size(max = 100) String lastName,
        @NotBlank @Email @Size(max = 254) String email,
        @Pattern(regexp = "^[+0-9 -]{7,20}$", message = "invalid phone number") String phone,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).{12,72}$",
                message = "must be 12-72 characters with upper-case, lower-case and a digit") String initialPassword) {
    @Override
    public String toString() {
        return "CreateCustomerRequest[email=" + email + ", initialPassword=***]";
    }
}
