package com.altbank.transaction;

import com.altbank.domain.ErrorCode;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.logging.AccountMasker;
import com.altbank.logging.ExceptionSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

import static net.logstash.logback.argument.StructuredArguments.kv;

/**
 * Application-log side of transaction processing (the persisted business audit lives in transaction_audit).
 *
 * transactionId, operation and correlationId are NOT passed as arguments here: the processor puts them into the
 * SLF4J MDC for the whole request and the JSON encoder emits MDC entries as top-level fields. Passing them again
 * produced duplicate JSON keys. Account numbers are always masked; exceptions are logged through
 * {@link ExceptionSanitizer} (never the raw message or stack trace, which may contain row data).
 *
 * Levels: INFO = success; WARN = business rejection, conflicts, retried DB conflicts;
 * ERROR = technical failure (rolled back) or audit-write failure.
 */
final class OutcomeLogger {

    private static final Logger log = LoggerFactory.getLogger(OutcomeLogger.class);

    private OutcomeLogger() {
    }

    static void outcome(TransactionCommand cmd, TransactionResult r, long ms) {
        Object[] common = {
                kv("sourceAccount", AccountMasker.mask(cmd.sourceAccount())),
                kv("destinationAccount", AccountMasker.mask(cmd.destinationAccount())),
                kv("status", r.status().name()), kv("durationMs", ms), kv("channel", cmd.channel().name()),
                kv("duplicate", r.duplicate())};
        if (r.isSuccess()) {
            log.info("transaction processed", common);
        } else if (ErrorCode.PROCESSING_ERROR.name().equals(r.errorCode())) {
            log.error("transaction failed", append(common, kv("errorCategory", r.errorCode())));
        } else {
            log.warn("transaction not successful",
                    append(common, kv("errorCategory", String.valueOf(r.errorCode())), kv("reason", r.failureReason())));
        }
    }

    static void conflict(TransactionCommand cmd, long ms) {
        log.warn("transaction id reused with a different request",
                kv("sourceAccount", AccountMasker.mask(cmd.sourceAccount())),
                kv("destinationAccount", AccountMasker.mask(cmd.destinationAccount())),
                kv("status", "CONFLICT"), kv("durationMs", ms), kv("channel", cmd.channel().name()),
                kv("errorCategory", ErrorCode.DUPLICATE_TRANSACTION.name()));
    }

    static void retry(int attempt) {
        log.warn("transient database conflict, retrying", kv("attempt", attempt), kv("errorCategory", "DB_CONFLICT"));
    }

    static void technicalError(Throwable cause) {
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(cause);
        log.error("transaction rolled back after technical error", kv("errorCategory", ErrorCode.PROCESSING_ERROR.name()),
                kv("exception", s.type()), kv("rootCause", s.rootType()), kv("sqlState", s.sqlState()),
                kv("location", s.location()));
    }

    static void auditWriteFailed(Throwable cause) {
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(cause);
        log.error("could not record failed transaction", kv("errorCategory", "AUDIT_WRITE_FAILED"),
                kv("exception", s.type()), kv("rootCause", s.rootType()), kv("sqlState", s.sqlState()),
                kv("location", s.location()));
    }

    static void auditEventFailed(Throwable cause) {
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(cause);
        log.warn("could not record duplicate-conflict audit event", kv("errorCategory", "AUDIT_WRITE_FAILED"),
                kv("exception", s.type()), kv("rootCause", s.rootType()), kv("sqlState", s.sqlState()));
    }

    private static Object[] append(Object[] base, Object... extra) {
        Object[] out = Arrays.copyOf(base, base.length + extra.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }
}
