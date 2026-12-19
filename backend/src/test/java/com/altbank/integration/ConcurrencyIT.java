package com.altbank.integration;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.domain.TransactionStatus;
import com.altbank.transaction.TransactionExecutionService;
import com.altbank.transaction.TransactionProcessor;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** Concurrency-focused tests against a real PostgreSQL: they assert actual final balances and row counts. */
class ConcurrencyIT extends AbstractPostgresIT {

    @Autowired TransactionProcessor processor;
    @Autowired TransactionExecutionService executionService;
    @Autowired MeterRegistry meterRegistry;

    private TransactionCommand withdraw(String acct, String amount) {
        return TransactionCommand.withdrawal(txnId("WD"), acct, new BigDecimal(amount), Channel.ATM, "corr-test-0001", "tester");
    }

    private TransactionCommand deposit(String acct, String amount) {
        return TransactionCommand.deposit(txnId("DP"), acct, new BigDecimal(amount), Channel.BRANCH, "corr-test-0001", "tester");
    }

    private TransactionCommand transfer(String from, String to, String amount) {
        return TransactionCommand.transfer(txnId("TR"), from, to, new BigDecimal(amount), Channel.MOBILE_BANKING, "corr-test-0001", "tester");
    }

    private List<Callable<TransactionResult>> asTasks(List<TransactionCommand> cmds) {
        List<Callable<TransactionResult>> tasks = new ArrayList<>();
        cmds.forEach(c -> tasks.add(() -> processor.process(c)));
        return tasks;
    }

    private BigDecimal totalBalance(String... accounts) {
        BigDecimal sum = BigDecimal.ZERO;
        for (String a : accounts) sum = sum.add(balance(a));
        return sum;
    }

    /** pg_stat_database is updated lazily by each backend; wait long enough for the numbers to be complete. */
    private long settledDeadlockCount() throws InterruptedException {
        Thread.sleep(2_500);
        return count("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()");
    }

    /** TEST 1 (mandatory scenario): Rs 10,000 with concurrent withdrawals of 7,000 and 5,000 - repeated 25 times. */
    @RepeatedTest(25)
    void mandatoryScenario_onlyOneOfTwoCompetingWithdrawalsSucceeds() throws Exception {
        String acct = newAccount("10000.00");
        var results = ConcurrencyHarness.runTogether(
                asTasks(List.of(withdraw(acct, "7000.00"), withdraw(acct, "5000.00"))), 2);

        long ok = results.stream().filter(TransactionResult::isSuccess).count();
        assertEquals(1, ok, "exactly one withdrawal must succeed");
        TransactionResult loser = results.stream().filter(r -> !r.isSuccess()).findFirst().orElseThrow();
        assertEquals("INSUFFICIENT_BALANCE", loser.errorCode());
        assertEquals(TransactionStatus.REJECTED, loser.status(), "insufficient balance is a business rejection, not a technical failure");

        BigDecimal finalBalance = balance(acct);
        assertTrue(finalBalance.compareTo(new BigDecimal("3000.00")) == 0 || finalBalance.compareTo(new BigDecimal("5000.00")) == 0,
                "final balance must be 3000 or 5000 but was " + finalBalance);
        assertTrue(finalBalance.signum() >= 0);
    }

    /** Same scenario through the bounded worker pool used by the REST API. */
    @Test
    void mandatoryScenario_viaBoundedWorkerPool() throws Exception {
        String acct = newAccount("10000.00");
        List<Callable<TransactionResult>> tasks = List.of(
                () -> executionService.execute(withdraw(acct, "7000.00")),
                () -> executionService.execute(withdraw(acct, "5000.00")));
        var results = ConcurrencyHarness.runTogether(tasks, 2);
        assertEquals(1, results.stream().filter(TransactionResult::isSuccess).count());
        assertTrue(balance(acct).signum() >= 0);
    }

    /** TEST 2: 200 concurrent withdrawals of 100 against 10,000 => exactly 100 succeed, balance exactly 0. */
    @Test
    void manyConcurrentWithdrawals_neverOverdraw() throws Exception {
        String acct = newAccount("10000.00");
        List<TransactionCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 200; i++) cmds.add(withdraw(acct, "100.00"));
        var results = ConcurrencyHarness.runTogether(asTasks(cmds), 20);
        assertEquals(100, results.stream().filter(TransactionResult::isSuccess).count());
        assertEquals(100, results.stream().filter(r -> "INSUFFICIENT_BALANCE".equals(r.errorCode())).count());
        assertEquals(0, balance(acct).compareTo(BigDecimal.ZERO));
    }

    /** TEST 3: the same transactionId submitted 20x concurrently has financial impact exactly once. */
    @Test
    void duplicateTransactionIds_haveFinancialImpactExactlyOnce() throws Exception {
        String acct = newAccount("1000.00");
        String id = txnId("DUP");
        List<Callable<TransactionResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> processor.process(TransactionCommand.deposit(id, acct, new BigDecimal("250.00"), Channel.ATM, "corr-test-0002", "tester")));
        }
        var results = ConcurrencyHarness.runTogether(tasks, 20);
        assertEquals(1, results.stream().filter(r -> !r.duplicate()).count(), "exactly one request does the work");
        assertEquals(19, results.stream().filter(TransactionResult::duplicate).count());
        assertTrue(results.stream().allMatch(TransactionResult::isSuccess));
        assertEquals(0, balance(acct).compareTo(new BigDecimal("1250.00")));
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ?", id));
        // The original request produced the two lifecycle rows; every one of the 19 replays left its own audit event.
        assertEquals(2, count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ? AND a.event_type = 'STATE_CHANGE'", id));
        assertEquals(19, count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ? AND a.event_type = 'DUPLICATE_REPLAY'", id));
    }

    @Test
    void sequentialDuplicateReturnsStoredOutcome_andRejectsDifferentPayload() {
        String acct = newAccount("500.00");
        String id = txnId("IDEM");
        TransactionCommand first = TransactionCommand.withdrawal(id, acct, new BigDecimal("100.00"), Channel.ATM, "corr-test-0003", "tester");
        assertFalse(processor.process(first).duplicate());
        TransactionResult replay = processor.process(first);
        assertTrue(replay.duplicate());
        assertEquals(TransactionStatus.SUCCESS, replay.status());
        assertEquals(0, balance(acct).compareTo(new BigDecimal("400.00")));

        TransactionCommand different = TransactionCommand.withdrawal(id, acct, new BigDecimal("999.00"), Channel.ATM, "corr-test-0003", "tester");
        assertThrows(com.altbank.exception.DuplicateTransactionException.class, () -> processor.process(different));
        assertEquals(0, balance(acct).compareTo(new BigDecimal("400.00")));
        // Both duplicate attempts are traceable in the audit trail; neither touched the balance or the stored outcome.
        assertEquals(1, count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ? AND a.event_type = 'DUPLICATE_REPLAY'", id));
        assertEquals(1, count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ? AND a.event_type = 'DUPLICATE_CONFLICT'", id));
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ? AND status = 'SUCCESS'", id));
    }

    /** TEST 4: many concurrent transfers out of / into the same account conserve money. */
    @Test
    void concurrentTransfersOnSameAccount_conserveTotal() throws Exception {
        String hub = newAccount("5000.00");
        String a = newAccount("1000.00");
        String b = newAccount("1000.00");
        BigDecimal before = totalBalance(hub, a, b);
        List<TransactionCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            cmds.add(transfer(hub, i % 2 == 0 ? a : b, "100.00"));
            cmds.add(transfer(i % 2 == 0 ? a : b, hub, "50.00"));
        }
        var results = ConcurrencyHarness.runTogether(asTasks(cmds), 20);
        assertTrue(results.stream().allMatch(r -> r.isSuccess() || "INSUFFICIENT_BALANCE".equals(r.errorCode())));
        assertEquals(0, totalBalance(hub, a, b).compareTo(before));
        for (String acct : List.of(hub, a, b)) assertTrue(balance(acct).signum() >= 0);
    }

    /** TEST 5: opposite-direction transfers (classic deadlock setup) must finish with no deadlock victims. */
    @Test
    void oppositeDirectionTransfers_doNotDeadlock() throws Exception {
        String a = newAccount("100000.00");
        String b = newAccount("100000.00");
        long deadlocksBefore = settledDeadlockCount();
        double retriesBefore = meterRegistry.counter("transaction.retries").count();
        List<TransactionCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            cmds.add(transfer(a, b, "10.00"));
            cmds.add(transfer(b, a, "10.00"));
        }
        var results = ConcurrencyHarness.runTogether(asTasks(cmds), 20);
        assertTrue(results.stream().allMatch(TransactionResult::isSuccess), "no transfer may fail with a technical error");
        assertEquals(0, totalBalance(a, b).compareTo(new BigDecimal("200000.00")));
        assertEquals(0, balance(a).compareTo(new BigDecimal("100000.00")), "equal flows in both directions net out");
        // A deadlock victim would have been retried and could still finish as SUCCESS, so "all succeeded" proves nothing
        // about deadlocks. Two independent detectors: the application's retry counter (exact, immediate) ...
        assertEquals(retriesBefore, meterRegistry.counter("transaction.retries").count(), 0.0,
                "no attempt may have been a deadlock victim (retry counter must not move)");
        // ... and PostgreSQL's own counter, read after the statistics have been flushed (they are published lazily).
        assertEquals(deadlocksBefore, settledDeadlockCount(), "PostgreSQL must not have detected any deadlock");
    }

    /** TEST 6: concurrent deposits and withdrawals: final = opening + successful deposits - successful withdrawals. */
    @Test
    void mixedDepositsAndWithdrawals_reconcile() throws Exception {
        String acct = newAccount("2000.00");
        List<TransactionCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            cmds.add(deposit(acct, "30.00"));
            cmds.add(withdraw(acct, "70.00"));
        }
        var results = ConcurrencyHarness.runTogether(asTasks(cmds), 20);
        BigDecimal expected = new BigDecimal("2000.00");
        for (TransactionResult r : results) {
            if (!r.isSuccess()) continue;
            expected = r.type().name().equals("DEPOSIT") ? expected.add(r.amount()) : expected.subtract(r.amount());
        }
        assertEquals(0, balance(acct).compareTo(expected));
        assertTrue(balance(acct).signum() >= 0);
    }

    @Test
    void rejectionsAreRecordedWithReasonAndAudit() {
        String active = newAccount("100.00");
        String inactive = newAccount("100.00", "INACTIVE");
        TransactionResult badAmount = processor.process(deposit(active, "-5.00"));
        TransactionResult unknown = processor.process(deposit("ALT9999999999", "5.00"));
        TransactionResult inact = processor.process(deposit(inactive, "5.00"));
        TransactionResult same = processor.process(TransactionCommand.transfer(txnId("SAME"), active, active, new BigDecimal("1.00"), Channel.ATM, "corr-test-0004", "tester"));

        assertEquals(TransactionStatus.REJECTED, badAmount.status());
        assertEquals("INVALID_TRANSACTION", badAmount.errorCode());
        assertEquals("ACCOUNT_NOT_FOUND", unknown.errorCode());
        assertEquals("ACCOUNT_INACTIVE", inact.errorCode());
        assertEquals(TransactionStatus.REJECTED, same.status());
        for (TransactionResult r : List.of(badAmount, unknown, inact, same)) {
            assertEquals(1, count("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id = f.transaction_ref WHERE t.transaction_id = ? AND t.status = 'REJECTED'", r.transactionId()));
            assertTrue(count("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id = a.transaction_ref WHERE t.transaction_id = ?", r.transactionId()) >= 1);
        }
        assertEquals(0, balance(active).compareTo(new BigDecimal("100.00")));
        assertEquals(0, balance(inactive).compareTo(new BigDecimal("100.00")));
    }

    @Test
    void auditTrailCannotBeModified() {
        String acct = newAccount("10.00");
        processor.process(deposit(acct, "1.00"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("UPDATE transaction_audit SET reason = 'tampered'"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("DELETE FROM transaction_audit"));
    }

    @Test
    void databaseRefusesNegativeBalanceEvenWithBuggyCode() {
        String acct = newAccount("10.00");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE account SET balance = balance - 11 WHERE account_number = ?", acct));
    }
}
