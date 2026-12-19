# ALT Bank — Multi-Threaded Banking Transaction Processing System

A modular-monolith Spring Boot 3 / Java 17 / PostgreSQL 16 transaction engine for **ALT Bank**: deposits, withdrawals and
transfers from ATM, Internet, Mobile and Branch channels, processed concurrently on a **bounded worker pool**, with
**pessimistic row locking**, **database-enforced idempotency**, an **immutable audit trail**, structured JSON logging,
JWT security with role-based access, Prometheus metrics, a 50,000-transaction benchmark tool and a small web UI.

## Verification status

The corrected application was verified locally on Windows 11 with Java 23.0.2 (project targets Java 17), Maven, Docker Desktop and PostgreSQL 16.

| Evidence | Where / when | Result |
|---|---|---|
| Corrected application: Maven verification (`mvn -f backend/pom.xml verify`) | Author's machine, 2026-12-14 | **BUILD SUCCESS** — 33 unit + 63 integration tests; 0 failures, 0 errors, 0 skipped |
| Docker Compose deployment | Clean extraction of submission ZIP, 2026-12-14 | Image built; PostgreSQL and API started; migrations and demo seed completed |
| Setup smoke test | Clean extraction of submission ZIP, isolated ports, 2026-12-14 | Health UP; UI and Swagger HTTP 200; demo login succeeded and returned two accounts |
| Mandatory concurrency and idempotency tests | Full Maven verification, 2026-12-14 | Tests cover concurrent withdrawals, duplicate transaction IDs, transfers, balance reconciliation and audit behaviour |
| Five SQL reports | Local PostgreSQL 16, 2026-12-12 | All five report queries executed successfully |
| EXPLAIN ANALYZE | Local PostgreSQL 16, 2026-12-12 | Seven query plans captured in `docs/database/explain-output.txt`; analysis documented in `docs/database/explain-analysis.md` |
| Corrected code: 50,000-transaction benchmark | Windows 11 host, 12 logical CPUs, Java 23.0.2, PostgreSQL 16.16; 2026-12-14 | All four worker configurations completed; invariant checks passed. Results are in `docs/performance/corrected-run-20261214/` |
| Structured JSON logging | Corrected build, PostgreSQL 16 Testcontainers; 2026-12-14 | `StructuredLogIT` passed; four emitted records copied to `docs/sample-logs/sample-structured-logs.jsonl` |

The benchmark measures the transaction engine through its bounded worker pool, not the complete HTTP/JWT request path. See the performance report for methodology, results and limitations.

## Contents
1. [Features](#features) · 2. [Architecture](#architecture) · 3. [Technology](#technology-stack) · 4. [Quick start](#quick-start)
5. [Demo credentials](#demo-credentials-dev-profile-only) · 6. [Concurrency, locking, idempotency](#concurrency-locking-and-idempotency)
7. [API](#api) · 8. [Tests](#running-tests) · 9. [Performance test](#running-the-50000-transaction-performance-test)
10. [SQL reports & EXPLAIN](#sql-reports-and-explain-analyze) · 11. [Security](#security) · 12. [Mandatory vs additional](#mandatory-assignment-requirements-vs-additions)
13. [Limitations](#known-limitations) · 14. [Future work](#future-improvements)

## Features
- Deposit, withdrawal, account-to-account transfer; customers, accounts, balances (`NUMERIC(19,2)` / `BigDecimal`), account status, history.
- Outcomes **SUCCESS / REJECTED / FAILED** (REJECTED = the validation gate said no, FAILED = technical error), each with a stored reason, category, thread, duration and correlation id.
- Idempotency by `transactionId`: application check **and** `UNIQUE` constraint; race-safe (`INSERT … ON CONFLICT DO NOTHING`).
- Deterministic lock order (ascending account id) for transfers; guarded `UPDATE … WHERE balance >= ?`; `CHECK (balance >= 0)`.
- Append-only audit (`transaction_audit` trigger blocks UPDATE/DELETE) incl. every duplicate replay/conflict + `failed_transaction` investigation table.
- Five required SQL reports, EXPLAIN script, workload generator and 1/5/10/20-worker benchmark with invariant verification.

## Architecture
```
Client/UI ─► Security (JWT, rate limit, headers) ─► Controller ─► Service (authz, idempotency-key)
          ─► TransactionExecutionService ─► BoundedWorkerPool (N threads, bounded queue)
          ─► TransactionProcessor (1 DB tx per request) ─► JDBC repositories ─► PostgreSQL (HikariCP)
Cross-cutting: SLF4J/Logback JSON logs + MDC, Micrometer metrics, global exception handler, audit tables
```
Diagrams: [`docs/architecture/architecture.md`](docs/architecture/architecture.md), [`docs/er-diagram/er-diagram.md`](docs/er-diagram/er-diagram.md).
Design note (transaction boundaries, locking, idempotency, indexes): [`docs/design/design-note.md`](docs/design/design-note.md).
Security: [`docs/security/security.md`](docs/security/security.md). Requirement traceability: [`docs/requirements-traceability.md`](docs/requirements-traceability.md).

## Technology stack
| Area | Choice | Why |
|---|---|---|
| Language/build | Java 17+, Maven | assignment-mandatory |
| Framework | Spring Boot 3.3 (web, security, validation, actuator) | mature, testable |
| Data access | **Spring JDBC (`JdbcTemplate`)**, not JPA | assignment allows JDBC; explicit `FOR UPDATE`, guarded `UPDATE`, `ON CONFLICT` are first-class and visible |
| DB | PostgreSQL 16 + Flyway | row locks, partial/covering indexes, `ON CONFLICT`, EXPLAIN; versioned migrations |
| Logging | SLF4J + Logback + logstash-logback-encoder | JSON events, MDC fields |
| Security | Spring Security, JWT (jjwt), BCrypt | stateless API |
| Observability | Micrometer + Prometheus, Actuator | |
| API docs | springdoc OpenAPI (dev profile) | |
| Tests | JUnit 5, Mockito (via starter), Testcontainers (PostgreSQL) | real DB for concurrency |
| UI | Dependency-free static HTML/CSS/JS served by Spring Boot | no build step, single origin, strict CSP |

## Quick start
Prerequisites: Docker + Docker Compose (for the stack), or JDK 17+, Maven 3.9+ and a local PostgreSQL.

```bash
cp .env.example .env            # then edit: DATABASE_PASSWORD and ALT_JWT_SECRET (openssl rand -base64 48)
docker compose up --build       # postgres + API + UI, profile "dev" (demo data)
```
- UI: http://localhost:8080/  ·  Swagger UI (dev): http://localhost:8080/swagger-ui.html  ·  health: `/actuator/health`
- Demo flow in a terminal: `scripts/demo.sh` (needs `curl`, `jq`).

Without Docker:
```bash
export DATABASE_URL=jdbc:postgresql://localhost:5432/altbank DATABASE_USERNAME=altbank DATABASE_PASSWORD=... ALT_JWT_SECRET=...
export SPRING_PROFILES_ACTIVE=dev
mvn -f backend/pom.xml spring-boot:run
```
Flyway runs on startup (`database/migrations`, plus `database/seed` in the dev profile only).

### Environment variables
| Variable | Meaning |
|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | JDBC connection (required) |
| `ALT_JWT_SECRET` | HMAC secret, **≥ 32 bytes**, required; the app refuses to start otherwise |
| `SPRING_PROFILES_ACTIVE` | `dev` (seed + Swagger), `prod`, `test`, `perf` |
| `ALT_WORKER_POOL_SIZE` (10) | API worker threads; keep ≤ `HIKARI_MAX_POOL_SIZE` |
| `HIKARI_MAX_POOL_SIZE` (20) | DB connections |
| `ALT_CORS_ALLOWED_ORIGINS` | comma-separated origins; empty = same-origin only |

### Database migration
Flyway versions: `V1` customer/user · `V2` account · `V3` transaction · `V4` audit + failed · `V5` indexes · `V100` demo seed (dev only).
Reporting SQL lives in `database/reports/` and is the single source used by both the API and psql.

## Demo credentials (dev profile only)
Seeded by `database/seed/V100__demo_seed.sql`; synthetic data; **never use these outside local development** (the `prod` profile does not load them).

| Username | Password | Role | Notes |
|---|---|---|---|
| `admin` | `Admin@AltBank1` | ADMIN | everything, reports, account admin |
| `employee` | `Employee@AltBank1` | BANK_EMPLOYEE | any account, create customers/accounts |
| `auditor` | `Auditor@AltBank1` | AUDITOR | read-only transactions, audit trail, reports |
| `alice` | `Alice@AltBank1` | CUSTOMER | `ALT1000000001` (₹10,000 – concurrency demo), `ALT1000000002` (₹50,000) |
| `bob` | `Bob@AltBank1` | CUSTOMER | `ALT1000000003` (₹25,000), `ALT1000000004` (**INACTIVE**, ₹5,000) |
| `carol` | `Carol@AltBank1` | CUSTOMER | `ALT1000000005` (₹1,00,000), `ALT1000000006` (₹2,500) |

## Concurrency, locking and idempotency
- **One database transaction per request** (`TransactionProcessor`): claim ID → validate → lock → apply → final status + audit → commit. `SUCCESS` is returned only after commit.
- **Pessimistic locking**: `SELECT … FOR UPDATE` on the account row(s); the balance check and the `UPDATE` happen while the lock is held, so no lost update and no overdraft. Transfers lock **lower account id first**, then higher → no circular wait.
- **Defence in depth**: guarded `UPDATE … WHERE balance >= ?` (must affect exactly 1 row) and `CHECK (balance >= 0)`.
- **Idempotency**: `INSERT … ON CONFLICT (transaction_id) DO NOTHING` is the gate. Two simultaneous duplicates: the second blocks on the unique index until the first commits, then gets no row back and returns the stored outcome (header `Idempotent-Replay: true`). Same ID with a different payload/requester → `409 DUPLICATE_TRANSACTION`. Replays and conflicts are written to the audit trail (`DUPLICATE_REPLAY` / `DUPLICATE_CONFLICT`) without touching balances.
- **Bounded concurrency**: `BoundedWorkerPool` (fixed threads + bounded queue; API rejects with 503 when full). Pool size ≤ Hikari size because every in-flight transaction holds one connection.
- **Retries**: deadlock/lock-timeout victims are retried at most 3 times (metric `transaction.retries`); any other error rolls back and is recorded as `FAILED / PROCESSING_ERROR` in a fresh small transaction. Exception text is never logged or persisted (only class names, SQLSTATE and our own stack frames), because database messages can contain row data.
- Details and trade-offs: [`docs/design/design-note.md`](docs/design/design-note.md).

### Status taxonomy
| Status | Meaning | Examples |
|---|---|---|
| `SUCCESS` | committed, money moved | – |
| `REJECTED` | the validation gate said no; no money moved | invalid/zero/negative/over-precise amount, unknown account, inactive account, same-account transfer, currency mismatch, **`INSUFFICIENT_BALANCE`** (still decided under the row lock) |
| `FAILED` | valid request that was attempted and rolled back by a technical error | `PROCESSING_ERROR` |

*Why insufficient balance is REJECTED:* the assignment says to "reject … insufficient-balance transactions" and its validation gate produces rejections. Earlier versions recorded it as FAILED; only the status value changed (same error code, HTTP 422, reason, no balance written). Old rows keep `FAILED`.

State machine: `RECEIVED → PROCESSING → SUCCESS | FAILED | REJECTED`, `RECEIVED → REJECTED | FAILED`; terminal states never change.
Unauthorized attempts (403) are logged but **not persisted** so an attacker cannot "burn" someone else's future transaction IDs.

## API
Base `/api/v1`. Full schema in Swagger UI (dev). `Authorization: Bearer <token>` everywhere except login.

| Method & path | Roles | Purpose |
|---|---|---|
| `POST /auth/login` | public (rate-limited) | username/password → JWT |
| `POST /customers`, `POST /accounts`, `PATCH /accounts/{no}/status` | BANK_EMPLOYEE, ADMIN | onboarding / status |
| `GET /accounts/mine`, `GET /accounts/{no}`, `/balance`, `/transactions?page&size` | owner; staff/auditor any | accounts & history |
| `POST /transactions/deposit | withdraw | transfer` | CUSTOMER (own source), BANK_EMPLOYEE, ADMIN | money movement |
| `GET /transactions/{id}` | involved customer; staff/auditor | status |
| `GET /transactions/{id}/audit` | AUDITOR, ADMIN | immutable status trail |
| `GET /reports/{summary,top-accounts,failed-transactions,daily-volume,busy-accounts,recent-failures}`, `/reports/customers/{no}/history` | ADMIN, AUDITOR | the 5 required reports + dashboard |

**`transactionId` is the idempotency key.** The optional `Idempotency-Key` header is an alias: if only one is sent it is used; if both are sent they must match (else 400). Example:
```bash
TOKEN=$(curl -s localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' -d '{"username":"alice","password":"Alice@AltBank1"}' | jq -r .accessToken)
curl -i localhost:8080/api/v1/transactions/transfer -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN100234","sourceAccount":"ALT1000000001","destinationAccount":"ALT1000000003","amount":2500.00,"channel":"MOBILE_BANKING"}'
```
Errors use one shape: `{timestamp,status,code,message,path,transactionId?,transactionStatus?,correlationId}`. Send/receive `X-Correlation-Id`.

## Running tests
```bash
mvn -f backend/pom.xml test        # unit tests (no Docker)
mvn -f backend/pom.xml verify      # + integration & concurrency tests (needs Docker for Testcontainers)
```
| Test | What it proves |
|---|---|
| `ConcurrencyIT.mandatoryScenario_*` (25 repetitions + via worker pool) | ₹10,000 with concurrent ₹7,000 / ₹5,000 withdrawals: exactly one succeeds, the other is REJECTED, final 3,000 or 5,000, never negative |
| `ForcedOrderingIT` (both orders) | the first request parks while holding the row lock; the test waits until PostgreSQL reports the second one blocked on it; then it proves the winner/loser and the final balance for **7,000 first** and **5,000 first** deterministically |
| `manyConcurrentWithdrawals_neverOverdraw` | 200×₹100 vs ₹10,000 → exactly 100 succeed, balance 0 |
| `duplicateTransactionIds_haveFinancialImpactExactlyOnce`, `sequentialDuplicate…` | 20 concurrent identical IDs → one effect, one row, 19 replays each audited; different payload → 409 + conflict audit, balance untouched |
| `concurrentTransfersOnSameAccount_conserveTotal`, `oppositeDirectionTransfers_doNotDeadlock`, `mixedDepositsAndWithdrawals_reconcile` | conservation; no deadlock proven by **two** detectors: the retry counter (a deadlock victim would be retried and still "succeed") and PostgreSQL's own deadlock counter read after its lazy statistics flush |
| `RetryIT` | injected lock conflict inside the DB transaction: 2 transient failures then success = one financial effect; persistent conflict = exactly 3 attempts then `FAILED`, nothing moved |
| `RollbackIT` | crash after debit / after credit, in transfer, withdrawal and deposit → everything rolled back, `FAILED` recorded; a real check violation proves no row data reaches `technical_detail` |
| `ReportsIT` | the five shipped report queries on a fixture with hand-computed results (UTC day edge, exclusive bound, strict `> N`, same-customer transfer listed once, paging) |
| `BackpressureIT` | HTTP: full queue → immediate 503 `SERVICE_BUSY`, no row left; request timeout → 500, work still completes once, retry returns `Idempotent-Replay` |
| `StructuredLogIT` | real `LogstashEncoder` output is strict JSON (no duplicate keys), has the required fields, accounts masked; writes the log samples |
| `ApiSecurityIT` | 401/403/404 rules, IDOR, lockout, replay header, error model, mass-assignment, headers |
| unit tests | state machine, money rules, validator, JWT, rate limiter, masking, worker pool incl. shutdown race, exception sanitizer, workload generator |

## Running the 50,000-transaction performance test

The benchmark uses a separate PostgreSQL database named `altbank_perf`. It resets transaction tables in this database before each worker configuration. It does not use the normal application database.

### Run the benchmark

```bash
docker compose up -d postgres
mvn -f backend/pom.xml -DskipTests package
scripts/run-perf.sh
```

By default, the script processes 50,000 requests with 1, 5, 10 and 20 workers.

Optional environment variables:
- `PERF_TRANSACTIONS`: number of transactions.
- `PERF_WORKERS`: comma-separated worker counts.

### Benchmark results — local machine

Environment: Windows 11, Java 23.0.2, 12 logical CPUs, Docker Desktop and PostgreSQL 16.16.  
Workload: 50,000 requests per worker configuration.

| Workers | Execution time (s) | Throughput (TPS) | Speed-up | Success | Rejected | Failed | Replays |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 836.77 | 60 | 1.00x | 44,841 | 4,909 | 0 | 250 |
| 5 | 202.93 | 246 | 4.12x | 44,846 | 4,904 | 0 | 250 |
| 10 | 128.27 | 390 | 6.52x | 44,840 | 4,910 | 0 | 250 |
| 20 | 91.55 | 546 | 9.14x | 44,828 | 4,922 | 0 | 250 |

### Observations

- Increasing the worker count improved throughput from 60 TPS with one worker to 546 TPS with twenty workers.
- The 20-worker configuration achieved a 9.14x speed-up compared with the single-worker configuration.
- No technical transaction failures were recorded in these runs.
- Success and rejection counts vary slightly because concurrent transaction scheduling affects which requests succeed or are rejected.
- Average and P95 latency increased with worker count, indicating additional contention under higher concurrency.
- Database monitoring showed row-lock, LWLock and WAL synchronization activity at higher concurrency.

### Data integrity verification

All four benchmark runs passed the post-run invariant checks:

- No account had a negative balance.
- Account balances reconciled with transaction records.
- Each distinct transaction ID had only one financial effect.
- Every transaction had an audit record.
- Rejected and failed transactions had recorded explanations.

No database deadlocks were observed in the benchmark results.

### Benchmark scope and output

The benchmark invokes the transaction engine directly through the bounded worker pool. It does not measure the complete HTTP, JWT authentication or rate-limiting path.

Detailed results, latency measurements, database wait-event samples and methodology are available in:

- `docs/performance/corrected-run-20261214/performance-results.md`
- `docs/performance/corrected-run-20261214/performance-results.json`
- `docs/performance/performance-report.md` — performance analysis.

## SQL reports and EXPLAIN ANALYZE
`database/reports/report1…5_*.sql` (+ `summary.sql`, `recent_failures.sql`, `safe_monetary_updates.sql`): the single source used by the API, `ReportsIT` and psql.
`scripts/run-explain.sh` runs `VACUUM (ANALYZE)` and captures `EXPLAIN (ANALYZE, BUFFERS)` of those exact files (plus the engine's two hot-path queries) into `docs/database/explain-output.txt`; the analysis is in [`docs/database/explain-analysis.md`](docs/database/explain-analysis.md). `scripts/report3-index-experiment.sh` is the evidence for keeping `ix_txn_success_processed` (2-23x faster for date-windowed Report 3, ~1 µs/row write cost).

## Security
JWT (HS256, 30 min), BCrypt(12), lockout after 5 failed logins (15 min), per-IP login and per-user transaction rate limits, object-level authorization (IDOR), strict JSON (unknown fields rejected), CSP/X-Frame-Options/nosniff/no-store headers, closed CORS by default, parameterised SQL only, masked account numbers in logs, no stack traces to clients, secrets only from environment, Actuator restricted. Full list, threat model and *what is not claimed*: [`docs/security/security.md`](docs/security/security.md).

## Mandatory assignment requirements vs additions
**Mandatory (from the PDFs):** Java 17+/Maven; PostgreSQL; JDBC; bounded thread pool; deposit/withdraw/transfer; validation gate; unique transaction ID + idempotency (app + DB); SUCCESS/FAILED/REJECTED with reasons; DB transactions; pessimistic locking with deterministic order; SLF4J+Logback structured logs; custom exceptions; normalized DDL (PK/FK/CHECK/UNIQUE) + justified indexes; 5 reports; ≥3 EXPLAIN analyses; 50,000-transaction run with 1/5/10/20 workers; unit + concurrency integration tests; sample logs; architecture + ER diagrams; README; design note.
**Additional:** JWT/RBAC, rate limiting, lockout, Flyway, Testcontainers, Docker, Micrometer/Prometheus, OpenAPI, web UI, immutable-audit trigger, invariant checker in the benchmark.
Checklist with status: [`docs/requirements-traceability.md`](docs/requirements-traceability.md).

## Known limitations

- A technical failure is recorded under its `transactionId` and replayed for that ID. The client must send a new transaction ID to retry the operation. This is a documented design trade-off.
- Rate limiting is per node (in memory) and keyed on the remote address; JWTs are not revocable before expiry (30 minutes, role read from the token). No refresh tokens or MFA are implemented.
- The unauthenticated demo-user endpoint exists only with `altbank.demo.enabled=true` (dev profile / default Docker Compose), refuses to start with `prod`, and logs a WARN. Development only.
- Single currency (INR); no fees, daily limits or double-entry ledger. Account numbers are shown in full to authorized API users; only logs are masked.
- `transaction_audit` is append-only against UPDATE/DELETE through a trigger, which a database owner can disable and which does not block TRUNCATE.
- `duration_ms` stored in the database is measured inside the transaction (before commit); API, log, metrics and benchmark durations are end-to-end.
- Sample logs in `docs/sample-logs` were captured from the earlier build and corrected mechanically. Their provenance is documented in the folder README. Run `scripts/refresh-sample-logs.sh` to regenerate them from the corrected application.

## Future improvements
Double-entry ledger, outbox/events, read replicas for reports, partitioning `bank_transaction` by month, refresh tokens + MFA, distributed rate limiting, HSM/KMS-managed keys, per-account daily limits, `SKIP LOCKED` queue ingestion.

## Final verification record

The following verification activities have been completed locally:

1. **Maven verification:** `mvn -f backend/pom.xml verify` — BUILD SUCCESS, 33 unit + 63 integration tests, 0 failures, 0 errors, 0 skipped (2026-12-14).
2. **Docker deployment:** Application and PostgreSQL containers started successfully.
3. **API smoke testing:** Login, deposit, withdrawal and transfer workflows tested.
4. **Performance benchmark:** 50,000 transactions executed with 1, 5, 10 and 20 workers. All invariant checks passed.
5. **SQL reports:** All five report queries executed successfully.
6. **Query analysis:** Seven EXPLAIN ANALYZE plans captured and documented.
7. **Project documentation:** Architecture, ER diagram, design note and requirement traceability reviewed.

The submission ZIP was freshly extracted and built from the README's Docker setup path. The stack's health, UI, Swagger, and demo login were checked on isolated local ports. The full corrected Maven suite, benchmark, and sample log capture also passed.
