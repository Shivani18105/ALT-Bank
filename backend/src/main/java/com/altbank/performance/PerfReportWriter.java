package com.altbank.performance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes the measured results as JSON and Markdown (performance/results/perf-*.json|md and latest.md). */
final class PerfReportWriter {

    /** Everything about the run that is not a per-worker-count measurement. */
    record RunInfo(int requests, int accounts, int hotAccounts, long seed, String postgresVersion, int hikariPoolSize,
                   boolean monitorOnSeparateDatabase, List<Integer> workerCounts) {}

    private PerfReportWriter() {
    }

    static Path write(Path dir, List<PerfResult> results, RunInfo info) throws IOException {
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Files.createDirectories(dir);

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("generatedAt", stamp);
        doc.put("java", System.getProperty("java.version"));
        doc.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        doc.put("postgres", info.postgresVersion());
        doc.put("requests", info.requests());
        doc.put("accounts", info.accounts());
        doc.put("hotAccounts", info.hotAccounts());
        doc.put("seed", info.seed());
        doc.put("hikariMaxPoolSize", info.hikariPoolSize());
        doc.put("monitorOnSeparateDatabase", info.monitorOnSeparateDatabase());
        doc.put("scope", "transaction engine invoked directly through the bounded worker pool (no HTTP, JWT, rate limiting)");
        doc.put("latencyDefinition", "end-to-end per transaction, measured after the database commit returned");
        doc.put("results", results);
        Files.writeString(dir.resolve("perf-" + stamp + ".json"),
                new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(doc));

        String md = markdown(stamp, results, info);
        Files.writeString(dir.resolve("perf-" + stamp + ".md"), md);
        Path latest = dir.resolve("latest.md");
        Files.writeString(latest, md);
        return latest;
    }

    static String markdown(String stamp, List<PerfResult> results, RunInfo info) {
        StringBuilder md = new StringBuilder();
        md.append("# ALT Bank performance run ").append(stamp).append("\n\n");
        md.append("Measured on: Java ").append(System.getProperty("java.version")).append(", ")
                .append(Runtime.getRuntime().availableProcessors()).append(" logical CPUs, ")
                .append(info.postgresVersion()).append("\n\n");

        md.append("## Methodology\n\n");
        md.append("- **Scope:** the benchmark calls the transaction engine (`TransactionProcessor`) directly through the ")
                .append("bounded worker pool. It does NOT go through HTTP, JWT authentication, rate limiting or request ")
                .append("logging, so the numbers describe the engine and the database, not the REST API.\n");
        md.append("- **Workload:** ").append(info.requests()).append(" requests, seed ").append(info.seed()).append(", ")
                .append(info.accounts()).append(" accounts (").append(info.hotAccounts())
                .append(" hot accounts receive a disproportionate share), identical for every worker count. ")
                .append("Replays are deliberate duplicate transactionIds (idempotent, no second effect).\n");
        md.append("- **State:** transaction tables are truncated and balances reset before each run.\n");
        md.append("- **Connection pool:** Hikari maximum pool size ").append(info.hikariPoolSize())
                .append(" for every run (constant, at least the largest worker count), so no run is pool-limited by configuration.\n");
        md.append("- **Latency:** end-to-end per transaction, measured after the database commit returned ")
                .append("(includes deadlock retries, excludes time queued before a worker picked the task up). ")
                .append("Replays are excluded from latency statistics.\n");
        md.append("- **TPS:** total requests (including replays) divided by wall-clock time from the first submission ")
                .append("until the last result.\n");
        md.append("- **Monitoring:** wait events and pool usage are sampled every 50 ms on a dedicated connection that is not ")
                .append("taken from the pool; ")
                .append(info.monitorOnSeparateDatabase()
                        ? "it uses the maintenance database, so its queries are not in the benchmark commit counters.\n"
                        : "it had to use the benchmark database, so one commit per sample was subtracted from the commit counters.\n");
        md.append("- **Database counters:** commits / rollbacks / deadlocks / buffer reads are deltas of PostgreSQL's cumulative ")
                .append("statistics (pg_stat_database), read after a settle time because backends publish them lazily. ")
                .append("They are informational: PostgreSQL's commit counter is protocol-level, and with pgjdbc each explicit ")
                .append("transaction is counted about twice (its BEGIN runs as an implicit transaction of its own), so it is not ")
                .append("the number of application transactions; the correctness checks use the invariant queries instead.\n");
        md.append("- **Outcome classes:** SUCCESS; REJECTED = business rule said no (unknown or inactive account, invalid amount, ")
                .append("insufficient balance, currency mismatch); FAILED = technical failure after a rollback.\n\n");

        md.append("## Results\n\n");
        md.append("| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari pool (max / peak in use) | Invariants |\n");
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
            md.append(String.format("- avg process CPU load %.0f%% (Java process only); PostgreSQL xact_commit delta %d, rollbacks %d, deadlocks %d; buffer hits %d / reads %d; threads that waited for a pooled connection (peak) %d%n",
                    Math.max(0, r.avgProcessCpuLoad()) * 100, r.commitsDelta(), r.rollbacksDelta(), r.deadlocksDelta(),
                    r.blocksHitDelta(), r.blocksReadDelta(), r.hikariMaxThreadsAwaitingObserved()));
            md.append("- top wait events (samples of active backends): ").append(r.waitEventSamples().entrySet().stream()
                    .limit(6).map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", "))).append("\n");
            md.append("- outcomes by error code: ").append(r.outcomesByErrorCode()).append("\n");
            md.append("- invariant check: ").append(r.invariantReport()).append("\n\n");
        }
        return md.toString();
    }
}
