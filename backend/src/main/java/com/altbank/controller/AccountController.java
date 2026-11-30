package com.altbank.controller;

import com.altbank.dto.AccountView;
import com.altbank.dto.BalanceView;
import com.altbank.dto.CreateAccountRequest;
import com.altbank.dto.Patterns;
import com.altbank.dto.TransactionView;
import com.altbank.dto.UpdateAccountStatusRequest;
import com.altbank.security.AuthenticatedUser;
import com.altbank.service.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping
    public ResponseEntity<AccountView> create(@Valid @RequestBody CreateAccountRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(accounts.create(request));
    }

    /** Customers: their own accounts. */
    @GetMapping("/mine")
    public List<AccountView> mine(@AuthenticationPrincipal AuthenticatedUser user) {
        return accounts.mine(user);
    }

    /** Staff lookup by customer number. */
    @GetMapping
    public List<AccountView> byCustomer(@AuthenticationPrincipal AuthenticatedUser user,
                                        @RequestParam @Pattern(regexp = "^CUST[0-9A-Z]{4,16}$") String customerNumber) {
        if (!user.role().canReadAll()) {
            throw new com.altbank.exception.UnauthorizedTransactionException();
        }
        return accounts.forCustomer(customerNumber);
    }

    @GetMapping("/{accountNumber}")
    public AccountView get(@AuthenticationPrincipal AuthenticatedUser user,
                           @PathVariable @Pattern(regexp = Patterns.ACCOUNT_NUMBER) String accountNumber) {
        return accounts.get(user, accountNumber);
    }

    @GetMapping("/{accountNumber}/balance")
    public BalanceView balance(@AuthenticationPrincipal AuthenticatedUser user,
                               @PathVariable @Pattern(regexp = Patterns.ACCOUNT_NUMBER) String accountNumber) {
        return accounts.balance(user, accountNumber);
    }

    @GetMapping("/{accountNumber}/transactions")
    public List<TransactionView> history(@AuthenticationPrincipal AuthenticatedUser user,
                                         @PathVariable @Pattern(regexp = Patterns.ACCOUNT_NUMBER) String accountNumber,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        return accounts.history(user, accountNumber, page, size);
    }

    @PatchMapping("/{accountNumber}/status")
    public ResponseEntity<Void> updateStatus(@PathVariable @Pattern(regexp = Patterns.ACCOUNT_NUMBER) String accountNumber,
                                             @Valid @RequestBody UpdateAccountStatusRequest request) {
        accounts.updateStatus(accountNumber, request.status());
        return ResponseEntity.noContent().build();
    }
}
