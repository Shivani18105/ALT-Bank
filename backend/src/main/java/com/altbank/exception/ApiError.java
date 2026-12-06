package com.altbank.exception;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** Uniform error body. Never contains stack traces, SQL, or internal details. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        String transactionId,
        String transactionStatus,
        String correlationId,
        List<String> details) {

    public static ApiError of(int status, String code, String message, String path, String correlationId) {
        return new ApiError(Instant.now(), status, code, message, path, null, null, correlationId, null);
    }
}
