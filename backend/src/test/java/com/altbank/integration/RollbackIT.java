package com.altbank.integration;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.transaction.TransactionProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A failure at any point inside the database transaction leaves NO partial money movement behind, the failure is
 * recorded (status FAILED, reason, audit) and the balances are exactly what they were before.
 */
@Import(ScriptedHooks.Config.class)
class RollbackIT extends AbstractPostgresIT {

    @Autowired TransactionProcessor processor;
    @Autowired ScriptedHooks hooks;

    @AfterEach
    void resetHooks() {
        hooks.reset();
    }

    private static java.util.function.Consumer<TransactionCommand> crashFor(String idPrefix) {
        return cmd -> {
            if (cmd.transactionId().startsWith(idPrefix)) {
                throw new IllegalStateException("simulated crash inside the database transaction");
            }
        };
    }

    /** Crash right after the debit was applied (withdrawal, transfer), before anything else is written. */
    private void crashAfterDebit(String idPrefix) {
        hooks.onAfterDebit(crashFor(idPrefix));
    }

    /** Crash right after the credit was applied (deposit, transfer), before the final status and audit rows. */
    private void crashAfterCredit(String idPrefix) {
        hooks.onAfterCredit(crashFor(idPrefix));
    }

    private void assertFailedAndRecorded(TransactionResult r, String id) {
        assertEquals(TransactionStatus.FAILED, r.status());
        assertEquals("PROCESSING_ERROR", r.errorCode());
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ? AND status = 'FAILED'", id));
        assertEquals(1, count("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id = f.transaction_ref WHERE t.transaction_id = ?", id));
        assertTrue(count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ?", id) >= 1);
    }

    @Test
    void failureBetweenDebitAndCredit_rollsBackTheDebit_andRecordsFailure() {
        crashAfterDebit("BOOM");
        String src = newAccount("1000.00");
        String dst = newAccount("200.00");
        String id = txnId("BOOM");

        TransactionResult r = processor.process(TransactionCommand.transfer(id, src, dst, new BigDecimal("300.00"),
                Channel.INTERNET_BANKING, "corr-test-0005", "tester"));

        assertFailedAndRecorded(r, id);
        assertEquals(0, balance(src).compareTo(new BigDecimal("1000.00")), "debit must have been rolled back");
        assertEquals(0, balance(dst).compareTo(new BigDecimal("200.00")), "credit never happened");
    }

    @Test
    void failureAfterCreditInTransfer_rollsBackBothLegs() {
        crashAfterCredit("BOOMC");
        String src = newAccount("1000.00");
        String dst = newAccount("200.00");
        String id = txnId("BOOMC");

        TransactionResult r = processor.process(TransactionCommand.transfer(id, src, dst, new BigDecimal("300.00"),
                Channel.INTERNET_BANKING, "corr-test-0006", "tester"));

        assertFailedAndRecorded(r, id);
        assertEquals(0, balance(src).compareTo(new BigDecimal("1000.00")), "debit must have been rolled back");
        assertEquals(0, balance(dst).compareTo(new BigDecimal("200.00")), "credit must have been rolled back");
    }

    @Test
    void failureAfterWithdrawalDebit_rollsBackTheWithdrawal() {
        crashAfterDebit("BOOMW");
        String acct = newAccount("1000.00");
        String id = txnId("BOOMW");

        TransactionResult r = processor.process(TransactionCommand.withdrawal(id, acct, new BigDecimal("400.00"),
                Channel.ATM, "corr-test-0007", "tester"));

        assertFailedAndRecorded(r, id);
        assertEquals(0, balance(acct).compareTo(new BigDecimal("1000.00")));
    }

    @Test
    void failureAfterDepositCredit_rollsBackTheDeposit() {
        crashAfterCredit("BOOMD");
        String acct = newAccount("1000.00");
        String id = txnId("BOOMD");

        TransactionResult r = processor.process(TransactionCommand.deposit(id, acct, new BigDecimal("400.00"),
                Channel.BRANCH, "corr-test-0008", "tester"));

        assertFailedAndRecorded(r, id);
        assertEquals(0, balance(acct).compareTo(new BigDecimal("1000.00")));
    }

    @Test
    void technicalDetailNeverContainsRowDataOrAccountNumbers() {
        // A REAL database error whose PostgreSQL message contains the failing row ("Failing row contains (...)").
        String acct = newAccount("1234.56");
        String id = txnId("SANI");
        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(id)) {
                jdbc.update("UPDATE account SET balance = -777.77 WHERE account_number = ?", acct);
            }
        });

        TransactionResult r = processor.process(TransactionCommand.withdrawal(id, acct, new BigDecimal("100.00"),
                Channel.ATM, "corr-test-0009", "tester"));

        assertEquals(TransactionStatus.FAILED, r.status());
        String detail = jdbc.queryForObject("SELECT f.technical_detail FROM failed_transaction f JOIN bank_transaction t ON t.id = f.transaction_ref WHERE t.transaction_id = ?", String.class, id);
        assertTrue(detail.contains("sqlState=23514"), "check_violation SQLSTATE expected: " + detail);
        assertFalse(detail.contains("777") || detail.contains("1234") || detail.contains(acct) || detail.contains("Failing row"),
                "no row data or account number may be persisted: " + detail);
        assertTrue(detail.length() <= 500);
        assertEquals(0, balance(acct).compareTo(new BigDecimal("1234.56")), "the injected bad update was rolled back");
    }

    @Test
    void successfulTransferStillWorksWithHooksInstalled() {
        String src = newAccount("1000.00");
        String dst = newAccount("200.00");
        TransactionResult r = processor.process(TransactionCommand.transfer(txnId("OKTR"), src, dst, new BigDecimal("300.00"),
                Channel.INTERNET_BANKING, "corr-test-0010", "tester"));
        assertTrue(r.isSuccess());
        assertEquals(0, balance(src).compareTo(new BigDecimal("700.00")));
        assertEquals(0, balance(dst).compareTo(new BigDecimal("500.00")));
    }
}
