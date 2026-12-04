package com.altbank.transaction;

import com.altbank.domain.TransactionCommand;
import org.springframework.stereotype.Component;

@Component
public class NoOpProcessingHooks implements ProcessingHooks {
    @Override
    public void afterDebit(TransactionCommand command) {
        // intentionally empty
    }
}
