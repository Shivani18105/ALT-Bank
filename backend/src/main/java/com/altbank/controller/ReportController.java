package com.altbank.controller;

import com.altbank.reporting.ReportRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Read-only reporting for ADMIN and AUDITOR (enforced in SecurityConfig). */
@Validated
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportRepository reports;

    public ReportController(ReportRepository reports) {
        this.reports = reports;
    }

    @GetMapping("/summary")
    public Map<String, Object> summary() {
        return reports.summary();
    }

    @GetMapping("/top-accounts")
    public List<Map<String, Object>> topAccounts() {
        return reports.topAccounts();
    }

    @GetMapping("/failed-transactions")
    public List<Map<String, Object>> failed(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return reports.failedByReason(from(from), to(to));
    }

    @GetMapping("/daily-volume")
    public List<Map<String, Object>> daily(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return reports.dailyAmountByType(from(from), to(to));
    }

    @GetMapping("/busy-accounts")
    public List<Map<String, Object>> busy(@RequestParam(defaultValue = "10") @Min(0) long minTransactions) {
        return reports.accountsOver(minTransactions);
    }

    @GetMapping("/customers/{customerNumber}/history")
    public List<Map<String, Object>> customerHistory(@PathVariable @Pattern(regexp = "^CUST[0-9A-Z]{4,16}$") String customerNumber,
                                                     @RequestParam(defaultValue = "0") @Min(0) int page,
                                                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return reports.customerHistory(customerNumber, size, page * size);
    }

    @GetMapping("/recent-failures")
    public List<Map<String, Object>> recentFailures(@RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit) {
        return reports.recentFailures(limit);
    }

    private static Instant from(Instant v) {
        return v != null ? v : Instant.EPOCH;
    }

    private static Instant to(Instant v) {
        return v != null ? v : Instant.now().plus(Duration.ofDays(1));
    }
}
