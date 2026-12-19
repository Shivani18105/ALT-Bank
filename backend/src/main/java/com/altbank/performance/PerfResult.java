package com.altbank.performance;

import java.util.Map;

/**
 * Measured outcome for one worker count. Everything here is measured, nothing is estimated.
 * Latencies are END-TO-END per transaction: from the start of processing until after the database commit returned
 * (including any deadlock retries); they do not include time spent waiting in the submission queue.
 * hikariMaxActiveObserved is the peak number of pooled connections in use by workers (the monitor uses none).
 */
public record PerfResult(
        int workers,
        int totalRequests,
        long elapsedMillis,
        double transactionsPerSecond,
        long success,
        long rejected,
        long failed,
        long duplicatesReplayed,
        long unexpectedErrors,
        Map<String, Long> outcomesByErrorCode,
        long latencyAvgMs,
        long latencyP95Ms,
        long latencyMaxMs,
        double avgProcessCpuLoad,
        int hikariMaxPoolSize,
        int hikariMaxActiveObserved,
        int hikariMaxThreadsAwaitingObserved,
        Map<String, Long> waitEventSamples,
        long samplesTaken,
        long deadlocksDelta,
        long commitsDelta,
        long rollbacksDelta,
        long blocksReadDelta,
        long blocksHitDelta,
        boolean invariantsOk,
        String invariantReport,
        String observedBottleneck) {

    /** Copy with the rule-based bottleneck summary filled in (the only field computed after the run). */
    public PerfResult withObservedBottleneck(String summary) {
        return new PerfResult(workers, totalRequests, elapsedMillis, transactionsPerSecond, success, rejected, failed,
                duplicatesReplayed, unexpectedErrors, outcomesByErrorCode, latencyAvgMs, latencyP95Ms, latencyMaxMs,
                avgProcessCpuLoad, hikariMaxPoolSize, hikariMaxActiveObserved, hikariMaxThreadsAwaitingObserved,
                waitEventSamples, samplesTaken, deadlocksDelta, commitsDelta, rollbacksDelta, blocksReadDelta,
                blocksHitDelta, invariantsOk, invariantReport, summary);
    }
}
