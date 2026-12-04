package com.altbank.transaction;

import com.altbank.exception.ServiceBusyException;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Fixed-size worker pool with a bounded queue: never more than {@code workers} threads and
 * {@code queueCapacity} waiting tasks. Two overload policies:
 * reject (API: fail fast with 503) or block the producer (batch/simulator: natural back-pressure).
 */
public final class BoundedWorkerPool implements AutoCloseable {

    private final ThreadPoolExecutor executor;
    private final int workers;

    public BoundedWorkerPool(String namePrefix, int workers, int queueCapacity, boolean blockWhenFull) {
        if (workers < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("workers and queueCapacity must be >= 1");
        }
        this.workers = workers;
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, namePrefix + "-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        BlockingQueue<Runnable> queue = new ArrayBlockingQueue<>(queueCapacity);
        RejectedExecutionHandler handler = blockWhenFull
                ? (task, ex) -> {
                    try {
                        ex.getQueue().put(task);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RejectedExecutionException("Interrupted while waiting for queue space", ie);
                    }
                }
                : new ThreadPoolExecutor.AbortPolicy();
        this.executor = new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, queue, factory, handler);
    }

    /** @throws ServiceBusyException if the bounded queue is full (reject policy) or the pool is shut down */
    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    future.complete(task.get());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            throw new ServiceBusyException();
        }
        return future;
    }

    public int workers() {
        return workers;
    }

    public int queuedTasks() {
        return executor.getQueue().size();
    }

    public int activeWorkers() {
        return executor.getActiveCount();
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
