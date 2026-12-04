package com.altbank.transaction;

import com.altbank.domain.TransactionCommand;

/**
 * Test seam for fault injection (rollback tests). Production wiring is {@link NoOpProcessingHooks}.
 */
public interface ProcessingHooks {

    /** Called inside the database transaction after the source was debited and before the destination is credited. */
    void afterDebit(TransactionCommand command);
}
