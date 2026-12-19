package com.altbank.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** End-to-end API tests: authentication, role checks, IDOR protection, idempotent replay, error model. */
@AutoConfigureMockMvc
class ApiSecurityIT extends AbstractPostgresIT {

    private static final AtomicLong N = new AtomicLong(9_000_000_000L);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired PasswordEncoder encoder;

    String aliceUser, bobUser, aliceAcct, bobAcct, staffUser;
    static final String PASSWORD = "Str0ngPassw0rd!";

    @BeforeEach
    void users() {
        long n = N.incrementAndGet();
        aliceUser = "alice" + n; bobUser = "bob" + n; staffUser = "staff" + n;
        long aliceCust = customer("A" + n), bobCust = customer("B" + n);
        aliceAcct = account(aliceCust, "1000.00");
        bobAcct = account(bobCust, "1000.00");
        user(aliceUser, "CUSTOMER", aliceCust);
        user(bobUser, "CUSTOMER", bobCust);
        user(staffUser, "BANK_EMPLOYEE", null);
    }

    private long customer(String tag) {
        return jdbc.queryForObject("INSERT INTO customer (customer_number, first_name, last_name, email) VALUES (?, 'T', 'T', ?) RETURNING id",
                Long.class, "CUST" + N.incrementAndGet(), tag.toLowerCase() + "@example.test");
    }

    private String account(long cust, String bal) {
        String no = "ALT" + N.incrementAndGet();
        jdbc.update("INSERT INTO account (account_number, customer_id, account_type, balance) VALUES (?, ?, 'SAVINGS', ?)", no, cust, new BigDecimal(bal));
        return no;
    }

    private void user(String name, String role, Long cust) {
        jdbc.update("INSERT INTO app_user (username, password_hash, role, customer_id) VALUES (?, ?, ?, ?)", name, encoder.encode(PASSWORD), role, cust);
    }

    private String login(String user, String pass) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}")).andReturn();
        assertEquals(200, r.getResponse().getStatus());
        return mapper.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test
    void unauthenticatedRequestsGet401() throws Exception {
        mvc.perform(get("/api/v1/accounts/mine")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/accounts/" + aliceAcct)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordAndUnknownUserGetSameGenericError_andAccountLocksAfterRepeatedFailures() throws Exception {
        String body1 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + aliceUser + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String body2 = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"nobody-here\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertEquals(mapper.readTree(body1).get("message"), mapper.readTree(body2).get("message"));
        // test profile: lock after 3 failures
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"" + aliceUser + "\",\"password\":\"wrong-password\"}")).andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + aliceUser + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());   // correct password refused while locked
    }

    @Test
    void customerCannotReadOrDebitSomeoneElsesAccount_IDOR() throws Exception {
        String token = login(aliceUser, PASSWORD);
        mvc.perform(get("/api/v1/accounts/" + bobAcct + "/balance").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/transactions/withdraw").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"transactionId\":\"IDOR000001\",\"sourceAccount\":\"" + bobAcct + "\",\"amount\":10,\"channel\":\"ATM\"}"))
                .andExpect(status().isForbidden());
        assertEquals(0, balance(bobAcct).compareTo(new BigDecimal("1000.00")));
        assertEquals(0, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = 'IDOR000001'"));
    }

    @Test
    void customerCannotUseReportsOrStaffEndpoints() throws Exception {
        String token = login(aliceUser, PASSWORD);
        mvc.perform(get("/api/v1/reports/summary").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerNumber\":\"CUST100001\",\"accountType\":\"SAVINGS\"}")).andExpect(status().isForbidden());
    }

    @Test
    void transferViaApi_isIdempotent_andReplayIsFlagged() throws Exception {
        String token = login(aliceUser, PASSWORD);
        String body = "{\"transactionId\":\"APITRF0001\",\"sourceAccount\":\"" + aliceAcct + "\",\"destinationAccount\":\"" + bobAcct
                + "\",\"amount\":250.00,\"channel\":\"MOBILE_BANKING\"}";
        MvcResult first = mvc.perform(post("/api/v1/transactions/transfer").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        assertNull(first.getResponse().getHeader("Idempotent-Replay"));
        MvcResult second = mvc.perform(post("/api/v1/transactions/transfer").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        assertEquals("true", second.getResponse().getHeader("Idempotent-Replay"));
        assertEquals(0, balance(aliceAcct).compareTo(new BigDecimal("750.00")));
        assertEquals(0, balance(bobAcct).compareTo(new BigDecimal("1250.00")));
    }

    @Test
    void insufficientBalance_returnsUniformErrorBody_withTransactionId() throws Exception {
        String token = login(aliceUser, PASSWORD);
        MvcResult r = mvc.perform(post("/api/v1/transactions/withdraw").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"transactionId\":\"APIWD00001\",\"sourceAccount\":\"" + aliceAcct + "\",\"amount\":99999,\"channel\":\"ATM\"}"))
                .andExpect(status().isUnprocessableEntity()).andReturn();
        JsonNode err = mapper.readTree(r.getResponse().getContentAsString());
        assertEquals("INSUFFICIENT_BALANCE", err.get("code").asText());
        assertEquals("APIWD00001", err.get("transactionId").asText());
        assertEquals("REJECTED", err.get("transactionStatus").asText());
        assertNotNull(err.get("correlationId"));
        assertFalse(r.getResponse().getContentAsString().contains("Exception"));
    }

    @Test
    void invalidAmountViaApi_isRejectedAndRecorded() throws Exception {
        String token = login(staffUser, PASSWORD);
        mvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", "APIBAD0001").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"destinationAccount\":\"" + aliceAcct + "\",\"amount\":-5,\"channel\":\"BRANCH\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(1, count("SELECT COUNT(*) FROM bank_transaction WHERE transaction_id = 'APIBAD0001' AND status = 'REJECTED'"));
    }

    @Test
    void unknownJsonFieldsAreRejected_massAssignment() throws Exception {
        String token = login(aliceUser, PASSWORD);
        mvc.perform(post("/api/v1/transactions/deposit").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"transactionId\":\"MASS000001\",\"destinationAccount\":\"" + aliceAcct + "\",\"amount\":1,\"channel\":\"ATM\",\"balance\":1000000}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void securityHeadersArePresent() throws Exception {
        var res = mvc.perform(get("/")).andReturn().getResponse();
        assertNotNull(res.getHeader("Content-Security-Policy"));
        assertEquals("DENY", res.getHeader("X-Frame-Options"));
        assertEquals("nosniff", res.getHeader("X-Content-Type-Options"));
    }
}
