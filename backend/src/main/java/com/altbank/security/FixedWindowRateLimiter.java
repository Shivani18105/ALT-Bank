package com.altbank.security;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Small in-memory fixed-window limiter (per node). For multi-node deployments use a shared store/gateway. */
public class FixedWindowRateLimiter {

    private static final long WINDOW_MS = 60_000L;
    private static final int CLEANUP_THRESHOLD = 10_000;

    private record Window(long start, int count) {}

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final LongSupplier clockMillis;

    public FixedWindowRateLimiter() {
        this(System::currentTimeMillis);
    }

    public FixedWindowRateLimiter(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    /** @return true if the call is allowed (and counted), false if the key exceeded {@code limit} in this window */
    public boolean tryAcquire(String key, int limit) {
        long now = clockMillis.getAsLong();
        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.entrySet().removeIf(e -> now - e.getValue().start() >= 2 * WINDOW_MS);
        }
        boolean[] allowed = {false};
        windows.compute(key, (k, w) -> {
            if (w == null || now - w.start() >= WINDOW_MS) {
                allowed[0] = limit > 0;
                return new Window(now, 1);
            }
            if (w.count() < limit) {
                allowed[0] = true;
                return new Window(w.start(), w.count() + 1);
            }
            allowed[0] = false;
            return w;
        });
        return allowed[0];
    }
}
