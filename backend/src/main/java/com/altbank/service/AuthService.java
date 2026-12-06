package com.altbank.service;

import com.altbank.config.AltBankProperties;
import com.altbank.dto.LoginResponse;
import com.altbank.exception.AuthenticationFailedException;
import com.altbank.repository.CustomerRepository;
import com.altbank.repository.UserRepository;
import com.altbank.repository.UserRepository.UserRecord;
import com.altbank.security.AuthenticatedUser;
import com.altbank.security.JwtService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

import static net.logstash.logback.argument.StructuredArguments.kv;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final CustomerRepository customers;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AltBankProperties.Security securityProps;
    private final String dummyHash;

    public AuthService(UserRepository users, CustomerRepository customers, PasswordEncoder encoder, JwtService jwt,
                       AltBankProperties props) {
        this.users = users;
        this.customers = customers;
        this.encoder = encoder;
        this.jwt = jwt;
        this.securityProps = props.security();
        this.dummyHash = encoder.encode("timing-equalisation-only");
    }

    public LoginResponse login(String rawUsername, String password) {
        String username = rawUsername.trim().toLowerCase(Locale.ROOT);
        Optional<UserRecord> found = users.findByUsername(username);
        if (found.isEmpty()) {
            encoder.matches(password, dummyHash);      // same work as a real check: no timing-based user enumeration
            log.warn("login failed", kv("reason", "unknown_user"));
            throw new AuthenticationFailedException();
        }
        UserRecord user = found.get();
        boolean locked = user.lockedUntil() != null && user.lockedUntil().isAfter(Instant.now());
        boolean passwordOk = encoder.matches(password, user.passwordHash());
        if (locked || !user.enabled() || !passwordOk) {
            if (!locked) {
                users.recordFailedLogin(user.id(), securityProps.maxFailedLogins(), securityProps.lockMinutes());
            }
            log.warn("login failed", kv("user", username), kv("reason", locked ? "account_locked" : "bad_credentials"));
            throw new AuthenticationFailedException();
        }
        users.recordSuccessfulLogin(user.id());
        AuthenticatedUser principal = new AuthenticatedUser(user.id(), user.username(), user.role(), user.customerId());
        String customerNumber = user.customerId() == null ? null : customers.findNumberById(user.customerId()).orElse(null);
        log.info("login succeeded", kv("user", username), kv("role", user.role().name()));
        return new LoginResponse(jwt.issue(principal), "Bearer", jwt.ttlSeconds(), user.username(), user.role().name(), customerNumber);
    }
}
