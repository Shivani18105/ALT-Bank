package com.altbank.unit;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.Role;
import com.altbank.exception.InvalidTransactionException;
import com.altbank.logging.AccountMasker;
import com.altbank.performance.WorkloadGenerator;
import com.altbank.security.AuthenticatedUser;
import com.altbank.security.FixedWindowRateLimiter;
import com.altbank.security.JwtService;
import com.altbank.service.TransactionService;
import com.altbank.transaction.BoundedWorkerPool;
import com.altbank.exception.ServiceBusyException;
import org.junit.jupiter.api.Test;

// import java.util.HashSet;
// import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SupportClassesTest {

    @Test
    void masksAccountNumbers() {
        assertEquals("ALT******1234", AccountMasker.mask("ALT1000001234"));
        assertNull(AccountMasker.mask(null));
        assertEquals("****", AccountMasker.mask("ALT1"));
    }

    @Test
    void rateLimiterBlocksAfterLimitAndResetsNextWindow() {
        AtomicLong clock = new AtomicLong(0);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(clock::get);
        assertTrue(limiter.tryAcquire("k", 2));
        assertTrue(limiter.tryAcquire("k", 2));
        assertFalse(limiter.tryAcquire("k", 2));
        assertTrue(limiter.tryAcquire("other", 2));
        clock.set(61_000);
        assertTrue(limiter.tryAcquire("k", 2));
    }

    private static JwtService jwt(String secret) {
        return new JwtService(new AltBankProperties(new AltBankProperties.Jwt(secret, "alt-bank", 5), null, null, null, null, null, null));
    }

    @Test
    void jwtRoundTripAndTamperDetection() {
        JwtService svc = jwt("unit-test-secret-unit-test-secret-0123456789");
        String token = svc.issue(new AuthenticatedUser(7, "alice", Role.CUSTOMER, 3L));
        AuthenticatedUser parsed = svc.parse(token).orElseThrow();
        assertEquals("alice", parsed.username());
        assertEquals(Role.CUSTOMER, parsed.role());
        assertEquals(3L, parsed.customerId());
        assertTrue(svc.parse(token + "x").isEmpty());
        assertTrue(svc.parse("garbage").isEmpty());
        assertTrue(jwt("another-secret-another-secret-0123456789ab").parse(token).isEmpty());
    }

    @Test
    void jwtRejectsShortSecret() {
        assertThrows(IllegalStateException.class, () -> jwt("short"));
    }

    @Test
    void idempotencyKeyHeaderAndBodyIdMustAgree() {
        assertEquals("TXN123456", TransactionService.resolveId(null, "TXN123456"));
        assertEquals("TXN123456", TransactionService.resolveId("TXN123456", null));
        assertEquals("TXN123456", TransactionService.resolveId("TXN123456", "TXN123456"));
        assertThrows(InvalidTransactionException.class, () -> TransactionService.resolveId("TXN123456", "TXN999999"));
        assertThrows(InvalidTransactionException.class, () -> TransactionService.resolveId(null, null));
        assertThrows(InvalidTransactionException.class, () -> TransactionService.resolveId("bad id!", null));
    }

    @Test
    void workloadIsDeterministicAndSized() {
        var a = new WorkloadGenerator(1000, 10, 42).generate(5000);
        var b = new WorkloadGenerator(1000, 10, 42).generate(5000);
        assertEquals(5000, a.size());
        assertEquals(a, b);
        long distinct = a.stream().map(c -> c.transactionId()).distinct().count();
        assertTrue(distinct < 5000 && distinct > 4900, "a small share of replays expected, was " + (5000 - distinct));
    }

    @Test
    void workerPoolRejectsWhenQueueFull() throws Exception {
        CountDownLatch block = new CountDownLatch(1);
        try (BoundedWorkerPool pool = new BoundedWorkerPool("t", 1, 1, false)) {
            pool.submit(() -> { await(block); return 1; });      // occupies the single worker
            pool.submit(() -> 2);                                  // fills the queue
            assertThrows(ServiceBusyException.class, () -> pool.submit(() -> 3));
            block.countDown();
        }
    }

    private static void await(CountDownLatch l) {
        try { l.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
