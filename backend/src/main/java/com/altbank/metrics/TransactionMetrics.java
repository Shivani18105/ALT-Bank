package com.altbank.metrics;

import com.altbank.domain.TransactionResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Prometheus names (after Micrometer conversion):
 * transactions_total{type,status}, transaction_processing_duration_seconds{type},
 * transaction_processing_errors_total, transaction_retries_total. Pool usage comes from hikaricp_connections_* (Spring Boot).
 */
@Component
public class TransactionMetrics {

    private final MeterRegistry registry;

    public TransactionMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void record(TransactionResult result, long durationMs) {
        if (result.duplicate()) {
            registry.counter("transactions.duplicates", "type", result.type().name()).increment();
            return;
        }
        registry.counter("transactions", "type", result.type().name(), "status", result.status().name()).increment();
        Timer.builder("transaction.processing.duration").tag("type", result.type().name())
                .publishPercentileHistogram().register(registry).record(Duration.ofMillis(durationMs));
    }

    /** A transaction attempt was rolled back by a deadlock / lock-timeout style failure and is being retried. */
    public void recordRetry() {
        registry.counter("transaction.retries").increment();
    }

    public void recordTechnicalError() {
        registry.counter("transaction.processing.errors").increment();
    }
}
