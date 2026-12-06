package com.altbank.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DEMO ONLY: lists the seeded demo logins so the UI can offer one-click sign-in.
 * Exists only when altbank.demo.enabled=true (dev profile); never active in prod.
 */
@RestController
@RequestMapping("/api/v1/system")
@ConditionalOnProperty(name = "altbank.demo.enabled", havingValue = "true")
public class DemoInfoController {

    public record DemoUser(String username, String password, String role, String note) {}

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
