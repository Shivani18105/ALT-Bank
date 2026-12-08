package com.altbank.integration;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;

/** One shared PostgreSQL container for all integration tests (singleton pattern); real DB, real locks. */
@SpringBootTest
@ActiveProfiles("test")
public abstract class AbstractPostgresIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final AtomicLong SEQ = new AtomicLong(5_000_000_000L);

    @Autowired
    protected JdbcTemplate jdbc;

    protected long customerId;

    @BeforeEach
    void createCustomer() {
        long n = SEQ.incrementAndGet();
        customerId = jdbc.queryForObject("""
                INSERT INTO customer (customer_number, first_name, last_name, email)
                VALUES (?, 'Test', 'Customer', ?) RETURNING id""", Long.class, "CUST" + n, "t" + n + "@example.test");
    }

    /** Creates an ACTIVE account with the given opening balance; returns its public account number. */
    protected String newAccount(String balance) {
        return newAccount(balance, "ACTIVE");
    }

    protected String newAccount(String balance, String status) {
        String number = "ALT" + SEQ.incrementAndGet();
        jdbc.update("INSERT INTO account (account_number, customer_id, account_type, balance, status) VALUES (?, ?, 'SAVINGS', ?, ?)",
                number, customerId, new BigDecimal(balance), status);
        return number;
    }

    protected BigDecimal balance(String accountNumber) {
        return jdbc.queryForObject("SELECT balance FROM account WHERE account_number = ?", BigDecimal.class, accountNumber);
    }

    protected String txnId(String prefix) {
        return prefix + SEQ.incrementAndGet();
    }

    protected long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }
}
