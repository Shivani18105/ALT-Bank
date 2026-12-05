package com.altbank.transaction;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionResult;
import com.altbank.exception.AltBankException;
import com.altbank.exception.TransactionProcessingException;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Entry point for API callers: runs the processor on the bounded worker pool and waits for the outcome. */
@Service
public class TransactionExecutionService {

    private final BoundedWorkerPool pool;
    private final TransactionProcessor processor;
    private final long timeoutSeconds;

    public TransactionExecutionService(BoundedWorkerPool pool, TransactionProcessor processor, AltBankProperties props) {
        this.pool = pool;
        this.processor = processor;
        this.timeoutSeconds = props.worker().requestTimeoutSeconds();
    }

    public TransactionResult execute(TransactionCommand command) {
        CompletableFuture<TransactionResult> future = pool.submit(() -> processor.process(command));
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            // Outcome unknown to the caller; retrying with the SAME transactionId is safe (idempotent).
            throw new TransactionProcessingException("Processing timed out; retry with the same transactionId to obtain the outcome.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof AltBankException bank) {
                throw bank;
            }
            throw new TransactionProcessingException(TransactionProcessingException.PUBLIC_MESSAGE, cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransactionProcessingException("Interrupted while waiting for the transaction outcome.", e);
        }
    }
}
