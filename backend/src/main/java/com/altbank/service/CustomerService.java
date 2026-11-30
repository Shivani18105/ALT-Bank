package com.altbank.service;

import com.altbank.domain.Role;
import com.altbank.dto.CreateCustomerRequest;
import com.altbank.dto.CustomerView;
import com.altbank.repository.CustomerRepository;
import com.altbank.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
public class CustomerService {

    private final CustomerRepository customers;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public CustomerService(CustomerRepository customers, UserRepository users, PasswordEncoder encoder) {
        this.customers = customers;
        this.users = users;
        this.encoder = encoder;
    }

    /** Customer row and login credentials are created atomically. */
    @Transactional
    public CustomerView create(CreateCustomerRequest req) {
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        var created = customers.create(req.firstName().trim(), req.lastName().trim(), email, req.phone());
        users.create(email, encoder.encode(req.initialPassword()), Role.CUSTOMER, created.id());
        return new CustomerView(created.customerNumber(), email);
    }
}
