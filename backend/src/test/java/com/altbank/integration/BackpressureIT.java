package com.altbank.integration;

import com.altbank.transaction.BoundedWorkerPool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * HTTP-level behaviour of the bounded worker pool, with a deliberately tiny pool (1 worker, queue of 1) and a short
 * request timeout:
 * (1) when the worker is busy and the queue is full, a further request is refused at once with 503 SERVICE_BUSY and
 *     leaves no transaction behind;
 * (2) when a request outlives the timeout, the client gets 500 PROCESSING_ERROR with a "retry with the same
 *     transactionId" message, the work still completes exactly once, and the retry returns the stored outcome
 *     (Idempotent-Replay) without a second balance change.
 */
@AutoConfigureMockMvc
@Import(ScriptedHooks.Config.class)
@TestPropertySource(properties = {
        "altbank.worker.pool-size=1",
        "altbank.worker.queue-capacity=1",
        "altbank.worker.request-timeout-seconds=2"})
class BackpressureIT extends AbstractPostgresIT {

    static final String PASSWORD = "Str0ngPassw0rd!";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired PasswordEncoder encoder;
    @Autowired ScriptedHooks hooks;
    @Autowired BoundedWorkerPool pool;

    @AfterEach
    void resetHooks() {
        hooks.reset();
    }

    private String staffToken() throws Exception {
        String user = ("staff" + txnId("u")).toLowerCase();
        jdbc.update("INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, 'BANK_EMPLOYEE')", user, encoder.encode(PASSWORD));
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + PASSWORD + "\"}")).andReturn();
        assertEquals(200, r.getResponse().getStatus());
        return mapper.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private MvcResult deposit(String token, String id, String account, String amount) throws Exception {
        return mvc.perform(post("/api/v1/transactions/deposit").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"transactionId\":\"" + id + "\",\"destinationAccount\":\"" + account + "\",\"amount\":" + amount + ",\"channel\":\"BRANCH\"}"))
                .andReturn();
    }

    private static void awaitQuietly(CountDownLatch latch, long seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void fullQueue_isRefusedImmediatelyWith503_andLeavesNoTransactionBehind() throws Exception {
        String token = staffToken();
        String acct = newAccount("100.00");
        String busyId = txnId("BUSY"), queuedId = txnId("QUEUED"), refusedId = txnId("REFUSED");
        CountDownLatch workerParked = new CountDownLatch(1), release = new CountDownLatch(1);
        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(busyId)) {
                workerParked.countDown();
                awaitQuietly(release, 30);
            }
        });
        ExecutorService clients = Executors.newFixedThreadPool(3);
        try {
            Future<MvcResult> busy = clients.submit(() -> deposit(token, busyId, acct, "10"));
            assertTrue(workerParked.await(15, TimeUnit.SECONDS), "the single worker must be occupied");
            Future<MvcResult> queued = clients.submit(() -> deposit(token, queuedId, acct, "20"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (pool.queuedTasks() < 1 && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertEquals(1, pool.queuedTasks(), "the second request must be waiting in the (full) queue");

            MvcResult refused = deposit(token, refusedId, acct, "30");
            assertEquals(503, refused.getResponse().getStatus());
            assertEquals("SERVICE_BUSY", mapper.readTree(refused.getResponse().getContentAsString()).get("code").asText());
            assertEquals(0, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ?", refusedId), "a refused request must not leave a transaction row");

            release.countDown();
            // The two accepted requests complete (their own HTTP calls may have hit the 2 s timeout on a slow machine,
            // but the work is never cancelled), so check the outcome in the database.
            long done = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id IN (?, ?) AND status = 'SUCCESS'", busyId, queuedId) < 2
                    && System.nanoTime() < done) {
                Thread.sleep(50);
            }
            assertEquals(2, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id IN (?, ?) AND status = 'SUCCESS'", busyId, queuedId));
            assertEquals(0, balance(acct).compareTo(new BigDecimal("130.00")), "100 + 10 + 20; the refused 30 never happened");
            assertEquals(0, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ?", refusedId));
        } finally {
            release.countDown();
            clients.shutdownNow();
        }
    }

    @Test
    void requestTimeout_returns500_workCompletesOnce_andRetryReplaysTheStoredOutcome() throws Exception {
        String token = staffToken();
        String acct = newAccount("100.00");
        String id = txnId("SLOW");
        CountDownLatch release = new CountDownLatch(1);
        hooks.onAfterLock(cmd -> {
            if (cmd.transactionId().equals(id)) {
                awaitQuietly(release, 30);
            }
        });

        long start = System.nanoTime();
        MvcResult timedOut = deposit(token, id, acct, "50");        // worker parks past the 2 s request timeout
        long elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
        assertEquals(500, timedOut.getResponse().getStatus());
        JsonNode err = mapper.readTree(timedOut.getResponse().getContentAsString());
        assertEquals("PROCESSING_ERROR", err.get("code").asText());
        assertTrue(err.get("message").asText().contains("same transactionId"), err.toString());
        assertTrue(elapsedSeconds >= 2 && elapsedSeconds < 20, "the caller waited about the timeout, not forever: " + elapsedSeconds);

        release.countDown();                                        // the work was never cancelled; it finishes now
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ? AND status = 'SUCCESS'", id) == 0
                && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = ? AND status = 'SUCCESS'", id));

        MvcResult retry = deposit(token, id, acct, "50");           // same transactionId, same payload
        assertEquals(200, retry.getResponse().getStatus());
        assertEquals("true", retry.getResponse().getHeader("Idempotent-Replay"));
        assertEquals(0, balance(acct).compareTo(new BigDecimal("150.00")), "credited exactly once");
    }
}
