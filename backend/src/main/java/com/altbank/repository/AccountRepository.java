package com.altbank.repository;

import com.altbank.domain.AccountStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Plain parameterised SQL (no string concatenation of user input anywhere). */
@Repository
public class AccountRepository {

    public record AccountRow(long id, String accountNumber, long customerId, String customerNumber, String accountType,
                             BigDecimal balance, String currency, AccountStatus status, Instant createdAt) {}

    private static final String SELECT = """
            SELECT a.id, a.account_number, a.customer_id, c.customer_number, a.account_type, a.balance,
                   a.currency, a.status, a.created_at
            FROM account a JOIN customer c ON c.id = a.customer_id
            """;

    private static final RowMapper<AccountRow> MAPPER = (rs, i) -> new AccountRow(
            rs.getLong("id"), rs.getString("account_number"), rs.getLong("customer_id"), rs.getString("customer_number"),
            rs.getString("account_type"), rs.getBigDecimal("balance"), rs.getString("currency").trim(),
            AccountStatus.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> findIdByNumber(String accountNumber) {
        return jdbc.queryForList("SELECT id FROM account WHERE account_number = ?", Long.class, accountNumber)
                .stream().findFirst();
    }

    /** Pessimistic row lock: SELECT ... FOR UPDATE. Blocks until concurrent writers commit/rollback. */
    public Optional<AccountRow> lockById(long id) {
        return jdbc.query(SELECT + " WHERE a.id = ? FOR UPDATE OF a", MAPPER, id).stream().findFirst();
    }

    public Optional<AccountRow> lockByNumber(String accountNumber) {
        return jdbc.query(SELECT + " WHERE a.account_number = ? FOR UPDATE OF a", MAPPER, accountNumber).stream().findFirst();
    }

    public Optional<AccountRow> findByNumber(String accountNumber) {
        return jdbc.query(SELECT + " WHERE a.account_number = ?", MAPPER, accountNumber).stream().findFirst();
    }

    public List<AccountRow> findByCustomerId(long customerId) {
        return jdbc.query(SELECT + " WHERE a.customer_id = ? ORDER BY a.id", MAPPER, customerId);
    }

    public List<AccountRow> findByCustomerNumber(String customerNumber) {
        return jdbc.query(SELECT + " WHERE c.customer_number = ? ORDER BY a.id", MAPPER, customerNumber);
    }

    /** Guarded debit: the WHERE clause refuses to go negative even if the caller's check were wrong. */
    public int debit(long id, BigDecimal amount) {
        return jdbc.update("""
                UPDATE account SET balance = balance - ?, version = version + 1, updated_at = now()
                WHERE id = ? AND balance >= ?""", amount, id, amount);
    }

    public int credit(long id, BigDecimal amount) {
        return jdbc.update("""
                UPDATE account SET balance = balance + ?, version = version + 1, updated_at = now()
                WHERE id = ?""", amount, id);
    }

    public String create(long customerId, String accountType) {
        return jdbc.queryForObject("""
                INSERT INTO account (account_number, customer_id, account_type, balance, currency, status)
                VALUES ('ALT' || nextval('account_number_seq')::text, ?, ?, 0, 'INR', 'ACTIVE')
                RETURNING account_number""", String.class, customerId, accountType);
    }

    public int updateStatus(String accountNumber, AccountStatus status) {
        return jdbc.update("UPDATE account SET status = ?, updated_at = now() WHERE account_number = ?",
                status.name(), accountNumber);
    }
}
