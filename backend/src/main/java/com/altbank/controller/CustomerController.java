package com.altbank.controller;

import com.altbank.dto.CreateCustomerRequest;
import com.altbank.dto.CustomerView;
import com.altbank.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

    private final CustomerService customers;

    public CustomerController(CustomerService customers) {
        this.customers = customers;
    }

    /** BANK_EMPLOYEE / ADMIN only (enforced in SecurityConfig). */
    @PostMapping
    public ResponseEntity<CustomerView> create(@Valid @RequestBody CreateCustomerRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(customers.create(request));
    }
}
