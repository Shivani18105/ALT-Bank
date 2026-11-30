package com.altbank.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class CustomerRepository {

    private final JdbcTemplate jdbc;

    public CustomerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns the new customer's id and number. */
    public record Created(long id, String customerNumber) {}

    public Created create(String firstName, String lastName, String email, String phone) {
        return jdbc.queryForObject("""
                INSERT INTO customer (customer_number, first_name, last_name, email, phone)
                VALUES ('CUST' || nextval('customer_number_seq')::text, ?, ?, ?, ?)
                RETURNING id, customer_number""",
                (rs, i) -> new Created(rs.getLong("id"), rs.getString("customer_number")),
                firstName, lastName, email, phone);
    }

    public Optional<Long> findIdByNumber(String customerNumber) {
        return jdbc.queryForList("SELECT id FROM customer WHERE customer_number = ?", Long.class, customerNumber)
                .stream().findFirst();
    }

    public Optional<String> findNumberById(long id) {
        return jdbc.queryForList("SELECT customer_number FROM customer WHERE id = ?", String.class, id)
                .stream().findFirst();
    }
}
