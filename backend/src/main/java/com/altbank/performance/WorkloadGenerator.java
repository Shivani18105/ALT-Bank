package com.altbank.performance;

import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Deterministic synthetic workload (same seed => identical workload, so worker counts are compared fairly).
 * Mix: 40% deposit / 35% withdrawal / 25% transfer, 20% of operations on a small "hot" set of accounts,
 * ~1% invalid amounts, ~0.5% unknown accounts, ~0.5% same-account transfers, ~0.5% idempotent replays.
 */
public final class WorkloadGenerator {

    public static final String ACCOUNT_PREFIX = "ALTP";
    public static final String UNKNOWN_ACCOUNT = "ALTP99999999";

    private final int accountCount;
    private final int hotAccounts;
    private final long seed;

    public WorkloadGenerator(int accountCount, int hotAccounts, long seed) {
        if (accountCount < 10 || hotAccounts < 1 || hotAccounts > accountCount) {
            throw new IllegalArgumentException("invalid account configuration");
        }
        this.accountCount = accountCount;
        this.hotAccounts = hotAccounts;
        this.seed = seed;
    }

    public static String accountNumber(int index) {
        return ACCOUNT_PREFIX + String.format("%08d", index);
    }

    public List<TransactionCommand> generate(int count) {
        Random rnd = new Random(seed);
        List<TransactionCommand> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            String id = String.format("PERF%08d", i);
            // ~0.5% of requests re-send an earlier transaction (client retry) to exercise idempotent replay
            if (i > 100 && rnd.nextInt(200) == 0) {
                out.add(out.get(rnd.nextInt(out.size())));
                continue;
            }
            out.add(next(rnd, id));
        }
        return out;
    }

    private TransactionCommand next(Random rnd, String id) {
        int dice = rnd.nextInt(100);
        String corr = "perf-" + id;
        if (dice < 40) {
            String dest = rnd.nextInt(200) == 0 ? UNKNOWN_ACCOUNT : pickAccount(rnd);
            return TransactionCommand.deposit(id, dest, amount(rnd, 1_000, 500_000), Channel.SYSTEM, corr, "perf-runner");
        }
        if (dice < 75) {
            String src = rnd.nextInt(200) == 0 ? UNKNOWN_ACCOUNT : pickAccount(rnd);
            return TransactionCommand.withdrawal(id, src, amount(rnd, 1_000, 800_000), Channel.SYSTEM, corr, "perf-runner");
        }
        String src = pickAccount(rnd);
        String dst = src;
        if (rnd.nextInt(200) != 0) {              // ~0.5% deliberately same-account (must be REJECTED)
            while (dst.equals(src)) {
                dst = pickAccount(rnd);
            }
        }
        return TransactionCommand.transfer(id, src, dst, amount(rnd, 1_000, 500_000), Channel.SYSTEM, corr, "perf-runner");
    }

    private String pickAccount(Random rnd) {
        int index = rnd.nextInt(5) == 0 ? 1 + rnd.nextInt(hotAccounts) : 1 + rnd.nextInt(accountCount);
        return accountNumber(index);
    }

    /** Amount in paise between min and max; ~1% are invalid (zero/negative). Always exactly 2 decimals. */
    private BigDecimal amount(Random rnd, int minPaise, int maxPaise) {
        int roll = rnd.nextInt(100);
        if (roll == 0) {
            return BigDecimal.valueOf(rnd.nextBoolean() ? 0 : -(1 + rnd.nextInt(10_000)), 2);
        }
        return BigDecimal.valueOf(minPaise + rnd.nextInt(maxPaise - minPaise), 2);
    }
}
