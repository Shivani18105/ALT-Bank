package com.altbank.integration;

import com.altbank.reporting.ReportRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Executes the five SHIPPED report queries (database/reports/*.sql, loaded from the classpath by ReportRepository)
 * against PostgreSQL with a small fixture whose results are known by hand (src/test/resources/reports-fixture.sql):
 * 3 customers, 4 accounts, 13 transactions (9 successful, 3 rejected, 1 failed).
 * Edge cases covered: UTC day bucketing, exclusive upper time bound, strict "more than N", a transfer between two
 * accounts of the same customer (listed once in the history), account without transactions, paging, unknown account.
 * The fixture empties the transaction tables, so these reports see only this data.
 */
class ReportsIT extends AbstractPostgresIT {

    private static final Instant MARCH_1 = Instant.parse("2026-03-01T00:00:00Z");

    @Autowired ReportRepository reports;

    @BeforeEach
    void loadFixture() {
        jdbc.execute((ConnectionCallback<Void>) con -> {
            ScriptUtils.executeSqlScript(con, new ClassPathResource("reports-fixture.sql"));
            return null;
        });
    }

    private static void assertMoney(String expected, Object actual) {
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual), "expected " + expected + " but was " + actual);
    }

    @Test
    void report1_topAccountsByTransactionVolume() {
        List<Map<String, Object>> rows = reports.topAccounts();
        assertEquals(3, rows.size(), "the account without transactions must not appear");
        assertEquals("ALTRPT0001", rows.get(0).get("account_number"));
        assertEquals(5L, rows.get(0).get("transaction_count"));
        assertMoney("1530", rows.get(0).get("total_amount"));      // 1000 + 200 + 300 + 10 + 20 (successful legs only)
        assertEquals("ALTRPT0003", rows.get(1).get("account_number"));
        assertEquals(4L, rows.get(1).get("transaction_count"));
        assertMoney("950", rows.get(1).get("total_amount"));       // 500 + 300 + 100 + 50
        assertEquals("ALTRPT0002", rows.get(2).get("account_number"));
        assertEquals(3L, rows.get(2).get("transaction_count"));
        assertMoney("170", rows.get(2).get("total_amount"));       // 100 + 50 + 20
    }

    @Test
    void report2_failedAndRejectedTransactionsGroupedByReason() {
        List<Map<String, Object>> rows = reports.failedByReason(MARCH_1, Instant.parse("2026-04-01T00:00:00Z"));
        assertEquals(3, rows.size());
        assertEquals("INSUFFICIENT_BALANCE", rows.get(0).get("error_category"));
        assertEquals("REJECTED", rows.get(0).get("status"));
        assertEquals(2L, rows.get(0).get("occurrences"));
        assertMoney("14000", rows.get(0).get("total_requested_amount"));   // 5000 + 9000
        // equal counts: ordered by status, so FAILED comes before REJECTED
        assertEquals("PROCESSING_ERROR", rows.get(1).get("error_category"));
        assertEquals("FAILED", rows.get(1).get("status"));
        assertEquals("ACCOUNT_NOT_FOUND", rows.get(2).get("error_category"));

        List<Map<String, Object>> narrowed = reports.failedByReason(Instant.parse("2026-03-03T00:00:00Z"), Instant.parse("2026-04-01T00:00:00Z"));
        assertEquals(1, narrowed.size(), "time window must filter");
        assertEquals("PROCESSING_ERROR", narrowed.get(0).get("error_category"));
    }

    @Test
    void report3_dailyAmountByTypeCountsOnlySuccessfulAndBucketsByUtcDay() {
        List<Map<String, Object>> rows = reports.dailyAmountByType(MARCH_1, Instant.parse("2026-03-05T00:00:00Z"));
        assertEquals(7, rows.size());
        // newest day first; RPT-T12 happened at 23:30 UTC-5 on 3 March = 4 March in UTC
        assertEquals("2026-03-04", String.valueOf(rows.get(0).get("day")));
        assertEquals("DEPOSIT", rows.get(0).get("type"));
        assertMoney("10", rows.get(0).get("total_amount"));
        Map<String, Object> transfers = rows.stream()
                .filter(r -> "2026-03-02".equals(String.valueOf(r.get("day"))) && "TRANSFER".equals(r.get("type"))).findFirst().orElseThrow();
        assertEquals(2L, transfers.get("transaction_count"));
        assertMoney("400", transfers.get("total_amount"));
        assertMoney("200", transfers.get("average_amount"));
        Map<String, Object> march1Deposits = rows.stream()
                .filter(r -> "2026-03-01".equals(String.valueOf(r.get("day"))) && "DEPOSIT".equals(r.get("type"))).findFirst().orElseThrow();
        assertMoney("1500", march1Deposits.get("total_amount"));
        assertMoney("750", march1Deposits.get("average_amount"));
        assertTrue(rows.stream().noneMatch(r -> r.get("type") == null), "rejected/failed requests are not part of the amounts");

        // the upper bound is exclusive: 04:30 UTC on 4 March is outside [1 March, 4 March)
        assertEquals(6, reports.dailyAmountByType(MARCH_1, Instant.parse("2026-03-04T00:00:00Z")).size());
    }

    @Test
    void report4_accountsWithMoreThanNTransactions_isStrictlyGreaterThan() {
        // transactions touching each account in any status and either leg: ALTRPT0001=6, ALTRPT0003=5, ALTRPT0002=4, ALTRPT0004=0
        List<Map<String, Object>> overThree = reports.accountsOver(3);
        assertEquals(List.of("ALTRPT0001", "ALTRPT0003", "ALTRPT0002"), overThree.stream().map(r -> (String) r.get("account_number")).toList());
        assertEquals(6L, overThree.get(0).get("transaction_count"));
        assertEquals(List.of("ALTRPT0001", "ALTRPT0003"), reports.accountsOver(4).stream().map(r -> (String) r.get("account_number")).toList());
        assertEquals(List.of("ALTRPT0001"), reports.accountsOver(5).stream().map(r -> (String) r.get("account_number")).toList());
        assertTrue(reports.accountsOver(6).isEmpty(), "6 is not MORE than 6");
    }

    @Test
    void report5_completeTransactionHistoryForACustomer() {
        List<Map<String, Object>> history = reports.customerHistory("CUSTRPT01", 100, 0);
        assertEquals(9, history.size());
        assertEquals("RPT-T12", history.get(0).get("transaction_id"), "newest first");
        assertEquals(1, history.stream().filter(r -> "RPT-T13".equals(r.get("transaction_id"))).count(),
                "a transfer between two accounts of the same customer is listed once");
        assertTrue(history.stream().anyMatch(r -> "REJECTED".equals(r.get("status"))), "history includes non-successful requests");
        assertTrue(history.stream().noneMatch(r -> "RPT-T02".equals(r.get("transaction_id"))), "other customers' transactions are excluded");

        assertEquals(List.of("RPT-T08", "RPT-T06", "RPT-T05"),
                reports.customerHistory("CUSTRPT01", 3, 3).stream().map(r -> (String) r.get("transaction_id")).toList(), "paging");
        assertEquals(5, reports.customerHistory("CUSTRPT02", 100, 0).size());
        assertTrue(reports.customerHistory("CUSTRPT03", 100, 0).isEmpty(), "customer without transactions");
        assertTrue(reports.customerHistory("NO-SUCH-CUSTOMER", 100, 0).isEmpty());
    }
}
