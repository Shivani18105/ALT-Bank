package com.altbank.service;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.dto.AuditEntryView;
import com.altbank.dto.DepositRequest;
import com.altbank.dto.TransactionView;
import com.altbank.dto.TransferRequest;
import com.altbank.dto.WithdrawRequest;
import com.altbank.dto.Patterns;
import com.altbank.exception.InvalidTransactionException;
import com.altbank.exception.ResourceNotFoundException;
import com.altbank.repository.TransactionRepository;
import com.altbank.security.AuthenticatedUser;
import com.altbank.transaction.TransactionExecutionService;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

/** Application layer for money movement: authorization + idempotency-key resolution, then the bounded engine. */
@Service
public class TransactionService {

    private static final Pattern ID = Pattern.compile(Patterns.TRANSACTION_ID);

    private final TransactionExecutionService execution;
    private final TransactionRepository transactions;
    private final AccessPolicy policy;

    public TransactionService(TransactionExecutionService execution, TransactionRepository transactions, AccessPolicy policy,
                              AltBankProperties props) {
        this.execution = execution;
        this.transactions = transactions;
        this.policy = policy;
    }

    public TransactionResult deposit(AuthenticatedUser user, String idempotencyKey, DepositRequest req) {
        String id = resolveId(idempotencyKey, req.transactionId());
        requireApiChannel(req.channel());
        policy.requireCanOperate(user, req.destinationAccount());
        return execution.execute(TransactionCommand.deposit(id, req.destinationAccount(), req.amount(), req.channel(),
                MDC.get("correlationId"), user.username()));
    }

    public TransactionResult withdraw(AuthenticatedUser user, String idempotencyKey, WithdrawRequest req) {
        String id = resolveId(idempotencyKey, req.transactionId());
        requireApiChannel(req.channel());
        policy.requireCanOperate(user, req.sourceAccount());
        return execution.execute(TransactionCommand.withdrawal(id, req.sourceAccount(), req.amount(), req.channel(),
                MDC.get("correlationId"), user.username()));
    }

    public TransactionResult transfer(AuthenticatedUser user, String idempotencyKey, TransferRequest req) {
        String id = resolveId(idempotencyKey, req.transactionId());
        requireApiChannel(req.channel());
        policy.requireCanOperate(user, req.sourceAccount());        // only the SOURCE must be yours
        return execution.execute(TransactionCommand.transfer(id, req.sourceAccount(), req.destinationAccount(),
                req.amount(), req.channel(), MDC.get("correlationId"), user.username()));
    }

    public TransactionView get(AuthenticatedUser user, String transactionId) {
        var stored = transactions.findByTransactionId(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found."));
        policy.requireCanView(user, stored);
        return stored.toView();
    }

    public List<AuditEntryView> audit(String transactionId) {
        List<AuditEntryView> trail = transactions.findAudit(transactionId);
        if (trail.isEmpty()) {
            throw new ResourceNotFoundException("Transaction not found.");
        }
        return trail;
    }

    /**
     * transactionId (body) is THE idempotency key. The optional Idempotency-Key header is an alias:
     * if only one is sent it is used; if both are sent they must be identical.
     */
    public static String resolveId(String header, String bodyId) {
        if (header == null || header.isBlank()) {
            if (bodyId == null || bodyId.isBlank()) {
                throw new InvalidTransactionException("transactionId (or Idempotency-Key header) is required.");
            }
            return bodyId;
        }
        if (!ID.matcher(header).matches()) {
            throw new InvalidTransactionException("Idempotency-Key must be 6-64 characters: letters, digits, '_' or '-'.");
        }
        if (bodyId != null && !bodyId.isBlank() && !bodyId.equals(header)) {
            throw new InvalidTransactionException("Idempotency-Key header and transactionId must match when both are sent.");
        }
        return header;
    }

    private static void requireApiChannel(Channel channel) {
        if (channel == Channel.SYSTEM) {
            throw new InvalidTransactionException("Channel SYSTEM is reserved for internal processing.");
        }
    }
}
