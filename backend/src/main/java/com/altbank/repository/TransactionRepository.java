package com.altbank.repository;

import com.altbank.domain.Channel;
import com.altbank.domain.Money;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionLifecycle;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.domain.TransactionType;
import com.altbank.dto.AuditEntryView;
import com.altbank.dto.TransactionView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class TransactionRepository {

    /** Row as stored, plus the owners of the referenced accounts (for authorization decisions). */
    public record StoredTransaction(long id, String transactionId, TransactionType type, TransactionStatus status,
                                    BigDecimal amount, String currency, String sourceAccount, String destinationAccount,
                                    Channel channel, String errorCategory, String failureReason, String correlationId,
                                    String requestedBy, Instant createdAt, Instant processedAt, Long durationMs,
                                    Long sourceCustomerId, Long destinationCustomerId) {

        public TransactionResult toResult() {
            return new TransactionResult(transactionId, type, status, Money.display(amount),
                    currency, sourceAccount, destinationAccount, channel, errorCategory, failureReason, correlationId,
                    processedAt, durationMs, false);
        }

        public TransactionView toView() {
            return new TransactionView(transactionId, type, status, Money.display(amount), currency, sourceAccount, destinationAccount,
                    channel, errorCategory, failureReason, correlationId, createdAt, processedAt, durationMs);
        }
    }

    private static final String SELECT = """
            SELECT t.id, t.transaction_id, t.type, t.status, t.amount, t.currency, t.source_account_no,
                   t.destination_account_no, t.channel, t.error_category, t.failure_reason, t.correlation_id,
                   t.requested_by, t.created_at, t.processed_at, t.duration_ms,
                   sa.customer_id AS source_customer_id, da.customer_id AS destination_customer_id
            FROM bank_transaction t
            LEFT JOIN account sa ON sa.id = t.source_account_id
            LEFT JOIN account da ON da.id = t.destination_account_id
            """;

    private static final RowMapper<StoredTransaction> MAPPER = (rs, i) -> {
        long dur = rs.getLong("duration_ms");
        Long duration = rs.wasNull() ? null : dur;
        long sc = rs.getLong("source_customer_id");
        Long sourceCustomer = rs.wasNull() ? null : sc;
        long dc = rs.getLong("destination_customer_id");
        Long destCustomer = rs.wasNull() ? null : dc;
        Timestamp processed = rs.getTimestamp("processed_at");
        return new StoredTransaction(rs.getLong("id"), rs.getString("transaction_id"),
                TransactionType.valueOf(rs.getString("type")), TransactionStatus.valueOf(rs.getString("status")),
                rs.getBigDecimal("amount"), rs.getString("currency").trim(), rs.getString("source_account_no"),
                rs.getString("destination_account_no"), Channel.valueOf(rs.getString("channel")),
                rs.getString("error_category"), rs.getString("failure_reason"), rs.getString("correlation_id"),
                rs.getString("requested_by"), rs.getTimestamp("created_at").toInstant(),
                processed == null ? null : processed.toInstant(), duration, sourceCustomer, destCustomer);
    };

    private final JdbcTemplate jdbc;

    public TransactionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Idempotency gate. INSERT ... ON CONFLICT DO NOTHING on the UNIQUE(transaction_id) index:
     * a concurrent duplicate blocks here until the first transaction commits/rolls back, then either
     * inserts (first one rolled back) or gets no row back (first one committed => this is a replay).
     */
    public Optional<Long> claim(TransactionCommand cmd) {
        List<Long> ids = jdbc.queryForList("""
                INSERT INTO bank_transaction (transaction_id, type, source_account_no, destination_account_no, amount,
                                              currency, status, channel, requested_by, correlation_id,
                                              processed_by_thread, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'RECEIVED', ?, ?, ?, ?, now())
                ON CONFLICT (transaction_id) DO NOTHING
                RETURNING id""", Long.class,
                cmd.transactionId(), cmd.type().name(), cmd.sourceAccount(), cmd.destinationAccount(),
                Money.storable(cmd.amount()), cmd.currency(), cmd.channel().name(), cmd.requestedBy(),
                cmd.correlationId(), Thread.currentThread().getName());
        return ids.stream().findFirst();
    }

    public Optional<StoredTransaction> findByTransactionId(String transactionId) {
        return jdbc.query(SELECT + " WHERE t.transaction_id = ?", MAPPER, transactionId).stream().findFirst();
    }

    public void finish(long id, TransactionStatus status, String errorCategory, String reason, Long sourceAccountId,
                       Long destinationAccountId, long durationMs) {
        jdbc.update("""
                UPDATE bank_transaction
                SET status = ?, error_category = ?, failure_reason = ?, source_account_id = ?,
                    destination_account_id = ?, processed_at = now(), duration_ms = ?, processed_by_thread = ?
                WHERE id = ?""", status.name(), errorCategory, reason, sourceAccountId, destinationAccountId,
                durationMs, Thread.currentThread().getName(), id);
    }

    public void insertAuditTrail(long txnRef, TransactionLifecycle lifecycle, TransactionCommand cmd, long durationMs) {
        List<Object[]> rows = new ArrayList<>();
        String thread = Thread.currentThread().getName();
        for (TransactionLifecycle.StatusChange c : lifecycle.changes()) {
            rows.add(new Object[]{txnRef, c.from().name(), c.to().name(), c.reason(), cmd.requestedBy(),
                    cmd.channel().name(), thread, c.to().isTerminal() ? durationMs : null, cmd.correlationId()});
        }
        jdbc.batchUpdate("""
                INSERT INTO transaction_audit (transaction_ref, previous_status, new_status, reason, actor, channel,
                                               thread_name, duration_ms, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", rows);
    }

    /**
     * Records a non-lifecycle audit event (duplicate replay / conflict) for an existing transaction.
     * Never touches balances; the previous and new status are both the transaction's current terminal status.
     */
    public void insertAuditEvent(long txnRef, String eventType, TransactionStatus status, String reason,
                                 TransactionCommand cmd) {
        jdbc.update("""
                INSERT INTO transaction_audit (transaction_ref, event_type, previous_status, new_status, reason, actor,
                                               channel, thread_name, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", txnRef, eventType, status.name(), status.name(), reason,
                cmd.requestedBy(), cmd.channel().name(), Thread.currentThread().getName(), cmd.correlationId());
    }

    public void insertFailure(long txnRef, String category, String reason, String technicalDetail) {
        jdbc.update("""
                INSERT INTO failed_transaction (transaction_ref, error_category, reason, technical_detail, thread_name)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (transaction_ref) DO NOTHING""",
                txnRef, category, reason, technicalDetail, Thread.currentThread().getName());
    }

    /** Statement for one account: both legs, newest first; each branch uses its own partial index. */
    public List<StoredTransaction> findForAccount(long accountId, int limit, int offset) {
        return jdbc.query("""
                SELECT * FROM (
                  SELECT t.id, t.transaction_id, t.type, t.status, t.amount, t.currency, t.source_account_no,
                         t.destination_account_no, t.channel, t.error_category, t.failure_reason, t.correlation_id,
                         t.requested_by, t.created_at, t.processed_at, t.duration_ms,
                         NULL::bigint AS source_customer_id, NULL::bigint AS destination_customer_id
                  FROM bank_transaction t WHERE t.source_account_id = ?
                  UNION ALL
                  SELECT t.id, t.transaction_id, t.type, t.status, t.amount, t.currency, t.source_account_no,
                         t.destination_account_no, t.channel, t.error_category, t.failure_reason, t.correlation_id,
                         t.requested_by, t.created_at, t.processed_at, t.duration_ms,
                         NULL::bigint, NULL::bigint
                  FROM bank_transaction t WHERE t.destination_account_id = ?
                ) s ORDER BY s.created_at DESC, s.id DESC LIMIT ? OFFSET ?""",
                MAPPER, accountId, accountId, limit, offset);
    }

    public List<AuditEntryView> findAudit(String transactionId) {
        return jdbc.query("""
                SELECT a.previous_status, a.new_status, a.reason, a.actor, a.channel, a.thread_name, a.duration_ms,
                       a.correlation_id, a.created_at, a.event_type
                FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref
                WHERE t.transaction_id = ? ORDER BY a.id""",
                (rs, i) -> {
                    long d = rs.getLong("duration_ms");
                    return new AuditEntryView(rs.getString("previous_status"), rs.getString("new_status"),
                            rs.getString("reason"), rs.getString("actor"), rs.getString("channel"),
                            rs.getString("thread_name"), rs.wasNull() ? null : d, rs.getString("correlation_id"),
                            rs.getTimestamp("created_at").toInstant(), rs.getString("event_type"));
                }, transactionId);
    }
}
