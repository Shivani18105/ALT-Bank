package com.altbank.repository;

import com.altbank.domain.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public class UserRepository {

    public record UserRecord(long id, String username, String passwordHash, Role role, Long customerId,
                             boolean enabled, Instant lockedUntil) {}

    private static final RowMapper<UserRecord> MAPPER = (rs, i) -> {
        long cid = rs.getLong("customer_id");
        Long customerId = rs.wasNull() ? null : cid;
        var locked = rs.getTimestamp("locked_until");
        return new UserRecord(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"),
                Role.valueOf(rs.getString("role")), customerId, rs.getBoolean("enabled"),
                locked == null ? null : locked.toInstant());
    };

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserRecord> findByUsername(String username) {
        return jdbc.query("""
                SELECT id, username, password_hash, role, customer_id, enabled, locked_until
                FROM app_user WHERE username = ?""", MAPPER, username).stream().findFirst();
    }

    public void create(String username, String passwordHash, Role role, Long customerId) {
        jdbc.update("INSERT INTO app_user (username, password_hash, role, customer_id) VALUES (?, ?, ?, ?)",
                username, passwordHash, role.name(), customerId);
    }

    /** Atomic counter + lock in one statement (no read-modify-write race between concurrent attempts). */
    public void recordFailedLogin(long id, int maxAttempts, int lockMinutes) {
        jdbc.update("""
                UPDATE app_user SET
                  failed_login_attempts = CASE WHEN locked_until IS NOT NULL AND locked_until <= now()
                                               THEN 1 ELSE failed_login_attempts + 1 END,
                  locked_until = CASE
                     WHEN locked_until IS NOT NULL AND locked_until <= now() THEN NULL
                     WHEN failed_login_attempts + 1 >= ? THEN now() + make_interval(mins => ?)
                     ELSE locked_until END
                WHERE id = ?""", maxAttempts, lockMinutes, id);
    }

    public void recordSuccessfulLogin(long id) {
        jdbc.update("UPDATE app_user SET failed_login_attempts = 0, locked_until = NULL, last_login_at = now() WHERE id = ?", id);
    }
}
