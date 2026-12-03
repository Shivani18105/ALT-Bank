package com.altbank.controller;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionResult;
import com.altbank.dto.AuditEntryView;
import com.altbank.dto.DepositRequest;
import com.altbank.dto.Patterns;
import com.altbank.dto.TransactionView;
import com.altbank.dto.TransferRequest;
import com.altbank.dto.WithdrawRequest;
import com.altbank.exception.ApiError;
import com.altbank.security.AuthenticatedUser;
import com.altbank.service.TransactionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * SUCCESS => 200 with the result. REJECTED/FAILED => the mapped HTTP status with the uniform error body that
 * also names the transactionId and the recorded outcome. A replay carries "Idempotent-Replay: true".
 */
@Validated
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    private final TransactionService service;

    public TransactionController(TransactionService service) {
        this.service = service;
    }

    @PostMapping("/deposit")
    public ResponseEntity<?> deposit(@AuthenticationPrincipal AuthenticatedUser user,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                     @Valid @RequestBody DepositRequest request, HttpServletRequest http) {
        return respond(service.deposit(user, key, request), http);
    }

    @PostMapping("/withdraw")
    public ResponseEntity<?> withdraw(@AuthenticationPrincipal AuthenticatedUser user,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @Valid @RequestBody WithdrawRequest request, HttpServletRequest http) {
        return respond(service.withdraw(user, key, request), http);
    }

    @PostMapping("/transfer")
    public ResponseEntity<?> transfer(@AuthenticationPrincipal AuthenticatedUser user,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @Valid @RequestBody TransferRequest request, HttpServletRequest http) {
        return respond(service.transfer(user, key, request), http);
    }

    @GetMapping("/{transactionId}")
    public TransactionView get(@AuthenticationPrincipal AuthenticatedUser user,
                               @PathVariable @Pattern(regexp = Patterns.TRANSACTION_ID) String transactionId) {
        return service.get(user, transactionId);
    }

    /** AUDITOR / ADMIN: the immutable status trail of a transaction. */
    @GetMapping("/{transactionId}/audit")
    public List<AuditEntryView> audit(@PathVariable @Pattern(regexp = Patterns.TRANSACTION_ID) String transactionId) {
        return service.audit(transactionId);
    }

    private ResponseEntity<?> respond(TransactionResult result, HttpServletRequest http) {
        ResponseEntity.BodyBuilder builder;
        if (result.isSuccess()) {
            builder = ResponseEntity.ok();
            if (result.duplicate()) {
                builder.header("Idempotent-Replay", "true");
            }
            return builder.body(result);
        }
        ErrorCode code = ErrorCode.valueOf(result.errorCode());
        builder = ResponseEntity.status(code.httpStatus());
        if (result.duplicate()) {
            builder.header("Idempotent-Replay", "true");
        }
        ApiError body = new ApiError(Instant.now(), code.httpStatus(), code.name(), result.failureReason(),
                http.getRequestURI(), result.transactionId(), result.status().name(), MDC.get("correlationId"), null);
        return builder.body(body);
    }
}
