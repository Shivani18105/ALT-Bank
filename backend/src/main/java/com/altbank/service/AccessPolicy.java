package com.altbank.service;

import com.altbank.domain.Role;
import com.altbank.exception.ResourceNotFoundException;
import com.altbank.exception.UnauthorizedTransactionException;
import com.altbank.repository.AccountRepository;
import com.altbank.repository.AccountRepository.AccountRow;
import com.altbank.repository.TransactionRepository.StoredTransaction;
import com.altbank.security.AuthenticatedUser;
import org.springframework.stereotype.Component;

/**
 * Object-level authorization (IDOR defence). Role checks on URLs are coarse; this decides per account/transaction.
 * Customers never learn whether someone else's account exists: foreign and unknown accounts look the same.
 */
@Component
public class AccessPolicy {

    private final AccountRepository accounts;

    public AccessPolicy(AccountRepository accounts) {
        this.accounts = accounts;
    }

    /** Debit side (withdraw / transfer source) and deposit target: customers only on their own accounts. */
    public void requireCanOperate(AuthenticatedUser user, String accountNumber) {
        if (user.role().isOperator()) {
            return;
        }
        if (user.role() != Role.CUSTOMER || !ownsAccount(user, accountNumber)) {
            throw new UnauthorizedTransactionException();
        }
    }

    /** Read access to an account: owner, operators, auditors. Foreign accounts => 404. */
    public AccountRow requireCanView(AuthenticatedUser user, String accountNumber) {
        AccountRow row = accounts.findByNumber(accountNumber).orElseThrow(() -> new ResourceNotFoundException("Account not found."));
        if (user.role().canReadAll() || (user.customerId() != null && user.customerId() == row.customerId())) {
            return row;
        }
        throw new ResourceNotFoundException("Account not found.");
    }

    public void requireCanView(AuthenticatedUser user, StoredTransaction txn) {
        if (user.role().canReadAll()) {
            return;
        }
        Long cid = user.customerId();
        boolean involved = user.username().equals(txn.requestedBy())
                || (cid != null && (cid.equals(txn.sourceCustomerId()) || cid.equals(txn.destinationCustomerId())));
        if (!involved) {
            throw new ResourceNotFoundException("Transaction not found.");
        }
    }

    private boolean ownsAccount(AuthenticatedUser user, String accountNumber) {
        if (user.customerId() == null) {
            return false;
        }
        return accounts.findByNumber(accountNumber).map(a -> a.customerId() == user.customerId()).orElse(false);
    }
}
