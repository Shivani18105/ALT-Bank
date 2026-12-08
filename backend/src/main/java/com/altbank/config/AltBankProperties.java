package com.altbank.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.List;

/** Typed configuration (prefix altbank). Every value is defined in application.yml. */
@ConfigurationProperties(prefix = "altbank")
public record AltBankProperties(Jwt jwt, Worker worker, RateLimit rateLimit, Cors cors, Security security,
                                Money money, Demo demo) {

    public record Jwt(String secret, String issuer, long ttlMinutes) {}

    public record Worker(int poolSize, int queueCapacity, long requestTimeoutSeconds) {}

    public record RateLimit(int loginPerMinute, int transactionsPerMinute) {}

    public record Cors(List<String> allowedOrigins) {}

    public record Security(int maxFailedLogins, int lockMinutes) {}

    public record Money(BigDecimal maxAmount) {}

    public record Demo(boolean enabled) {}
}
