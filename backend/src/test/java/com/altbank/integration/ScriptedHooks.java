package com.altbank.integration;

import com.altbank.domain.TransactionCommand;
import com.altbank.transaction.ProcessingHooks;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.function.Consumer;

/**
 * Test-only {@link ProcessingHooks} whose behaviour each test scripts: inject a failure at a precise point of the
 * database transaction, or park a thread there to force a particular interleaving. Always {@link #reset()} in
 * {@code @AfterEach}. Shared by RollbackIT, RetryIT, ForcedOrderingIT and BackpressureIT (one Spring context).
 */
public class ScriptedHooks implements ProcessingHooks {

    private static final Consumer<TransactionCommand> NOTHING = c -> { };

    private volatile Consumer<TransactionCommand> onAfterLock = NOTHING;
    private volatile Consumer<TransactionCommand> onAfterDebit = NOTHING;
    private volatile Consumer<TransactionCommand> onAfterCredit = NOTHING;

    public void onAfterLock(Consumer<TransactionCommand> action) {
        this.onAfterLock = action;
    }

    public void onAfterDebit(Consumer<TransactionCommand> action) {
        this.onAfterDebit = action;
    }

    public void onAfterCredit(Consumer<TransactionCommand> action) {
        this.onAfterCredit = action;
    }

    public void reset() {
        onAfterLock = NOTHING;
        onAfterDebit = NOTHING;
        onAfterCredit = NOTHING;
    }

    @Override
    public void afterLock(TransactionCommand command) {
        onAfterLock.accept(command);
    }

    @Override
    public void afterDebit(TransactionCommand command) {
        onAfterDebit.accept(command);
    }

    @Override
    public void afterCredit(TransactionCommand command) {
        onAfterCredit.accept(command);
    }

    @TestConfiguration
    public static class Config {
        @Bean
        @Primary
        ScriptedHooks scriptedHooks() {
            return new ScriptedHooks();
        }
    }
}
