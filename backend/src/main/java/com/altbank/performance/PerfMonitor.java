package com.altbank.performance;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;

/**
 * Observes one benchmark run without disturbing it: PostgreSQL wait events, Hikari pool usage and process CPU.
 *
 * Measurement hygiene:
 * <ul>
 *   <li>The monitor uses its OWN JDBC connection created with the driver, never a connection from the Hikari pool,
 *       so it cannot take a connection away from a worker and cannot create artificial pool contention.</li>
 *   <li>It connects to the maintenance database (normally "postgres") instead of the benchmark database, so its
 *       autocommit queries are counted in a different pg_stat_database row and do not inflate the benchmark's
 *       commit statistics. If that is not possible it falls back to the benchmark database and reports
 *       {@link #sameDatabase()} = true; the runner then subtracts exactly one commit per sample.</li>
 * </ul>
 */
final class PerfMonitor {

    private static final Logger log = LoggerFactory.getLogger(PerfMonitor.class);

    private static final String WAIT_SQL = """
            SELECT COALESCE(wait_event_type, 'None') || ':' || COALESCE(wait_event, 'running') AS wait, COUNT(*) AS n
            FROM pg_stat_activity
            WHERE datname = ? AND state = 'active' AND backend_type = 'client backend'
              AND pid <> pg_backend_pid()
            GROUP BY 1""";

    private final HikariDataSource hikari;
    private final String monitorUrl;
    private final String benchmarkUrl;
    private final String user;
    private final String password;
    private final String targetDatabase;

    private final Map<String, Long> waitSamples = new ConcurrentHashMap<>();
    private final AtomicInteger maxActive = new AtomicInteger();
    private final AtomicInteger maxAwaiting = new AtomicInteger();
    private final AtomicLong samples = new AtomicLong();
    private final DoubleAdder cpuSum = new DoubleAdder();
    private final AtomicLong cpuCount = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private volatile boolean sameDatabase;
    private Thread thread;

    PerfMonitor(HikariDataSource hikari, String monitorUrl, String benchmarkUrl, String user, String password,
                String targetDatabase) {
        this.hikari = hikari;
        this.monitorUrl = monitorUrl;
        this.benchmarkUrl = benchmarkUrl;
        this.user = user;
        this.password = password;
        this.targetDatabase = targetDatabase;
    }

    /** jdbc:postgresql://host:5432/altbank_perf?x=y  ->  jdbc:postgresql://host:5432/postgres?x=y */
    static String maintenanceUrl(String jdbcUrl) {
        return jdbcUrl.replaceFirst("^(jdbc:postgresql://[^/]+/)[^?]+", "$1postgres");
    }

    void start() {
        thread = new Thread(this::loop, "perf-monitor");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() throws InterruptedException {
        running.set(false);
        thread.join(2_000);
    }

    Map<String, Long> waitSamples() {
        return waitSamples;
    }

    /** Peak connections borrowed from the pool: exactly the workers' usage, the monitor holds none. */
    int maxActiveConnections() {
        return maxActive.get();
    }

    int maxThreadsAwaitingConnection() {
        return maxAwaiting.get();
    }

    long samplesTaken() {
        return samples.get();
    }

    boolean sameDatabase() {
        return sameDatabase;
    }

    double avgCpu() {
        long n = cpuCount.get();
        return n == 0 ? -1 : cpuSum.sum() / n;
    }

    private Connection connect() throws SQLException {
        Properties props = new Properties();
        props.setProperty("user", user);
        props.setProperty("password", password);
        props.setProperty("ApplicationName", "altbank-perf-monitor");
        try {
            Connection c = DriverManager.getConnection(monitorUrl, props);
            sameDatabase = monitorUrl.equals(benchmarkUrl);
            return c;
        } catch (SQLException e) {
            log.warn("monitor cannot use the maintenance database (SQLSTATE {}); falling back to the benchmark database "
                    + "(its queries will be subtracted from the commit statistics)", e.getSQLState());
            sameDatabase = true;
            return DriverManager.getConnection(benchmarkUrl, props);
        }
    }

    private void loop() {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(WAIT_SQL)) {
            ps.setString(1, targetDatabase);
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
                    cpuSum.add(cpu);
                    cpuCount.incrementAndGet();
                }
                Thread.sleep(50);
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running.get()) {
                log.warn("performance monitor stopped early: {}", e.getClass().getSimpleName());
            }
        }
    }
}
