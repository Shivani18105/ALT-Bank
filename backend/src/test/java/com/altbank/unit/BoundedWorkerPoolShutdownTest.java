package com.altbank.unit;

import com.altbank.exception.ServiceBusyException;
import com.altbank.transaction.BoundedWorkerPool;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Shutdown behaviour of the bounded pool (the "blocking" policy used by batch/simulator callers). */
class BoundedWorkerPoolShutdownTest {

    /**
     * Producers blocked on a full queue while the pool shuts down must neither hang nor leave a task in a queue that
     * no worker will ever drain: every producer either got a future that completes, or a ServiceBusyException.
     */
    @RepeatedTest(10)
    void shutdownWhileProducersAreBlocked_neverLeavesAHangingFutureOrProducer() throws Exception {
        BoundedWorkerPool pool = new BoundedWorkerPool("shutdown-test", 1, 1, true);
        CountDownLatch release = new CountDownLatch(1);
        pool.submit(() -> {
            await(release);
            return 1;
        });
        pool.submit(() -> 2);                                         // fills the single queue slot

        List<CompletableFuture<Integer>> accepted = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger refused = new AtomicInteger();
        Thread[] producers = new Thread[4];
        for (int i = 0; i < producers.length; i++) {
            producers[i] = new Thread(() -> {
                try {
                    accepted.add(pool.submit(() -> 3));
                } catch (ServiceBusyException e) {
                    refused.incrementAndGet();
                }
            });
            producers[i].start();
        }
        Thread.sleep(150);                                            // producers are now blocked in the rejection handler

        Thread closer = new Thread(pool::close);
        closer.start();
        Thread.sleep(50);
        release.countDown();
        closer.join(15_000);
        assertFalse(closer.isAlive(), "close() must finish");

        for (Thread p : producers) {
            p.join(15_000);
            assertFalse(p.isAlive(), "a producer is stuck after shutdown");
        }
        for (CompletableFuture<Integer> f : accepted) {
            assertEquals(3, f.get(15, TimeUnit.SECONDS), "an accepted task must complete");
        }
        assertEquals(producers.length, accepted.size() + refused.get());
    }

    @Test
    void submitAfterShutdown_isRefused() {
        BoundedWorkerPool pool = new BoundedWorkerPool("closed-test", 1, 1, true);
        pool.close();
        assertThrows(ServiceBusyException.class, () -> pool.submit(() -> 1));
    }

    @Test
    void rejectPolicy_refusesWhenQueueFull_withoutBlocking() {
        BoundedWorkerPool pool = new BoundedWorkerPool("reject-test", 1, 1, false);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.submit(() -> {
                await(release);
                return 1;
            });
            pool.submit(() -> 2);
            assertThrows(ServiceBusyException.class, () -> pool.submit(() -> 3));
        } finally {
            release.countDown();
            pool.close();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
