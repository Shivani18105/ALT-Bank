package com.altbank.dto;

public record LoginResponse(String accessToken, String tokenType, long expiresInSeconds, String username, String role,
                            String customerNumber) {}
