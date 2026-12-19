package com.altbank.integration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.altbank.domain.Channel;
import com.altbank.domain.TransactionCommand;
import com.altbank.transaction.TransactionProcessor;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.logstash.logback.encoder.LogstashEncoder;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs real transactions, encodes the resulting application-log events with the SAME encoder the application uses
 * (LogstashEncoder) and verifies every line: valid JSON, NO duplicate keys (strict parser), all fields the
 * assignment asks for, masked account numbers. The lines are also written to target/sample-logs/structured-logs.jsonl;
 * scripts/refresh-sample-logs.sh copies them into docs/sample-logs after validating them.
 */
class StructuredLogIT extends AbstractPostgresIT {

    @Autowired TransactionProcessor processor;

    @Test
    void emittedLogLinesAreStrictJson_withRequiredFields_andMaskedAccounts() throws Exception {
        Logger outcomeLogger = (Logger) LoggerFactory.getLogger("com.altbank.transaction.OutcomeLogger");
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        outcomeLogger.addAppender(captured);
        LogstashEncoder encoder = new LogstashEncoder();
        encoder.setContext(outcomeLogger.getLoggerContext());
        encoder.setCustomFields("{\"app\":\"alt-bank\",\"bank\":\"ALT Bank\"}");
        encoder.start();
        try {
            String acct = newAccount("1000.00");
            String other = newAccount("50.00");
            processor.process(TransactionCommand.withdrawal(txnId("LOGOK"), acct, new BigDecimal("100.00"), Channel.ATM, "corr-log-0001", "tester"));
            processor.process(TransactionCommand.withdrawal(txnId("LOGINS"), acct, new BigDecimal("99999.00"), Channel.ATM, "corr-log-0002", "tester"));
            processor.process(TransactionCommand.transfer(txnId("LOGTRF"), acct, other, new BigDecimal("10.00"), Channel.MOBILE_BANKING, "corr-log-0003", "tester"));
            processor.process(TransactionCommand.deposit(txnId("LOGNF"), "ALT9999999999", new BigDecimal("10.00"), Channel.BRANCH, "corr-log-0004", "tester"));
        } finally {
            outcomeLogger.detachAppender(captured);
        }

        assertTrue(captured.list.size() >= 4, "expected one outcome line per transaction");
        JsonFactory strict = new JsonFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        ObjectMapper mapper = new ObjectMapper(strict);
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : captured.list) {
            String json = new String(encoder.encode(event), StandardCharsets.UTF_8).strip();
            JsonNode n = mapper.readTree(json);        // throws on invalid JSON or on a duplicate key
            for (String field : List.of("@timestamp", "message", "level", "thread_name", "transactionId", "operation",
                    "correlationId", "status", "durationMs", "channel")) {
                assertTrue(n.hasNonNull(field), field + " missing in " + json);
            }
            if (!"SUCCESS".equals(n.get("status").asText())) {
                assertTrue(n.hasNonNull("errorCategory"), "errorCategory missing in " + json);
            }
            for (String accountField : List.of("sourceAccount", "destinationAccount")) {
                if (n.hasNonNull(accountField)) {
                    assertTrue(n.get(accountField).asText().matches("[A-Z]+\\*+\\d{4}"), "account not masked in " + json);
                }
            }
            lines.add(json);
        }
        Path out = Path.of("target", "sample-logs");
        Files.createDirectories(out);
        Files.write(out.resolve("structured-logs.jsonl"), lines, StandardCharsets.UTF_8);
    }
}
