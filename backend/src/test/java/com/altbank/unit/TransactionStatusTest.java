package com.altbank.unit;

import com.altbank.domain.TransactionLifecycle;
import com.altbank.domain.TransactionStatus;
import org.junit.jupiter.api.Test;

import static com.altbank.domain.TransactionStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class TransactionStatusTest {

    @Test
    void happyPathTransitionsAreAllowed() {
        assertTrue(RECEIVED.canTransitionTo(PROCESSING));
        assertTrue(PROCESSING.canTransitionTo(SUCCESS));
        assertTrue(PROCESSING.canTransitionTo(FAILED));
        assertTrue(PROCESSING.canTransitionTo(REJECTED));
        assertTrue(RECEIVED.canTransitionTo(REJECTED));
    }

    @Test
    void terminalStatesCannotChange() {
        for (TransactionStatus terminal : new TransactionStatus[]{SUCCESS, FAILED, REJECTED}) {
            assertTrue(terminal.isTerminal());
            for (TransactionStatus next : TransactionStatus.values()) {
                assertFalse(terminal.canTransitionTo(next), terminal + " -> " + next);
            }
        }
    }

    @Test
    void cannotSkipProcessingToSuccess() {
        assertFalse(RECEIVED.canTransitionTo(SUCCESS));
        assertThrows(IllegalStateException.class, () -> RECEIVED.requireTransitionTo(SUCCESS));
    }

    @Test
    void lifecycleRecordsEveryTransition() {
        TransactionLifecycle l = new TransactionLifecycle();
        l.moveTo(PROCESSING, "validated");
        l.moveTo(SUCCESS, null);
        assertEquals(SUCCESS, l.current());
        assertEquals(2, l.changes().size());
        assertEquals(RECEIVED, l.changes().get(0).from());
        assertThrows(IllegalStateException.class, () -> l.moveTo(FAILED, "too late"));
    }
}
