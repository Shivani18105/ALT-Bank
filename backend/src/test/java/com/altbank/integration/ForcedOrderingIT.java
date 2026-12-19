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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The mandatory scenario (Rs 10,000; withdrawals of 7,000 and 5,000) with a FORCED interleaving instead of hoping the
 * scheduler produces both orders. The first request parks inside its transaction while it holds the row lock; the
 * test waits until PostgreSQL itself reports the second request blocked on that lock; only then is the first
 * released. This proves (a) the second request really waits (mutual exclusion), (b) it re-reads the committed
 * balance after the wait, and (c) both possible orders end with exactly one success and a balance >= 0.
 */
@Import(ScriptedHooks.Config.class)
class ForcedOrderingIT extends AbstractPostgresIT {

    @Autowired TransactionProcessor processor;
    @Autowired ScriptedHooks hooks;

    @AfterEach
    void resetHooks() {
        hooks.reset();
    }

    @Test
    void sevenThousandArrivesFirst_fiveThousandMustWaitAndThenBeRejected() throws Exception {
        runForcedOrder("7000.00", "5000.00", "3000.00");
    }

    @Test
    void fiveThousandArrivesFirst_sevenThousandMustWaitAndThenBeRejected() throws Exception {
        runForcedOrder("5000.00", "7000.00", "5000.00");
    }

    private void runForcedOrder(String firstAmount, String secondAmount, String expectedFinalBalance) throws Exception {
        String acct = newAccount("10000.00");
        String firstId = txnId("FIRST");
        String secondId = txnId("SECOND");
        CountDownLatch firstHoldsLock = new CountDownLatch(1);
        CountDownLatch secondIsBlocked = new CountDownLatch(1);

        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(firstId)) {
                firstHoldsLock.countDown();
                try {
                    if (!secondIsBlocked.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the second request never blocked on the row lock");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<TransactionResult> first = pool.submit(() -> processor.process(TransactionCommand.withdrawal(
                    firstId, acct, new BigDecimal(firstAmount), Channel.ATM, "corr-order-1", "tester")));
            assertTrue(firstHoldsLock.await(15, TimeUnit.SECONDS), "first request must be holding the row lock");

            Future<TransactionResult> second = pool.submit(() -> processor.process(TransactionCommand.withdrawal(
                    secondId, acct, new BigDecimal(secondAmount), Channel.ATM, "corr-order-2", "tester")));

            boolean sawBlocked = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!sawBlocked && System.nanoTime() < deadline) {
                sawBlocked = count("""
                        SELECT COUNT(*) FROM pg_stat_activity
                        WHERE datname = current_database() AND state = 'active'
                          AND wait_event_type = 'Lock' AND query ILIKE '%FOR UPDATE%'""") >= 1;
                if (!sawBlocked) {
                    Thread.sleep(20);
                }
            }
            assertTrue(sawBlocked, "PostgreSQL must show the second request waiting for the row lock");
            assertFalse(second.isDone(), "the second request may not finish while the first holds the lock");

            secondIsBlocked.countDown();
            TransactionResult r1 = first.get(30, TimeUnit.SECONDS);
            TransactionResult r2 = second.get(30, TimeUnit.SECONDS);

            assertEquals(TransactionStatus.SUCCESS, r1.status(), "the request that locked first wins");
            assertEquals(TransactionStatus.REJECTED, r2.status());
            assertEquals("INSUFFICIENT_BALANCE", r2.errorCode());
            assertEquals(0, balance(acct).compareTo(new BigDecimal(expectedFinalBalance)));
        } finally {
            secondIsBlocked.countDown();
            pool.shutdownNow();
        }
    }
}
