package com.altbank.transaction;

import com.altbank.exception.ServiceBusyException;

import java.util.List;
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
 *
 * Shutdown safety: once {@link #close()} has started, no new task is accepted (blocked producers are released with
 * a {@link ServiceBusyException}) and a task is never left in the queue without a worker to run it, so no
 * returned future can stay incomplete forever. Tasks discarded by a forced shutdown are completed exceptionally.
 */
public final class BoundedWorkerPool implements AutoCloseable {

    /** A queued unit of work that knows its future, so a discarded task can still be failed. */
    private static final class Task implements Runnable {
        private final Supplier<?> work;
        private final CompletableFuture<Object> future;

        @SuppressWarnings("unchecked")
        Task(Supplier<?> work, CompletableFuture<?> future) {
            this.work = work;
            this.future = (CompletableFuture<Object>) future;
        }

        @Override
        public void run() {
            try {
                future.complete(work.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        }

        void discard() {
            future.completeExceptionally(new ServiceBusyException());
        }
    }

    /** Blocks the producer while the queue is full, but never past a shutdown (no lost tasks, no stuck producers). */
    private static final class BlockingPolicy implements RejectedExecutionHandler {
        @Override
        public void rejectedExecution(Runnable task, ThreadPoolExecutor executor) {
            if (executor.isShutdown()) {
                throw new RejectedExecutionException("Worker pool is shut down");
            }
            try {
                // Bounded waits so that a shutdown which starts while we are blocked is noticed.
                while (!executor.getQueue().offer(task, 100, TimeUnit.MILLISECONDS)) {
                    if (executor.isShutdown()) {
                        throw new RejectedExecutionException("Worker pool shut down while waiting for queue space");
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new RejectedExecutionException("Interrupted while waiting for queue space", ie);
            }
            // Shutdown may have begun between the offer and here. If the task is still queued nobody is
            // guaranteed to run it, so take it back and reject; if a worker already took it, it will run.
            if (executor.isShutdown() && executor.getQueue().remove(task)) {
                throw new RejectedExecutionException("Worker pool shut down");
            }
        }
    }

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
        RejectedExecutionHandler handler = blockWhenFull ? new BlockingPolicy() : new ThreadPoolExecutor.AbortPolicy();
        this.executor = new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, queue, factory, handler);
    }

    /** @throws ServiceBusyException if the bounded queue is full (reject policy) or the pool is shut down */
    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(new Task(task, future));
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
                failDiscarded(executor.shutdownNow());
            }
        } catch (InterruptedException e) {
            failDiscarded(executor.shutdownNow());
            Thread.currentThread().interrupt();
        }
    }

    private static void failDiscarded(List<Runnable> discarded) {
        for (Runnable r : discarded) {
            if (r instanceof Task task) {
                task.discard();
            }
        }
    }
}
