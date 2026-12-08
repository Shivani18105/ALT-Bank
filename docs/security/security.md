# ALT Bank — Security

*Scope statement: these are controls implemented in this codebase. Nothing here is "bank-grade" certified; the automated security tests listed were written but must be executed by you (`mvn verify`).*

| Topic | Implementation | Where |
|---|---|---|
| Authentication | username/password → short-lived HS256 JWT (30 min, issuer-checked); BCrypt(12); same error for unknown user / wrong password / locked; dummy hash check to equalise timing | `AuthService`, `JwtService` |
| Brute force | 5 failures ⇒ 15 min lock (atomic SQL counter); per-IP login limit 10/min; per-user money-movement limit 120/min | `UserRepository`, `RateLimitFilter` |
| Authorization (RBAC) | roles CUSTOMER, BANK_EMPLOYEE, ADMIN, AUDITOR; URL rules in `SecurityConfig`; deny-by-default (`anyRequest().denyAll()`) | `SecurityConfig` |
| IDOR / BOLA | object-level checks per request: customers can operate only on their own source/deposit accounts and read only own accounts/transactions; foreign accounts look like "not found"; client-supplied ids are never trusted | `AccessPolicy` |
| Password storage | BCrypt only; never logged, never returned (`toString()` of request DTOs masks it); policy 12–72 chars, mixed case + digit for new customers | `CustomerService`, DTOs |
| Secrets | DB credentials and `ALT_JWT_SECRET` only from environment; app refuses secret < 32 bytes; `.env` is git-ignored, `.env.example` provided | `application.yml`, `JwtService` |
| Input validation | Bean Validation on every DTO (patterns for IDs/accounts), BigDecimal amounts, **unknown JSON fields rejected** (mass assignment), path variables validated | DTOs, `application.yml` |
| SQL injection | JDBC with bind parameters everywhere; report SQL is static files; no string concatenation of user input | repositories |
| CSRF | disabled **because** the API is stateless bearer-token (no cookies/session); the UI keeps the token in `sessionStorage` and sends it explicitly | `SecurityConfig` |
| XSS | UI writes all dynamic data with `textContent` (no `innerHTML`), CSP `script-src 'self'` | `app.js`, CSP |
| CORS | closed by default; only origins listed in `ALT_CORS_ALLOWED_ORIGINS`; no credentials | `SecurityConfig` |
| Headers | CSP, X-Frame-Options DENY, nosniff, no-referrer, `Cache-Control: no-store` on secured responses (Spring Security defaults + config) | `SecurityConfig` |
| Error handling | one error shape; no stack traces/SQL/internal ids; unexpected errors → generic 500 + correlation id; stack trace only in server logs | `GlobalExceptionHandler` |
| Logging | masked account numbers (`ALT******1234`), no credentials/tokens; correlation id sanitised against log injection; business audit in DB, not only logs | `AccountMasker`, `CorrelationIdFilter` |
| Audit integrity | append-only trigger on `transaction_audit`; auditors have read-only API access | V4 migration |
| Actuator | only `/actuator/health` public (no details); metrics/prometheus require ADMIN | `SecurityConfig` |
| Containers | non-root runtime user; Postgres published on 127.0.0.1 only | Dockerfile, compose |
| Dependency hygiene | versions managed by Spring Boot BOM; recommend `mvn org.owasp:dependency-check-maven:check` in CI (not run here) | – |

## Database security recommendations (not enforced by the scaffold)
Use separate DB roles in production: a migration role (DDL), an application role (DML only, no `TRIGGER`/`TRUNCATE`), and a read-only reporting role; enable TLS (`sslmode=verify-full`); restrict `pg_hba.conf`; rotate passwords/JWT secret.

## Threat model (short)
| Threat | Impact | Mitigation |
|---|---|---|
| Unauthorized transfer | theft | JWT + RBAC + ownership check on the *source* account; rate limit; audit |
| Duplicate transfer / replay | double debit | unique `transaction_id` + `ON CONFLICT` gate; replay returns stored outcome; same ID with other payload ⇒ 409 |
| Concurrent withdrawal (race) | overdraft | `FOR UPDATE` + guarded UPDATE + `CHECK(balance>=0)`; tested |
| SQL injection | data loss/leak | bind parameters only |
| Credential theft / token theft | account takeover | BCrypt, lockout, short TTL, CSP/XSS defences, TLS required in deployment (terminate TLS at a proxy) |
| IDOR | data leak/unauthorized debit | object-level `AccessPolicy`, 404 for foreign resources |
| Replay of a stolen request | repeated effect | idempotency makes repeats no-ops; TLS; short-lived tokens |
| Brute force / credential stuffing | takeover | lockout + rate limits + generic errors |
| Data leakage via errors/logs | privacy | uniform errors, masking, no secrets in logs |
| Privilege escalation | admin abuse | role in signed token, deny-by-default routes, no role field accepted from clients (unknown fields rejected) |
| Transaction-ID squatting | block victim's future tx | unauthorized attempts not persisted; replay requires same requester + payload |
| Audit tampering | repudiation | append-only trigger; restrict DB privileges |

## Not covered / limitations
No MFA, no refresh/revocation list (stateless JWT lives until expiry), in-memory rate limiter (per node), no WAF/TLS termination inside the app, no field-level encryption of data at rest, no formal penetration test.
