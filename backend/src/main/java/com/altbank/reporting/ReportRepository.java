package com.altbank.reporting;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Executes the reporting SQL files from database/reports (packaged on the classpath under /reports). */
@Repository
public class ReportRepository {

    private final JdbcTemplate jdbc;

    public ReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The SQL files never change at runtime, so each one is read from the classpath once. */
    private static final Map<String, String> SQL_CACHE = new ConcurrentHashMap<>();

    private static String sql(String name) {
        return SQL_CACHE.computeIfAbsent(name, n -> {
            try (var in = new ClassPathResource("reports/" + n + ".sql").getInputStream()) {
                return StreamUtils.copyToString(in, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("Missing report SQL: " + n, e);
            }
        });
    }

    public List<Map<String, Object>> topAccounts() {
        return jdbc.queryForList(sql("report1_top_accounts"));
    }

    public List<Map<String, Object>> failedByReason(Instant from, Instant to) {
        return jdbc.queryForList(sql("report2_failed_by_reason"), Timestamp.from(from), Timestamp.from(to));
    }

    public List<Map<String, Object>> dailyAmountByType(Instant from, Instant to) {
        return jdbc.queryForList(sql("report3_daily_amount_by_type"), Timestamp.from(from), Timestamp.from(to));
    }

    public List<Map<String, Object>> accountsOver(long n) {
        return jdbc.queryForList(sql("report4_accounts_over_n"), n);
    }

    public List<Map<String, Object>> customerHistory(String customerNumber, int limit, int offset) {
        return jdbc.queryForList(sql("report5_customer_history"), customerNumber, limit, offset);
    }

    public Map<String, Object> summary() {
        return jdbc.queryForMap(sql("summary"));
    }

    public List<Map<String, Object>> recentFailures(int limit) {
        return jdbc.queryForList(sql("recent_failures"), limit);
    }
}
