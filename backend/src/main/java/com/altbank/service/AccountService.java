package com.altbank.service;

import com.altbank.domain.AccountStatus;
import com.altbank.dto.AccountView;
import com.altbank.dto.BalanceView;
import com.altbank.dto.CreateAccountRequest;
import com.altbank.dto.TransactionView;
import com.altbank.exception.ResourceNotFoundException;
import com.altbank.repository.AccountRepository;
import com.altbank.repository.AccountRepository.AccountRow;
import com.altbank.repository.CustomerRepository;
import com.altbank.repository.TransactionRepository;
import com.altbank.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AccountService {

    private static final int MAX_PAGE_SIZE = 100;

    private final AccountRepository accounts;
    private final CustomerRepository customers;
    private final TransactionRepository transactions;
    private final AccessPolicy policy;

    public AccountService(AccountRepository accounts, CustomerRepository customers, TransactionRepository transactions,
                          AccessPolicy policy) {
        this.accounts = accounts;
        this.customers = customers;
        this.transactions = transactions;
        this.policy = policy;
    }

    public AccountView create(CreateAccountRequest req) {
        long customerId = customers.findIdByNumber(req.customerNumber())
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found."));
        String number = accounts.create(customerId, req.accountType().name());
        return toView(accounts.findByNumber(number).orElseThrow());
    }

    public AccountView get(AuthenticatedUser user, String accountNumber) {
        return toView(policy.requireCanView(user, accountNumber));
    }

    public BalanceView balance(AuthenticatedUser user, String accountNumber) {
        AccountRow row = policy.requireCanView(user, accountNumber);
        return new BalanceView(row.accountNumber(), row.balance(), row.currency());
    }

    public List<AccountView> mine(AuthenticatedUser user) {
        if (user.customerId() == null) {
            return List.of();
        }
        return accounts.findByCustomerId(user.customerId()).stream().map(AccountService::toView).toList();
    }

    public List<AccountView> forCustomer(String customerNumber) {
        return accounts.findByCustomerNumber(customerNumber).stream().map(AccountService::toView).toList();
    }

    public void updateStatus(String accountNumber, AccountStatus status) {
        if (accounts.updateStatus(accountNumber, status) == 0) {
            throw new ResourceNotFoundException("Account not found.");
        }
    }

    public List<TransactionView> history(AuthenticatedUser user, String accountNumber, int page, int size) {
        AccountRow row = policy.requireCanView(user, accountNumber);
        int limit = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int offset = Math.max(0, page) * limit;
        return transactions.findForAccount(row.id(), limit, offset).stream()
                .map(TransactionRepository.StoredTransaction::toView).toList();
    }

    private static AccountView toView(AccountRow r) {
        return new AccountView(r.accountNumber(), r.customerNumber(), r.accountType(), r.balance(), r.currency(),
                r.status(), r.createdAt());
    }
}
