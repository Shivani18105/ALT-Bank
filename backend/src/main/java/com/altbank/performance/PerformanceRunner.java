package com.altbank.performance;

import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.transaction.BoundedWorkerPool;
import com.altbank.transaction.TransactionProcessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Runs the same deterministic workload with 1/5/10/20 (configurable) worker threads and writes measured results.
 * DESTRUCTIVE: truncates transaction tables and resets perf account balances - use a dedicated database and
 * set perf.confirm-reset=true (env PERF_CONFIRM_RESET=true).
 */
@Component
@ConditionalOnProperty(name = "perf.enabled", havingValue = "true")
public class PerformanceRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PerformanceRunner.class);
    private static final String WAIT_SQL = """
            SELECT COALESCE(wait_event_type, 'None') || ':' || COALESCE(wait_event, 'running') AS wait, COUNT(*) AS n
            FROM pg_stat_activity
            WHERE datname = current_database() AND state = 'active' AND backend_type = 'client backend'
              AND pid <> pg_backend_pid()
            GROUP BY 1""";

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final TransactionProcessor processor;
    private final ConfigurableApplicationContext context;

    @Value("${perf.workers:1,5,10,20}") private List<Integer> workerCounts;
    @Value("${perf.transactions:50000}") private int transactions;
    @Value("${perf.accounts:1000}") private int accountCount;
    @Value("${perf.hot-accounts:10}") private int hotAccounts;
    @Value("${perf.seed:42}") private long seed;
    @Value("${perf.initial-balance:20000.00}") private BigDecimal initialBalance;
    @Value("${perf.output-dir:performance/results}") private String outputDir;
    @Value("${perf.confirm-reset:false}") private boolean confirmReset;

    public PerformanceRunner(JdbcTemplate jdbc, DataSource dataSource, TransactionProcessor processor,
                             ConfigurableApplicationContext context) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.processor = processor;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!confirmReset) {
            log.error("Refusing to run: the performance test TRUNCATES transaction tables. Use a dedicated database and set PERF_CONFIRM_RESET=true.");
            System.exit(SpringApplication.exit(context, () -> 2));
        }
        int exit = 1;
        try {
            ensureDataset();
            List<TransactionCommand> workload = new WorkloadGenerator(accountCount, hotAccounts, seed).generate(transactions);
            log.info("workload generated: {} requests, seed={}, accounts={}", workload.size(), seed, accountCount);
            List<PerfResult> results = new ArrayList<>();
            for (int workers : workerCounts) {
                log.info("=== run with {} worker thread(s) ===", workers);
                results.add(runOnce(workers, workload));
            }
            writeReports(results, workload.size());
            exit = results.stream().allMatch(PerfResult::invariantsOk) ? 0 : 3;
        } catch (Exception e) {
            log.error("performance run failed", e);
        }
        final int code = exit;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    // ------------------------------------------------------------------ dataset

    private void ensureDataset() {
        jdbc.update("""
                INSERT INTO customer (customer_number, first_name, last_name, email, status)
                VALUES ('CUSTPERF01', 'Perf', 'Load', 'perf.load@example.test', 'ACTIVE')
                ON CONFLICT (customer_number) DO NOTHING""");
        jdbc.update("""
                INSERT INTO account (account_number, customer_id, account_type, balance, currency, status)
                SELECT 'ALTP' || lpad(g::text, 8, '0'), (SELECT id FROM customer WHERE customer_number = 'CUSTPERF01'),
                       'CURRENT', ?, 'INR', CASE WHEN g % 100 = 0 THEN 'INACTIVE' ELSE 'ACTIVE' END
                FROM generate_series(1, ?) AS g
                ON CONFLICT (account_number) DO NOTHING""", initialBalance, accountCount);
    }

    private void resetState() {
        jdbc.execute("TRUNCATE transaction_audit, failed_transaction, bank_transaction RESTART IDENTITY");
        jdbc.update("UPDATE account SET balance = ?, version = 0 WHERE account_number LIKE 'ALTP%'", initialBalance);
        jdbc.execute("ANALYZE bank_transaction");
    }

    // ------------------------------------------------------------------ one run

    private PerfResult runOnce(int workers, List<TransactionCommand> workload) throws Exception {
        resetState();
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        Map<String, Long> dbBefore = dbStats();
        Sampler sampler = new Sampler(hikari);
        Thread samplerThread = new Thread(sampler, "perf-sampler");
        samplerThread.setDaemon(true);
        samplerThread.start();

        List<CompletableFuture<TransactionResult>> futures = new ArrayList<>(workload.size());
        long elapsedNanos;
        try (BoundedWorkerPool pool = new BoundedWorkerPool("perf-worker", workers, 1000, true)) {
            long start = System.nanoTime();
            for (TransactionCommand cmd : workload) {
                futures.add(pool.submit(() -> processor.process(cmd)));
            }
            for (CompletableFuture<TransactionResult> f : futures) {
                try {
                    f.join();
                } catch (CompletionException ignored) {
                    // counted below
                }
            }
            elapsedNanos = System.nanoTime() - start;
        }
        sampler.stop();
        samplerThread.join(2_000);
        Thread.sleep(1_500);                         // let pg_stat_database flush before the "after" snapshot
        Map<String, Long> dbAfter = dbStats();

        long success = 0, rejected = 0, failed = 0, duplicates = 0, unexpected = 0;
        Map<String, Long> byCode = new TreeMap<>();
        List<Long> latencies = new ArrayList<>(workload.size());
        for (CompletableFuture<TransactionResult> f : futures) {
            TransactionResult r;
            try {
                r = f.join();
            } catch (CompletionException e) {
                unexpected++;
                continue;
            }
            if (r.duplicate()) {
                duplicates++;
                continue;
            }
            switch (r.status()) {
                case SUCCESS -> success++;
                case REJECTED -> rejected++;
                default -> failed++;
            }
            if (r.errorCode() != null) {
                byCode.merge(r.errorCode(), 1L, Long::sum);
            }
            if (r.durationMs() != null) {
                latencies.add(r.durationMs());
            }
        }
        long[] lat = latencies.stream().mapToLong(Long::longValue).sorted().toArray();
        long avg = lat.length == 0 ? 0 : Math.round(Arrays.stream(lat).average().orElse(0));
        long p95 = lat.length == 0 ? 0 : lat[Math.max(0, (int) Math.ceil(0.95 * lat.length) - 1)];
        long max = lat.length == 0 ? 0 : lat[lat.length - 1];
        double elapsedSeconds = elapsedNanos / 1_000_000_000.0;
        double tps = workload.size() / elapsedSeconds;

        String[] invariants = checkInvariants(workload);
        boolean ok = invariants[0].equals("OK") && unexpected == 0;
        Map<String, Long> waits = sampler.waitSamples.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, java.util.LinkedHashMap::new));

        PerfResult result = new PerfResult(workers, workload.size(), Math.round(elapsedSeconds * 1000), tps, success, rejected,
                failed, duplicates, unexpected, byCode, avg, p95, max, sampler.avgCpu(), hikari.getMaximumPoolSize(),
                Math.max(0, sampler.maxActive.get() - 1), sampler.maxAwaiting.get(), waits, sampler.samples.get(),
                delta(dbAfter, dbBefore, "deadlocks"), delta(dbAfter, dbBefore, "xact_commit"),
                delta(dbAfter, dbBefore, "xact_rollback"), delta(dbAfter, dbBefore, "blks_read"),
                delta(dbAfter, dbBefore, "blks_hit"), ok, invariants[1], "");
        result = withBottleneck(result);
        log.info("workers={} time={}s tps={} success={} rejected={} failed={} replays={} invariants={}", workers,
                String.format("%.2f", elapsedSeconds), String.format("%.0f", tps), success, rejected, failed, duplicates,
                ok ? "OK" : "VIOLATED");
        return result;
    }

    private String[] checkInvariants(List<TransactionCommand> workload) {
        List<String> problems = new ArrayList<>();
        long negatives = jdbc.queryForObject("SELECT COUNT(*) FROM account WHERE balance < 0", Long.class);
        if (negatives != 0) {
            problems.add(negatives + " account(s) with negative balance");
        }
        BigDecimal total = jdbc.queryForObject("SELECT COALESCE(SUM(balance), 0) FROM account WHERE account_number LIKE 'ALTP%'", BigDecimal.class);
        BigDecimal net = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE type WHEN 'DEPOSIT' THEN amount WHEN 'WITHDRAWAL' THEN -amount ELSE 0 END), 0)
                FROM bank_transaction WHERE status = 'SUCCESS'""", BigDecimal.class);
        BigDecimal expected = initialBalance.multiply(BigDecimal.valueOf(accountCount)).add(net);
        if (total.compareTo(expected) != 0) {
            problems.add("balance conservation broken: actual " + total + " expected " + expected);
        }
        long rows = jdbc.queryForObject("SELECT COUNT(*) FROM bank_transaction", Long.class);
        long distinct = workload.stream().map(TransactionCommand::transactionId).distinct().count();
        if (rows != distinct) {
            problems.add("transaction rows " + rows + " != distinct ids " + distinct + " (duplicate impact?)");
        }
        long nonTerminal = jdbc.queryForObject("SELECT COUNT(*) FROM bank_transaction WHERE status IN ('RECEIVED','PROCESSING')", Long.class);
        if (nonTerminal != 0) {
            problems.add(nonTerminal + " transaction(s) not in a terminal state");
        }
        long unaudited = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_transaction t
                WHERE NOT EXISTS (SELECT 1 FROM transaction_audit a WHERE a.transaction_ref = t.id)""", Long.class);
        if (unaudited != 0) {
            problems.add(unaudited + " transaction(s) without audit rows");
        }
        long unexplained = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_transaction t
                WHERE t.status IN ('FAILED','REJECTED')
                  AND NOT EXISTS (SELECT 1 FROM failed_transaction f WHERE f.transaction_ref = t.id)""", Long.class);
        if (unexplained != 0) {
            problems.add(unexplained + " failed/rejected transaction(s) without failure record");
        }
        String report = problems.isEmpty()
                ? "no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained"
                : String.join("; ", problems);
        return new String[]{problems.isEmpty() ? "OK" : "VIOLATED", report};
    }

    private Map<String, Long> dbStats() {
        return jdbc.queryForObject("""
                SELECT deadlocks, xact_commit, xact_rollback, blks_read, blks_hit
                FROM pg_stat_database WHERE datname = current_database()""", (rs, i) -> {
            Map<String, Long> m = new ConcurrentHashMap<>();
            for (String c : List.of("deadlocks", "xact_commit", "xact_rollback", "blks_read", "blks_hit")) {
                m.put(c, rs.getLong(c));
            }
            return m;
        });
    }

    private static long delta(Map<String, Long> after, Map<String, Long> before, String key) {
        return after.get(key) - before.get(key);
    }

    /** Rule-based summary of the measured signals; the written analysis in docs/performance builds on it. */
    private PerfResult withBottleneck(PerfResult r) {
        long total = Math.max(1, r.waitEventSamples().values().stream().mapToLong(Long::longValue).sum());
        long lock = share(r, "Lock:");
        long io = share(r, "IO:");
        long lwlock = share(r, "LWLock:");
        long client = share(r, "Client:");
        long running = share(r, "None:");
        List<String> parts = new ArrayList<>();
        parts.add(String.format("active-backend samples: CPU/running %.0f%%, row/tuple locks %.0f%%, I/O (incl. WAL) %.0f%%, LWLock %.0f%%, waiting on client %.0f%%",
                pct(running, total), pct(lock, total), pct(io, total), pct(lwlock, total), pct(client, total)));
        if (r.hikariMaxThreadsAwaitingObserved() > 0) {
            parts.add("connection pool saturated (" + r.hikariMaxThreadsAwaitingObserved() + " threads waited for a connection)");
        }
        if (r.deadlocksDelta() > 0) {
            parts.add(r.deadlocksDelta() + " deadlock(s) detected by PostgreSQL");
        }
        return new PerfResult(r.workers(), r.totalRequests(), r.elapsedMillis(), r.transactionsPerSecond(), r.success(),
                r.rejected(), r.failed(), r.duplicatesReplayed(), r.unexpectedErrors(), r.outcomesByErrorCode(),
                r.latencyAvgMs(), r.latencyP95Ms(), r.latencyMaxMs(), r.avgProcessCpuLoad(), r.hikariMaxPoolSize(),
                r.hikariMaxActiveObserved(), r.hikariMaxThreadsAwaitingObserved(), r.waitEventSamples(), r.samplesTaken(),
                r.deadlocksDelta(), r.commitsDelta(), r.rollbacksDelta(), r.blocksReadDelta(), r.blocksHitDelta(),
                r.invariantsOk(), r.invariantReport(), String.join("; ", parts));
    }

    private static long share(PerfResult r, String prefix) {
        return r.waitEventSamples().entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                .mapToLong(Map.Entry::getValue).sum();
    }

    private static double pct(long part, long total) {
        return 100.0 * part / total;
    }

    // ------------------------------------------------------------------ sampling

    /** Polls PostgreSQL wait events, the Hikari pool and process CPU while a run is in progress. */
    private final class Sampler implements Runnable {
        final Map<String, Long> waitSamples = new ConcurrentHashMap<>();
        final AtomicInteger maxActive = new AtomicInteger();
        final AtomicInteger maxAwaiting = new AtomicInteger();
        final AtomicLong samples = new AtomicLong();
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final HikariDataSource hikari;
        private double cpuSum;
        private long cpuCount;

        Sampler(HikariDataSource hikari) {
            this.hikari = hikari;
        }

        void stop() {
            running.set(false);
        }

        double avgCpu() {
            return cpuCount == 0 ? -1 : cpuSum / cpuCount;
        }

        @Override
        public void run() {
            var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(WAIT_SQL)) {
                while (running.get()) {
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            waitSamples.merge(rs.getString("wait"), rs.getLong("n"), Long::sum);
                        }
                    }
                    samples.incrementAndGet();
                    var pool = hikari.getHikariPoolMXBean();
                    if (pool != null) {
                        maxActive.accumulateAndGet(pool.getActiveConnections(), Math::max);
                        maxAwaiting.accumulateAndGet(pool.getThreadsAwaitingConnection(), Math::max);
                    }
                    double cpu = os.getProcessCpuLoad();
                    if (cpu >= 0) {
                        cpuSum += cpu;
                        cpuCount++;
                    }
                    Thread.sleep(50);
                }
            } catch (Exception e) {
                if (running.get()) {
                    log.warn("sampler stopped: {}", e.toString());
                }
            }
        }
    }

    // ------------------------------------------------------------------ reporting

    private void writeReports(List<PerfResult> results, int total) throws Exception {
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = Path.of(outputDir);
        Files.createDirectories(dir);
        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        String pgVersion = jdbc.queryForObject("SELECT version()", String.class);
        Map<String, Object> doc = new java.util.LinkedHashMap<>();
        doc.put("generatedAt", stamp);
        doc.put("java", System.getProperty("java.version"));
        doc.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        doc.put("postgres", pgVersion);
        doc.put("requests", total);
        doc.put("accounts", accountCount);
        doc.put("seed", seed);
        doc.put("results", results);
        Files.writeString(dir.resolve("perf-" + stamp + ".json"), mapper.writeValueAsString(doc));

        StringBuilder md = new StringBuilder();
        md.append("# ALT Bank performance run ").append(stamp).append("\n\n");
        md.append("Measured on: Java ").append(System.getProperty("java.version")).append(", ")
                .append(Runtime.getRuntime().availableProcessors()).append(" logical CPUs, ").append(pgVersion).append("\n\n");
        md.append("Workload: ").append(total).append(" requests (seed ").append(seed).append(", ").append(accountCount)
                .append(" accounts), identical for every run. Replays = deliberate duplicate transactionIds (idempotent, no second effect).\n\n");
        md.append("| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari pool (max / peak active) | Invariants |\n");
        md.append("|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|\n");
        double baseTps = results.get(0).transactionsPerSecond();
        for (PerfResult r : results) {
            md.append(String.format("| %d | %d | %.2f | %d | %d | %d | %d | %.0f | %.2fx | %d / %d | %d / %d | %s |%n",
                    r.workers(), r.totalRequests(), r.elapsedMillis() / 1000.0, r.success(), r.rejected(), r.failed(),
                    r.duplicatesReplayed(), r.transactionsPerSecond(), r.transactionsPerSecond() / baseTps,
                    r.latencyAvgMs(), r.latencyP95Ms(), r.hikariMaxPoolSize(), r.hikariMaxActiveObserved(),
                    r.invariantsOk() ? "OK" : "VIOLATED"));
        }
        md.append("\n## Database bottleneck signals (measured)\n\n");
        for (PerfResult r : results) {
            md.append("### ").append(r.workers()).append(" worker(s)\n\n");
            md.append("- ").append(r.observedBottleneck()).append("\n");
            md.append(String.format("- avg process CPU load %.0f%%; commits %d, rollbacks %d, deadlocks %d; buffer hits %d / reads %d%n",
                    Math.max(0, r.avgProcessCpuLoad()) * 100, r.commitsDelta(), r.rollbacksDelta(), r.deadlocksDelta(),
                    r.blocksHitDelta(), r.blocksReadDelta()));
            md.append("- top wait events (samples of active backends): ").append(r.waitEventSamples().entrySet().stream()
                    .limit(6).map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", "))).append("\n");
            md.append("- outcomes by error code: ").append(r.outcomesByErrorCode()).append("\n");
            md.append("- invariant check: ").append(r.invariantReport()).append("\n\n");
        }
        Files.writeString(dir.resolve("perf-" + stamp + ".md"), md.toString());
        Files.writeString(dir.resolve("latest.md"), md.toString());
        System.out.println(md);
        log.info("results written to {}", dir.toAbsolutePath());
    }
}
