package com.altbank.logging;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a Throwable into a short, data-free description that is safe to log and to persist.
 *
 * Why: database exception MESSAGES can contain row contents (for example a PostgreSQL check violation says
 * "Failing row contains (...)" with balances and account numbers), and a stack trace prints that message.
 * This class therefore never reads {@link Throwable#getMessage()}. It keeps only class names, the SQLSTATE
 * (e.g. 23514 check violation, 40P01 deadlock) and up to {@value #MAX_FRAMES} ALT Bank stack frames.
 */
public final class ExceptionSanitizer {

    private static final int MAX_FRAMES = 5;
    private static final int MAX_CAUSE_DEPTH = 10;

    /** @param sqlState SQLSTATE of the first SQLException in the cause chain, or null */
    public record Summary(String type, String rootType, String sqlState, String location) {

        /** Compact single-line form for the failed_transaction.technical_detail column (max 500 chars). */
        public String asDetail() {
            StringBuilder sb = new StringBuilder("type=").append(type).append("; root=").append(rootType);
            if (sqlState != null) {
                sb.append("; sqlState=").append(sqlState);
            }
            if (!location.isEmpty()) {
                sb.append("; at=").append(location);
            }
            return sb.length() <= 500 ? sb.toString() : sb.substring(0, 500);
        }
    }

    private ExceptionSanitizer() {
    }

    public static Summary summarize(Throwable t) {
        if (t == null) {
            return new Summary("unknown", "unknown", null, "");
        }
        Throwable root = t;
        String sqlState = null;
        int depth = 0;
        for (Throwable cur = t; cur != null && depth < MAX_CAUSE_DEPTH; cur = cur.getCause(), depth++) {
            root = cur;
            if (sqlState == null && cur instanceof SQLException sql) {
                sqlState = sql.getSQLState();
            }
        }
        return new Summary(t.getClass().getSimpleName(), root.getClass().getSimpleName(), sqlState, location(t));
    }

    /** Up to MAX_FRAMES frames of our own code, innermost first: {@code Class.method:line < Class.method:line}. */
    private static String location(Throwable t) {
        List<String> frames = new ArrayList<>();
        int depth = 0;
        for (Throwable cur = t; cur != null && frames.size() < MAX_FRAMES && depth < MAX_CAUSE_DEPTH; cur = cur.getCause(), depth++) {
            for (StackTraceElement e : cur.getStackTrace()) {
                if (e.getClassName().startsWith("com.altbank.")) {
                    String simple = e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1);
                    String frame = simple + "." + e.getMethodName() + ":" + e.getLineNumber();
                    if (!frames.contains(frame)) {
                        frames.add(frame);
                    }
                    if (frames.size() >= MAX_FRAMES) {
                        break;
                    }
                }
            }
        }
        return String.join(" < ", frames);
    }
}
