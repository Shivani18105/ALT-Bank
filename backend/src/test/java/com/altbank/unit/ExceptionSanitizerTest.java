package com.altbank.unit;

import com.altbank.logging.ExceptionSanitizer;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class ExceptionSanitizerTest {

    /** Stands in for a driver exception whose MESSAGE carries row data, like a PostgreSQL check violation. */
    private static SQLException leakyDatabaseError() {
        return new SQLException("ERROR: new row for relation \"account\" violates check constraint \"ck_account_balance\"\n"
                + "  Detail: Failing row contains (42, ALT1000000001, 7, SAVINGS, -777.77, ACTIVE).", "23514");
    }

    @Test
    void neverIncludesTheExceptionMessage() {
        RuntimeException wrapped = new IllegalStateException("wrapper with ALT1000000001", leakyDatabaseError());
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(wrapped);
        String all = s.asDetail() + s.type() + s.rootType() + s.sqlState() + s.location();
        assertFalse(all.contains("777"), all);
        assertFalse(all.contains("ALT1000000001"), all);
        assertFalse(all.contains("Failing row"), all);
    }

    @Test
    void keepsClassNamesAndSqlStateForDiagnosis() {
        ExceptionSanitizer.Summary s = ExceptionSanitizer.summarize(new IllegalStateException("x", leakyDatabaseError()));
        assertEquals("IllegalStateException", s.type());
        assertEquals("SQLException", s.rootType());
        assertEquals("23514", s.sqlState());
        assertTrue(s.asDetail().contains("sqlState=23514"));
        assertTrue(s.location().contains("ExceptionSanitizerTest"), "own stack frames are kept: " + s.location());
    }

    @Test
    void detailIsBoundedAndNullSafe() {
        assertTrue(ExceptionSanitizer.summarize(null).asDetail().length() <= 500);
        assertNull(ExceptionSanitizer.summarize(new RuntimeException("no sql")).sqlState());
        Throwable deep = new RuntimeException("end");
        for (int i = 0; i < 50; i++) {
            deep = new RuntimeException("level " + i, deep);       // cause chains are walked with a depth limit
        }
        assertTrue(ExceptionSanitizer.summarize(deep).asDetail().length() <= 500);
    }
}
