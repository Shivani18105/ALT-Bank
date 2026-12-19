import com.altbank.domain.*;
import com.altbank.exception.*;
import com.altbank.metrics.TransactionMetrics;
import com.altbank.reporting.ReportRepository;
import com.altbank.repository.*;
import com.altbank.transaction.*;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

/** Sandbox harness: the REAL TransactionProcessor/repositories/ReportRepository against REAL PostgreSQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class Sandbox {
    static final AtomicLong SEQ = new AtomicLong(7_000_000_000L);
    HikariDataSource ds; JdbcTemplate jdbc; TransactionProcessor processor; TransactionMetrics metrics;
    final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();
    volatile ProcessingHooks hooks = cmd -> {};
    long customerId;

    @BeforeAll void setup() {
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl("jdbc:postgresql://localhost:5432/altbank_h"); c.setUsername("altbank"); c.setPassword("x"); c.setMaximumPoolSize(40);
        ds = new HikariDataSource(c); jdbc = new JdbcTemplate(ds);
        MeterRegistry reg = new MeterRegistry() { public Counter counter(String n, String... t) {
            AtomicLong a = counters.computeIfAbsent(n, k -> new AtomicLong()); return a::incrementAndGet; } };
        metrics = new TransactionMetrics(reg);
        ProcessingHooks delegating = new ProcessingHooks() {
            public void afterDebit(TransactionCommand c) { hooks.afterDebit(c); }
            public void afterCredit(TransactionCommand c) { hooks.afterCredit(c); }
            public void afterLock(TransactionCommand c) { hooks.afterLock(c); }
        };
        processor = new TransactionProcessor(new DataSourceTransactionManager(ds), new TransactionRepository(jdbc),
                new AccountRepository(jdbc), new TransactionValidator(new BigDecimal("10000000")), delegating, metrics);
    }
    @AfterAll void close() { ds.close(); }
    @BeforeEach void each() {
        hooks = cmd -> {}; counters.clear();
        long n = SEQ.incrementAndGet();
        customerId = jdbc.queryForObject("INSERT INTO customer (customer_number, first_name, last_name, email) VALUES (?, 'T','T',?) RETURNING id", Long.class, "CUST" + n, "t" + n + "@x.test");
    }

    String acct(String bal) { String no = "ALT" + SEQ.incrementAndGet();
        jdbc.update("INSERT INTO account (account_number, customer_id, account_type, balance) VALUES (?, ?, 'SAVINGS', ?)", no, customerId, new BigDecimal(bal)); return no; }
    BigDecimal bal(String a) { return jdbc.queryForObject("SELECT balance FROM account WHERE account_number=?", BigDecimal.class, a); }
    String id(String p) { return p + SEQ.incrementAndGet(); }
    long cnt(String sql, Object... a) { return jdbc.queryForObject(sql, Long.class, a); }
    TransactionResult wd(String id, String acc, String amt) { return processor.process(TransactionCommand.withdrawal(id, acc, new BigDecimal(amt), Channel.ATM, "corr-1", "tester")); }
    TransactionResult dep(String id, String acc, String amt) { return processor.process(TransactionCommand.deposit(id, acc, new BigDecimal(amt), Channel.ATM, "corr-1", "tester")); }
    TransactionResult xfer(String id, String s, String d, String amt) { return processor.process(TransactionCommand.transfer(id, s, d, new BigDecimal(amt), Channel.ATM, "corr-1", "tester")); }
    long counter(String n) { AtomicLong a = counters.get(n); return a == null ? 0 : a.get(); }

    // ---- mandatory scenario, 25 concurrent repetitions
    @RepeatedTest(25) void mandatory_10000_7000_5000_onlyOneSucceeds() throws Exception {
        String a = acct("10000.00");
        ExecutorService ex = Executors.newFixedThreadPool(2); CyclicBarrier b = new CyclicBarrier(2);
        Future<TransactionResult> f7 = ex.submit(() -> { b.await(); return wd(id("M7K"), a, "7000.00"); });
        Future<TransactionResult> f5 = ex.submit(() -> { b.await(); return wd(id("M5K"), a, "5000.00"); });
        TransactionResult r7 = f7.get(30, TimeUnit.SECONDS), r5 = f5.get(30, TimeUnit.SECONDS); ex.shutdown();
        assertEquals(1, Stream2.count(r7.isSuccess(), r5.isSuccess()), "exactly one must succeed");
        TransactionResult loser = r7.isSuccess() ? r5 : r7;
        assertEquals(TransactionStatus.REJECTED, loser.status()); assertEquals("INSUFFICIENT_BALANCE", loser.errorCode());
        BigDecimal expected = r7.isSuccess() ? new BigDecimal("3000.00") : new BigDecimal("5000.00");
        assertEquals(0, bal(a).compareTo(expected));
    }
    static class Stream2 { static long count(boolean... v) { long n = 0; for (boolean x : v) if (x) n++; return n; } }

    // ---- forced ordering: first arrival holds the lock until the second is observed blocked in PostgreSQL
    void forced(String firstAmt, String secondAmt, String expectedBalance) throws Exception {
        String a = acct("10000.00");
        String firstId = id("FIRST"), secondId = id("SECOND");
        CountDownLatch holds = new CountDownLatch(1), blocked = new CountDownLatch(1);
        hooks = new ProcessingHooks() {
            public void afterDebit(TransactionCommand c) {}
            public void afterLock(TransactionCommand c) {
                if (c.transactionId().equals(firstId)) { holds.countDown();
                    try { if (!blocked.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("second never blocked"); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } }
        };
        ExecutorService ex = Executors.newFixedThreadPool(2);
        Future<TransactionResult> first = ex.submit(() -> wd(firstId, a, firstAmt));
        assertTrue(holds.await(15, TimeUnit.SECONDS), "first must hold the row lock");
        Future<TransactionResult> second = ex.submit(() -> wd(secondId, a, secondAmt));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15); boolean sawBlocked = false;
        while (System.nanoTime() < deadline && !sawBlocked) {
            sawBlocked = cnt("SELECT COUNT(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock' AND state = 'active' AND query ILIKE '%FOR UPDATE%'") >= 1;
            if (!sawBlocked) Thread.sleep(20);
        }
        assertTrue(sawBlocked, "second must be blocked on the row lock held by first");
        assertFalse(second.isDone(), "second must not finish while first holds the lock");
        blocked.countDown();
        TransactionResult r1 = first.get(30, TimeUnit.SECONDS), r2 = second.get(30, TimeUnit.SECONDS); ex.shutdown();
        assertTrue(r1.isSuccess()); assertEquals(TransactionStatus.REJECTED, r2.status()); assertEquals("INSUFFICIENT_BALANCE", r2.errorCode());
        assertEquals(0, bal(a).compareTo(new BigDecimal(expectedBalance)));
    }
    @Test void forcedOrdering_7000First() throws Exception { forced("7000.00", "5000.00", "3000.00"); }
    @Test void forcedOrdering_5000First() throws Exception { forced("5000.00", "7000.00", "5000.00"); }

    // ---- idempotency
    @Test void twentyConcurrentDuplicates_oneEffect_nineteenReplaysAudited() throws Exception {
        String a = acct("1000.00"); String id = id("DUP"); int n = 20;
        ExecutorService ex = Executors.newFixedThreadPool(n); CyclicBarrier b = new CyclicBarrier(n); List<Future<TransactionResult>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(ex.submit(() -> { b.await(); return wd(id, a, "100.00"); }));
        long dup = 0, ok = 0; for (var f : fs) { var r = f.get(30, TimeUnit.SECONDS); assertEquals(TransactionStatus.SUCCESS, r.status()); if (r.duplicate()) dup++; else ok++; } ex.shutdown();
        assertEquals(1, ok); assertEquals(19, dup);
        assertEquals(0, bal(a).compareTo(new BigDecimal("900.00")));
        assertEquals(1, cnt("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id=?", id));
        assertEquals(2, cnt("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id=a.transaction_ref WHERE t.transaction_id=? AND a.event_type='STATE_CHANGE'", id));
        assertEquals(19, cnt("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id=a.transaction_ref WHERE t.transaction_id=? AND a.event_type='DUPLICATE_REPLAY'", id));
    }
    @Test void samePayloadReplay_returnsStoredResult_differentPayload_conflict_audited() {
        String a = acct("1000.00"); String id = id("DUPC");
        TransactionResult first = wd(id, a, "100.00"); TransactionResult again = wd(id, a, "100.00");
        assertTrue(again.duplicate()); assertEquals(first.status(), again.status()); assertEquals(first.amount(), again.amount());
        assertThrows(DuplicateTransactionException.class, () -> wd(id, a, "999.00"));
        assertEquals(0, bal(a).compareTo(new BigDecimal("900.00")));
        assertEquals(1, cnt("SELECT COUNT(*) FROM transaction_audit a JOIN bank_transaction t ON t.id=a.transaction_ref WHERE t.transaction_id=? AND a.event_type='DUPLICATE_CONFLICT'", id));
        assertEquals(1, cnt("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id=?", id));
    }

    // ---- retry path
    @Test void retry_twoTransientConflicts_thenSuccess_singleEffect() {
        String a = acct("1000.00"); String id = id("RETRY"); AtomicInteger calls = new AtomicInteger();
        hooks = new ProcessingHooks() { public void afterDebit(TransactionCommand c) {}
            public void afterLock(TransactionCommand c) { if (c.transactionId().equals(id) && calls.incrementAndGet() <= 2) throw new CannotAcquireLockException("simulated deadlock victim"); } };
        TransactionResult r = wd(id, a, "100.00");
        assertEquals(TransactionStatus.SUCCESS, r.status()); assertEquals(3, calls.get());
        assertEquals(2, counter("transaction.retries"));
        assertEquals(0, bal(a).compareTo(new BigDecimal("900.00"))); assertEquals(1, cnt("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id=?", id));
    }
    @Test void retry_exhausted_isRecordedAsFailed_noMoneyMoved() {
        String a = acct("1000.00"); String id = id("RETRYX"); AtomicInteger calls = new AtomicInteger();
        hooks = new ProcessingHooks() { public void afterDebit(TransactionCommand c) {}
            public void afterLock(TransactionCommand c) { if (c.transactionId().equals(id)) { calls.incrementAndGet(); throw new CannotAcquireLockException("always"); } } };
        TransactionResult r = wd(id, a, "100.00");
        assertEquals(TransactionStatus.FAILED, r.status()); assertEquals("PROCESSING_ERROR", r.errorCode()); assertEquals(3, calls.get()); assertEquals(3, counter("transaction.retries"));
        assertEquals(0, bal(a).compareTo(new BigDecimal("1000.00")));
        assertEquals(1, cnt("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id=f.transaction_ref WHERE t.transaction_id=?", id));
    }

    // ---- rollback in all three operations
    @Test void rollback_transfer_withdrawal_deposit() {
        String s = acct("1000.00"), d = acct("200.00");
        hooks = new ProcessingHooks() { public void afterDebit(TransactionCommand c) { if (c.transactionId().startsWith("BOOMD")) throw new IllegalStateException("boom"); }
            public void afterCredit(TransactionCommand c) { if (c.transactionId().startsWith("BOOMC")) throw new IllegalStateException("boom"); } };
        assertEquals(TransactionStatus.FAILED, xfer(id("BOOMD"), s, d, "300.00").status());
        assertEquals(TransactionStatus.FAILED, wd(id("BOOMD"), s, "300.00").status());
        assertEquals(TransactionStatus.FAILED, dep(id("BOOMC"), d, "300.00").status());
        assertEquals(TransactionStatus.FAILED, xfer(id("BOOMC"), s, d, "300.00").status());
        assertEquals(0, bal(s).compareTo(new BigDecimal("1000.00"))); assertEquals(0, bal(d).compareTo(new BigDecimal("200.00")));
        assertEquals(TransactionStatus.SUCCESS, xfer(id("OKX"), s, d, "300.00").status()); assertEquals(0, bal(d).compareTo(new BigDecimal("500.00")));
    }

    // ---- sanitised technical detail: a REAL PostgreSQL check violation whose message contains row data
    @Test void technicalDetail_neverContainsRowData() {
        String a = acct("1234.56"); String id = id("SANI");
        hooks = new ProcessingHooks() { public void afterDebit(TransactionCommand c) {}
            public void afterLock(TransactionCommand c) { if (c.transactionId().equals(id)) jdbc.update("UPDATE account SET balance = -777.77 WHERE account_number = ?", a); } };
        TransactionResult r = wd(id, a, "100.00");
        assertEquals(TransactionStatus.FAILED, r.status());
        String detail = jdbc.queryForObject("SELECT f.technical_detail FROM failed_transaction f JOIN bank_transaction t ON t.id=f.transaction_ref WHERE t.transaction_id=?", String.class, id);
        System.out.println("technical_detail = " + detail);
        assertTrue(detail.contains("sqlState=23514"), detail);
        assertFalse(detail.contains("777") || detail.contains("1234") || detail.contains(a) || detail.contains("Failing row"), detail);
        assertTrue(detail.length() <= 500);
    }

    // ---- results: insufficient balance is REJECTED and end-to-end duration includes commit
    @Test void insufficientBalanceIsRejected_andDurationIsEndToEnd() {
        String a = acct("50.00"); String id = id("REJ");
        TransactionResult r = wd(id, a, "100.00");
        assertEquals(TransactionStatus.REJECTED, r.status()); assertEquals("INSUFFICIENT_BALANCE", r.errorCode());
        assertEquals(1, cnt("SELECT COUNT(*) FROM failed_transaction f JOIN bank_transaction t ON t.id=f.transaction_ref WHERE t.transaction_id=? AND t.status='REJECTED'", id));
        long stored = jdbc.queryForObject("SELECT duration_ms FROM bank_transaction WHERE transaction_id=?", Long.class, id);
        assertTrue(r.durationMs() >= stored, "end-to-end " + r.durationMs() + " >= in-transaction " + stored);
    }

    // ---- opposite-direction transfers: no deadlock, no retries, no PostgreSQL deadlock counter movement
    @Test void oppositeDirectionTransfers_noDeadlock_noRetries() throws Exception {
        String a = acct("100000.00"), b = acct("100000.00");
        long dl0 = cnt("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()");
        int per = 150; ExecutorService ex = Executors.newFixedThreadPool(16); List<Future<TransactionResult>> fs = new ArrayList<>(); CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < per; i++) {
            final int k = i;
            fs.add(ex.submit(() -> { go.await(); return xfer(id("OPA" + k + "_"), a, b, "10.00"); }));
            fs.add(ex.submit(() -> { go.await(); return xfer(id("OPB" + k + "_"), b, a, "10.00"); }));
        }
        go.countDown(); for (var f : fs) assertEquals(TransactionStatus.SUCCESS, f.get(60, TimeUnit.SECONDS).status()); ex.shutdown();
        assertEquals(0, counter("transaction.retries"), "no attempt was a deadlock victim");
        assertEquals(0, bal(a).add(bal(b)).compareTo(new BigDecimal("200000.00")));
        long dl1 = dl0; for (int i = 0; i < 40; i++) { Thread.sleep(100); dl1 = cnt("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()"); }
        assertEquals(dl0, dl1, "PostgreSQL reported no deadlock (stats polled for 4 s)");
    }

    // ---- the five reports through the shipped ReportRepository / SQL files
    @Test void fiveReports_knownData() throws Exception {
        for (String stmt : splitSql(new String(Sandbox.class.getResourceAsStream("/reports-fixture.sql").readAllBytes()))) jdbc.execute(stmt);
        ReportRepository rr = new ReportRepository(jdbc);
        var r1 = rr.topAccounts();
        assertEquals(3, r1.size()); assertEquals("ALTRPT0001", r1.get(0).get("account_number")); assertEquals(5L, r1.get(0).get("transaction_count")); assertEquals(0, new BigDecimal("1530").compareTo((BigDecimal) r1.get(0).get("total_amount")));
        assertEquals("ALTRPT0003", r1.get(1).get("account_number")); assertEquals("ALTRPT0002", r1.get(2).get("account_number"));
        var r2 = rr.failedByReason(Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-04-01T00:00:00Z"));
        assertEquals(3, r2.size()); assertEquals("INSUFFICIENT_BALANCE", r2.get(0).get("error_category")); assertEquals(2L, r2.get(0).get("occurrences"));
        assertEquals(1, rr.failedByReason(Instant.parse("2026-03-03T00:00:00Z"), Instant.parse("2026-04-01T00:00:00Z")).size());
        assertEquals(7, rr.dailyAmountByType(Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-05T00:00:00Z")).size());
        assertEquals(6, rr.dailyAmountByType(Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-04T00:00:00Z")).size());
        assertEquals(3, rr.accountsOver(3).size()); assertEquals(2, rr.accountsOver(4).size()); assertEquals(1, rr.accountsOver(5).size()); assertEquals(0, rr.accountsOver(6).size());
        var h = rr.customerHistory("CUSTRPT01", 100, 0);
        assertEquals(9, h.size()); assertEquals("RPT-T12", h.get(0).get("transaction_id")); assertEquals(1, h.stream().filter(m -> m.get("transaction_id").equals("RPT-T13")).count());
        assertEquals(List.of("RPT-T08", "RPT-T06", "RPT-T05"), rr.customerHistory("CUSTRPT01", 3, 3).stream().map(m -> (String) m.get("transaction_id")).toList());
        assertEquals(5, rr.customerHistory("CUSTRPT02", 100, 0).size()); assertEquals(0, rr.customerHistory("CUSTRPT03", 100, 0).size());
    }
    static List<String> splitSql(String script) { List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder();
        for (String line : script.split("\n")) { String t = line.strip(); if (t.startsWith("--") && cur.length() == 0) continue; cur.append(line).append('\n'); if (t.endsWith(";")) { out.add(cur.toString()); cur.setLength(0);} }
        return out; }

    // ---- worker pool shutdown race (real threads)
    @Test void pool_shutdownWhileProducersBlocked_noFutureLeftHanging() throws Exception {
        for (int round = 0; round < 20; round++) {
            BoundedWorkerPool pool = new BoundedWorkerPool("t", 1, 1, true);
            CountDownLatch release = new CountDownLatch(1);
            pool.submit(() -> { try { release.await(); } catch (InterruptedException e) {} return 1; });
            pool.submit(() -> 2);                                    // fills the queue
            List<CompletableFuture<Integer>> got = Collections.synchronizedList(new ArrayList<>()); AtomicInteger busy = new AtomicInteger();
            Thread[] producers = new Thread[4];
            for (int i = 0; i < producers.length; i++) { producers[i] = new Thread(() -> { try { got.add(pool.submit(() -> 3)); } catch (ServiceBusyException e) { busy.incrementAndGet(); } }); producers[i].start(); }
            Thread.sleep(150);                                       // producers are blocked in the handler now
            Thread closer = new Thread(pool::close); closer.start(); Thread.sleep(50); release.countDown(); closer.join(10_000);
            for (Thread p : producers) { p.join(10_000); assertFalse(p.isAlive(), "producer stuck after shutdown"); }
            for (var f : got) { f.get(10, TimeUnit.SECONDS); }       // any accepted task must complete
            assertEquals(producers.length, got.size() + busy.get());
            assertThrows(ServiceBusyException.class, () -> pool.submit(() -> 9));
        }
    }
}
