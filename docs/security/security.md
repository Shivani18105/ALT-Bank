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
| Error handling | one error shape; no stack traces/SQL/internal ids; unexpected errors → generic 500 + correlation id | `GlobalExceptionHandler` |
| Exception hygiene | database exception messages can contain row data (PostgreSQL prints "Failing row contains (...)"), so **raw exception messages and stack traces are never logged or persisted**: only class names, SQLSTATE and up to 5 ALT Bank stack frames (`failed_transaction.technical_detail`, `OutcomeLogger`, `GlobalExceptionHandler`) | `ExceptionSanitizer` (unit-tested; `RollbackIT` provokes a real check violation) |
| Logging | masked account numbers (`ALT******1234`), no credentials/tokens; correlation id sanitised against log injection; no duplicate JSON keys; business audit in DB, not only logs | `AccountMasker`, `CorrelationIdFilter`, `OutcomeLogger` |
| Duplicate-request audit | replays and ID re-use with another payload are recorded in `transaction_audit` (`DUPLICATE_REPLAY` / `DUPLICATE_CONFLICT`) | `TransactionProcessor` |
| Audit integrity | append-only trigger on `transaction_audit`; auditors have read-only API access | V4 migration |
| Actuator | only `/actuator/health` public (no details); metrics/prometheus require ADMIN | `SecurityConfig` |
| Containers | non-root runtime user; Postgres published on 127.0.0.1 only | Dockerfile, compose |
| Dependency hygiene | versions managed by Spring Boot BOM; recommend `mvn org.owasp:dependency-check-maven:check` in CI (not run here) | – |

## Demo-user endpoint (development only)
`GET /api/v1/system/demo-users` returns the seeded demo logins **including passwords, without authentication**, so the
UI can offer one-click sign-in. It exists only when `altbank.demo.enabled=true`:
* `application.yml` and the `prod` profile: `false` (endpoint not registered, 404);
* the `dev` profile and the default `docker compose` setup (`SPRING_PROFILES_ACTIVE=dev` in `.env.example`): `true`;
* a second guard refuses to start the application if `prod` is active and the flag is `true`;
* every start with the endpoint enabled logs a WARN line ("DEMO MODE ...");
* the demo users come from `database/seed/V100__demo_seed.sql`, which Flyway loads in the `dev` profile only.
Never run the `dev` profile or the demo seed on a shared or internet-facing system. Set `SPRING_PROFILES_ACTIVE=prod`
and a real `ALT_JWT_SECRET` for anything else.

## Test configuration
`application-test.yml` (a fixed test JWT secret, relaxed rate limits) lives in `backend/src/test/resources`, so it is not
packaged into the application jar. `.env` is never part of the submission; `.env.example` holds placeholders only.

## Database security recommendations (not enforced by the application)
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
No MFA, no refresh/revocation list (stateless JWT lives until expiry; a disabled or locked user keeps a valid token for up to 30 minutes and the role is read from the token), the rate limiter keys on the remote address (behind a reverse proxy configure the forwarded-header handling or all clients share one bucket), in-memory rate limiter (per node), no WAF/TLS termination inside the app, no field-level encryption of data at rest, no formal penetration test.
