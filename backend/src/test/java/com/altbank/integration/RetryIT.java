package com.altbank.integration;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.transaction.TransactionProcessor;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The deadlock/lock-conflict retry path of TransactionProcessor (at most 3 attempts). The conflict is injected
 * inside the database transaction with a Spring ConcurrencyFailureException subclass, exactly the kind of exception
 * a deadlock victim produces, so the real rollback, backoff and retry code runs.
 */
@Import(ScriptedHooks.Config.class)
class RetryIT extends AbstractPostgresIT {

    @Autowired TransactionProcessor processor;
    @Autowired ScriptedHooks hooks;
    @Autowired MeterRegistry meterRegistry;

    @AfterEach
    void resetHooks() {
        hooks.reset();
    }

    private double retries() {
        return meterRegistry.counter("transaction.retries").count();
    }

    @Test
    void twoTransientConflicts_thenSuccess_withExactlyOneFinancialEffect() {
        String acct = newAccount("1000.00");
        String id = txnId("RETRY");
        AtomicInteger attempts = new AtomicInteger();
        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(id) && attempts.incrementAndGet() <= 2) {
                throw new CannotAcquireLockException("simulated deadlock victim");
            }
        });
        double before = retries();

        TransactionResult r = processor.process(TransactionCommand.withdrawal(id, acct, new BigDecimal("100.00"),
                Channel.ATM, "corr-test-0011", "tester"));

        assertEquals(TransactionStatus.SUCCESS, r.status());
        assertEquals(3, attempts.get(), "two failed attempts and one successful attempt");
        assertEquals(2.0, retries() - before, 0.0);
        assertEquals(0, balance(acct).compareTo(new BigDecimal("900.00")), "debited exactly once");
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ?", id), "failed attempts left no rows behind");
        assertEquals(2, count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ?", id));
    }

    @Test
    void persistentConflict_isBoundedToThreeAttempts_thenRecordedAsFailed_withNoMoneyMoved() {
        String acct = newAccount("1000.00");
        String id = txnId("RETRYX");
        AtomicInteger attempts = new AtomicInteger();
        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(id)) {
                attempts.incrementAndGet();
                throw new CannotAcquireLockException("always conflicting");
            }
        });
        double before = retries();

        TransactionResult r = processor.process(TransactionCommand.withdrawal(id, acct, new BigDecimal("100.00"),
                Channel.ATM, "corr-test-0012", "tester"));

        assertEquals(TransactionStatus.FAILED, r.status());
        assertEquals("PROCESSING_ERROR", r.errorCode());
        assertEquals(3, attempts.get(), "retries are bounded");
        assertEquals(3.0, retries() - before, 0.0);
        assertEquals(0, balance(acct).compareTo(new BigDecimal("1000.00")));
        assertEquals(1, count("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id = f.transaction_ref WHERE t.transaction_id = ?", id));
    }

    @Test
    void retriedTransfer_afterConflict_conservesMoney() {
        String src = newAccount("1000.00");
        String dst = newAccount("1000.00");
        String id = txnId("RETRYT");
        AtomicInteger attempts = new AtomicInteger();
        hooks.onAfterDebit(cmd -> {
            if (cmd.transactionId().equals(id) && attempts.incrementAndGet() == 1) {
                throw new CannotAcquireLockException("conflict after the debit was applied");
            }
        });

        TransactionResult r = processor.process(TransactionCommand.transfer(id, src, dst, new BigDecimal("250.00"),
                Channel.MOBILE_BANKING, "corr-test-0013", "tester"));

        assertEquals(TransactionStatus.SUCCESS, r.status());
        assertEquals(0, balance(src).compareTo(new BigDecimal("750.00")));
        assertEquals(0, balance(dst).compareTo(new BigDecimal("1250.00")));
    }
}
