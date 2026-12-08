package com.altbank.integration;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.transaction.ProcessingHooks;
import com.altbank.transaction.TransactionProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/** Proves a failure after the debit but before the credit leaves NO partial transfer behind. */
@Import(RollbackIT.FaultInjection.class)
class RollbackIT extends AbstractPostgresIT {

    @TestConfiguration
    static class FaultInjection {
        @Bean
        @Primary
        ProcessingHooks failingHooks() {
            return cmd -> {
                if (cmd.transactionId().startsWith("BOOM")) {
                    throw new IllegalStateException("simulated crash between debit and credit");
                }
            };
        }
    }

    @Autowired TransactionProcessor processor;

    @Test
    void failureBetweenDebitAndCredit_rollsBackTheDebit_andRecordsFailure() {
        String src = newAccount("1000.00");
        String dst = newAccount("200.00");
        String id = txnId("BOOM");

        TransactionResult r = processor.process(TransactionCommand.transfer(id, src, dst, new BigDecimal("300.00"),
                Channel.INTERNET_BANKING, "corr-test-0005", "tester"));

        assertEquals(TransactionStatus.FAILED, r.status());
        assertEquals("PROCESSING_ERROR", r.errorCode());
        assertEquals(0, balance(src).compareTo(new BigDecimal("1000.00")), "debit must have been rolled back");
        assertEquals(0, balance(dst).compareTo(new BigDecimal("200.00")), "credit never happened");
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ? AND status = 'FAILED'", id));
        assertEquals(1, count("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id = f.transaction_ref WHERE t.transaction_id = ?", id));
        assertTrue(count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ?", id) >= 1);
    }

    @Test
    void successfulTransferStillWorksWithHookInstalled() {
        String src = newAccount("1000.00");
        String dst = newAccount("200.00");
        TransactionResult r = processor.process(TransactionCommand.transfer(txnId("OKTR"), src, dst, new BigDecimal("300.00"),
                Channel.INTERNET_BANKING, "corr-test-0006", "tester"));
        assertTrue(r.isSuccess());
        assertEquals(0, balance(src).compareTo(new BigDecimal("700.00")));
        assertEquals(0, balance(dst).compareTo(new BigDecimal("500.00")));
    }
}
