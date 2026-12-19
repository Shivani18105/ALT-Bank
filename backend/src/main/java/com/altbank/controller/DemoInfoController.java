package com.altbank.controller;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DEVELOPMENT / DEMO ONLY - NEVER ENABLE IN A REAL DEPLOYMENT.
 *
 * Lists the seeded demo logins (including their passwords) WITHOUT authentication so the UI can offer one-click
 * sign-in. The endpoint only exists when {@code altbank.demo.enabled=true} (set by the dev profile and the
 * default docker-compose setup); application.yml and the prod profile keep it {@code false}. As a second guard the
 * application refuses to start when the prod profile is active and the endpoint is enabled, and a WARN line is
 * logged on every start where it is on. See README "Demo accounts" and docs/security/security.md.
 */
@RestController
@RequestMapping("/api/v1/system")
@ConditionalOnProperty(name = "altbank.demo.enabled", havingValue = "true")
public class DemoInfoController {

    private static final Logger log = LoggerFactory.getLogger(DemoInfoController.class);

    public record DemoUser(String username, String password, String role, String note) {}

    private final Environment environment;

    public DemoInfoController(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    void guard() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("altbank.demo.enabled=true is not allowed with the prod profile "
                    + "(the demo-users endpoint publishes demo passwords without authentication)");
        }
        log.warn("DEMO MODE: unauthenticated GET /api/v1/system/demo-users is enabled and exposes demo passwords. "
                + "Development use only.");
    }

    @GetMapping("/demo-users")
    public List<DemoUser> demoUsers() {
        return List.of(
                new DemoUser("admin", "Admin@AltBank1", "ADMIN", "Full access, reports, account admin"),
                new DemoUser("employee", "Employee@AltBank1", "BANK_EMPLOYEE", "Branch operator, any account"),
                new DemoUser("auditor", "Auditor@AltBank1", "AUDITOR", "Read-only transactions, audit, reports"),
                new DemoUser("alice", "Alice@AltBank1", "CUSTOMER", "ALT1000000001 (Rs 10,000) and ALT1000000002"),
                new DemoUser("bob", "Bob@AltBank1", "CUSTOMER", "ALT1000000003; ALT1000000004 is INACTIVE"),
                new DemoUser("carol", "Carol@AltBank1", "CUSTOMER", "ALT1000000005, ALT1000000006"));
    }
}
