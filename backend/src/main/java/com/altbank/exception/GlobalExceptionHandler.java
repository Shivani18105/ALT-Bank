package com.altbank.exception;

import com.altbank.domain.ErrorCode;
import com.altbank.logging.ExceptionSanitizer;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

import static net.logstash.logback.argument.StructuredArguments.kv;

/** Central error translation: consistent body, no leakage of internals. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AltBankException.class)
    public ResponseEntity<ApiError> handleBank(AltBankException ex, HttpServletRequest req) {
        ErrorCode code = ex.code();
        log.warn("request rejected", kv("errorCategory", code.name()), kv("path", req.getRequestURI()));
        return build(code, ex.getMessage(), req, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage()).sorted().toList();
        return build(ErrorCode.VALIDATION_ERROR, "Request validation failed.", req, details);
    }

    @ExceptionHandler({jakarta.validation.ConstraintViolationException.class,
            org.springframework.web.method.annotation.HandlerMethodValidationException.class})
    public ResponseEntity<ApiError> handleParamValidation(Exception ex, HttpServletRequest req) {
        return build(ErrorCode.VALIDATION_ERROR, "Request validation failed.", req, null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiError> handleMalformed(Exception ex, HttpServletRequest req) {
        return build(ErrorCode.VALIDATION_ERROR, "Malformed request.", req, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleDenied(AccessDeniedException ex, HttpServletRequest req) {
        return build(ErrorCode.ACCESS_DENIED, "Access denied.", req, null);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiError> handleDuplicateKey(DuplicateKeyException ex, HttpServletRequest req) {
        return build(ErrorCode.CONFLICT, "Resource already exists.", req, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethod(HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        ApiError body = ApiError.of(405, "METHOD_NOT_ALLOWED", "Method not allowed.", req.getRequestURI(), MDC.get("correlationId"));
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(body);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResource(NoResourceFoundException ex, HttpServletRequest req) {
        return build(ErrorCode.NOT_FOUND, "Resource not found.", req, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest req) {
        // Never log the raw exception: its message/stack trace may contain database row data (see ExceptionSanitizer).
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(ex);
        log.error("unhandled exception", kv("errorCategory", ErrorCode.INTERNAL_ERROR.name()), kv("path", req.getRequestURI()),
                kv("exception", s.type()), kv("rootCause", s.rootType()), kv("sqlState", s.sqlState()), kv("location", s.location()));
        return build(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred.", req, null);
    }

    private ResponseEntity<ApiError> build(ErrorCode code, String message, HttpServletRequest req, List<String> details) {
        ApiError body = new ApiError(java.time.Instant.now(), code.httpStatus(), code.name(), message,
                req.getRequestURI(), null, null, MDC.get("correlationId"), details);
        return ResponseEntity.status(code.httpStatus()).body(body);
    }
}
