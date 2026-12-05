package com.altbank.transaction;

import com.altbank.domain.AccountStatus;
import com.altbank.domain.ErrorCode;
import com.altbank.domain.Money;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionLifecycle;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.exception.AccountNotFoundException;
import com.altbank.exception.AltBankException;
import com.altbank.exception.BusinessRuleException;
import com.altbank.exception.DuplicateTransactionException;
import com.altbank.exception.InactiveAccountException;
import com.altbank.exception.InsufficientBalanceException;
import com.altbank.exception.InvalidTransactionException;
import com.altbank.exception.TransactionProcessingException;
import com.altbank.logging.AccountMasker;
import com.altbank.metrics.TransactionMetrics;
import com.altbank.repository.AccountRepository;
import com.altbank.repository.AccountRepository.AccountRow;
import com.altbank.repository.TransactionRepository;
import com.altbank.repository.TransactionRepository.StoredTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static net.logstash.logback.argument.StructuredArguments.kv;

/**
 * The money-moving engine. ONE database transaction per request:
 * claim transaction ID (idempotency) -> validate -> lock accounts (ascending id) -> check -> debit/credit ->
 * final status + audit -> COMMIT. "Success" is only reported after the commit returned.
 *
 * Business rejections (no money moved) are recorded and committed in the same transaction.
 * Unexpected errors roll everything back; the failure is then recorded in a second, small transaction.
 */
@Service
public class TransactionProcessor {

    private static final Logger log = LoggerFactory.getLogger(TransactionProcessor.class);
    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate tx;
    private final TransactionRepository transactions;
    private final AccountRepository accounts;
    private final TransactionValidator validator;
    private final ProcessingHooks hooks;
    private final TransactionMetrics metrics;

    public TransactionProcessor(PlatformTransactionManager txManager, TransactionRepository transactions,
                                AccountRepository accounts, TransactionValidator validator, ProcessingHooks hooks,
                                TransactionMetrics metrics) {
        this.tx = new TransactionTemplate(txManager);   // default isolation (READ COMMITTED) + row locks
        this.transactions = transactions;
        this.accounts = accounts;
        this.validator = validator;
        this.hooks = hooks;
        this.metrics = metrics;
    }

    /** Which accounts were actually located/locked (written to the transaction row for traceability). */
    private static final class Touched {
        Long sourceId;
        Long destinationId;
    }

    public TransactionResult process(TransactionCommand cmd) {
        long startNanos = System.nanoTime();
        MDC.put("transactionId", cmd.transactionId());
        MDC.put("operation", cmd.type().name());
        if (cmd.correlationId() != null) {
            MDC.put("correlationId", cmd.correlationId());
        }
        try {
            TransactionResult result = runWithRetry(cmd, startNanos);
            long ms = elapsedMs(startNanos);
            metrics.record(result, ms);
            logOutcome(cmd, result, ms);
            return result;
        } finally {
            MDC.remove("transactionId");
            MDC.remove("operation");
            MDC.remove("correlationId");
        }
    }

    private TransactionResult runWithRetry(TransactionCommand cmd, long startNanos) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return tx.execute(ts -> processInTransaction(cmd, startNanos));
            } catch (DuplicateTransactionException e) {
                throw e;
            } catch (ConcurrencyFailureException e) {
                // deadlock victim / lock timeout: transaction fully rolled back, safe to retry (bounded)
                last = e;
                log.warn("transient database conflict, retrying", kv("attempt", attempt), kv("errorCategory", "DB_CONFLICT"));
                backoff(attempt);
            } catch (RuntimeException e) {
                last = e;
                break;
            }
        }
        return recordTechnicalFailure(cmd, last, startNanos);
    }

    private TransactionResult processInTransaction(TransactionCommand cmd, long startNanos) {
        Optional<Long> claimed = transactions.claim(cmd);
        if (claimed.isEmpty()) {
            return replay(cmd);
        }
        long txnRef = claimed.get();
        TransactionLifecycle lifecycle = new TransactionLifecycle();
        Touched touched = new Touched();
        try {
            BigDecimal amount = validator.validate(cmd);                 // may reject before any account access
            lifecycle.moveTo(TransactionStatus.PROCESSING, "Validation passed");
            applyMoneyMovement(cmd, amount, touched);                    // locks + balance changes
            lifecycle.moveTo(TransactionStatus.SUCCESS, null);
            return finish(cmd, txnRef, lifecycle, touched, null, null, startNanos);
        } catch (BusinessRuleException e) {
            // Thrown only before any balance UPDATE, so committing the recorded rejection moves no money.
            lifecycle.moveTo(e.outcomeStatus(), e.getMessage());
            transactions.insertFailure(txnRef, e.code().name(), e.getMessage(), null);
            return finish(cmd, txnRef, lifecycle, touched, e.code().name(), e.getMessage(), startNanos);
        }
    }

    private void applyMoneyMovement(TransactionCommand cmd, BigDecimal amount, Touched touched) {
        switch (cmd.type()) {
            case DEPOSIT -> {
                AccountRow dest = requireActive(accounts.lockByNumber(cmd.destinationAccount()), cmd);
                touched.destinationId = dest.id();
                accounts.credit(dest.id(), amount);
            }
            case WITHDRAWAL -> {
                AccountRow src = requireActive(accounts.lockByNumber(cmd.sourceAccount()), cmd);
                touched.sourceId = src.id();
                debit(src, amount);
            }
            case TRANSFER -> transfer(cmd, amount, touched);
        }
    }

    private void transfer(TransactionCommand cmd, BigDecimal amount, Touched touched) {
        long srcId = accounts.findIdByNumber(cmd.sourceAccount()).orElseThrow(AccountNotFoundException::new);
        long dstId = accounts.findIdByNumber(cmd.destinationAccount()).orElseThrow(AccountNotFoundException::new);

        // Deterministic lock order (ascending account id) => no circular wait => no lock-order deadlocks.
        long firstId = Math.min(srcId, dstId);
        long secondId = Math.max(srcId, dstId);
        AccountRow first = accounts.lockById(firstId).orElseThrow(AccountNotFoundException::new);
        AccountRow second = accounts.lockById(secondId).orElseThrow(AccountNotFoundException::new);
        AccountRow src = first.id() == srcId ? first : second;
        AccountRow dst = first.id() == srcId ? second : first;
        touched.sourceId = src.id();
        touched.destinationId = dst.id();

        requireActive(Optional.of(src), cmd);
        requireActive(Optional.of(dst), cmd);
        if (src.balance().compareTo(amount) < 0) {
            throw new InsufficientBalanceException();
        }
        debit(src, amount);
        hooks.afterDebit(cmd);                      // no-op in production; fault injection in rollback tests
        if (accounts.credit(dst.id(), amount) != 1) {
            throw new TransactionProcessingException("Credit affected an unexpected number of rows");
        }
    }

    private void debit(AccountRow src, BigDecimal amount) {
        if (src.balance().compareTo(amount) < 0) {
            throw new InsufficientBalanceException();
        }
        // Guarded UPDATE (balance >= amount). Anything but exactly one row is an invariant breach => rollback.
        if (accounts.debit(src.id(), amount) != 1) {
            throw new TransactionProcessingException("Guarded debit affected an unexpected number of rows");
        }
    }

    private AccountRow requireActive(Optional<AccountRow> row, TransactionCommand cmd) {
        AccountRow account = row.orElseThrow(AccountNotFoundException::new);
        if (account.status() != AccountStatus.ACTIVE) {
            throw new InactiveAccountException();
        }
        if (!account.currency().equals(cmd.currency())) {
            throw new InvalidTransactionException(ErrorCode.CURRENCY_MISMATCH, "Account currency does not match the transaction currency.");
        }
        return account;
    }

    private TransactionResult finish(TransactionCommand cmd, long txnRef, TransactionLifecycle lifecycle, Touched touched,
                                     String errorCode, String reason, long startNanos) {
        long ms = elapsedMs(startNanos);
        TransactionStatus status = lifecycle.current();
        transactions.finish(txnRef, status, errorCode, reason, touched.sourceId, touched.destinationId, ms);
        transactions.insertAuditTrail(txnRef, lifecycle, cmd, ms);
        return new TransactionResult(cmd.transactionId(), cmd.type(), status,
                cmd.amount() == null ? null : Money.display(Money.storable(cmd.amount())),
                cmd.currency(), cmd.sourceAccount(), cmd.destinationAccount(), cmd.channel(), errorCode, reason,
                cmd.correlationId(), Instant.now(), ms, false);
    }

    /** Duplicate transactionId: no financial effect; return the stored outcome if it is the same request. */
    private TransactionResult replay(TransactionCommand cmd) {
        StoredTransaction stored = transactions.findByTransactionId(cmd.transactionId())
                .orElseThrow(() -> new TransactionProcessingException("Idempotency conflict without stored transaction"));
        boolean samePayload = stored.type() == cmd.type()
                && Objects.equals(stored.sourceAccount(), cmd.sourceAccount())
                && Objects.equals(stored.destinationAccount(), cmd.destinationAccount())
                && stored.currency().equals(cmd.currency())
                && sameAmount(stored.amount(), Money.storable(cmd.amount()))
                && stored.requestedBy().equals(cmd.requestedBy());
        if (!samePayload) {
            throw new DuplicateTransactionException();
        }
        return stored.toResult().asDuplicate();
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return (a == null || b == null) ? a == b : a.compareTo(b) == 0;
    }

    /** The main transaction rolled back. Persist the FAILED outcome (and audit) in a fresh small transaction. */
    private TransactionResult recordTechnicalFailure(TransactionCommand cmd, RuntimeException cause, long startNanos) {
        metrics.recordTechnicalError();
        log.error("transaction rolled back after technical error", kv("errorCategory", ErrorCode.PROCESSING_ERROR.name()),
                kv("exception", cause == null ? "unknown" : cause.getClass().getSimpleName()), cause);
        try {
            return tx.execute(ts -> {
                Optional<Long> claimed = transactions.claim(cmd);
                if (claimed.isEmpty()) {
                    return replay(cmd);
                }
                TransactionLifecycle lifecycle = new TransactionLifecycle();
                lifecycle.moveTo(TransactionStatus.FAILED, TransactionProcessingException.PUBLIC_MESSAGE);
                String detail = cause == null ? null : truncate(cause.getClass().getSimpleName() + ": " + cause.getMessage(), 500);
                transactions.insertFailure(claimed.get(), ErrorCode.PROCESSING_ERROR.name(), TransactionProcessingException.PUBLIC_MESSAGE, detail);
                return finish(cmd, claimed.get(), lifecycle, new Touched(), ErrorCode.PROCESSING_ERROR.name(),
                        TransactionProcessingException.PUBLIC_MESSAGE, startNanos);
            });
        } catch (AltBankException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("could not record failed transaction", kv("errorCategory", "AUDIT_WRITE_FAILED"), e);
            throw new TransactionProcessingException(TransactionProcessingException.PUBLIC_MESSAGE, e);
        }
    }

    private void logOutcome(TransactionCommand cmd, TransactionResult r, long ms) {
        Object[] common = {kv("transactionId", cmd.transactionId()), kv("operation", cmd.type().name()),
                kv("sourceAccount", AccountMasker.mask(cmd.sourceAccount())),
                kv("destinationAccount", AccountMasker.mask(cmd.destinationAccount())),
                kv("status", r.status().name()), kv("durationMs", ms), kv("channel", cmd.channel().name()),
                kv("duplicate", r.duplicate())};
        if (r.isSuccess()) {
            log.info("transaction processed", common);
        } else if (r.errorCode() != null && ErrorCode.PROCESSING_ERROR.name().equals(r.errorCode())) {
            log.error("transaction failed", append(common, kv("errorCategory", r.errorCode())));
        } else {
            log.warn("transaction not successful", append(common, kv("errorCategory", String.valueOf(r.errorCode())),
                    kv("reason", r.failureReason())));
        }
    }

    private static Object[] append(Object[] base, Object extra, Object extra2) {
        Object[] out = java.util.Arrays.copyOf(base, base.length + 2);
        out[base.length] = extra;
        out[base.length + 1] = extra2;
        return out;
    }

    private static Object[] append(Object[] base, Object extra) {
        Object[] out = java.util.Arrays.copyOf(base, base.length + 1);
        out[base.length] = extra;
        return out;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(10L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
