package com.altbank.performance;

import java.util.Map;

/** Measured outcome for one worker count. Everything here is measured, nothing is estimated. */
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
        String observedBottleneck) {}
