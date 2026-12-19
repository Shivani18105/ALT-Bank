# CHANGELOG

## Revision 2 - corrections after the technical audit (2026-12-11)

Scope: fix the audit findings without changing the assignment scope, the architecture, the public API paths, the schema (no migration was
needed) or any existing feature. **One deliberate behaviour change** is listed first because it is visible to API clients.

### Behaviour change (explained before made)
| Change | Why | Impact |
|---|---|---|
| **Insufficient balance is now `REJECTED` (was `FAILED`).** `InsufficientBalanceException.outcomeStatus()` | The assignment says to "reject ... insufficient-balance transactions" and its validation gate produces REJECTED; FAILED is for technical failure. The old choice mixed business "no" answers with technical failures in the Failed column and in report 2. | Same error code `INSUFFICIENT_BALANCE`, same HTTP 422, same reason text, nothing written to balances. Only `status` / `transactionStatus` changes `FAILED` -> `REJECTED`. The UI already styles REJECTED. Existing rows keep `FAILED`; reports group by status+category so both show correctly. Tests, README, design note updated. |

### A. README and documentation
- README: removed the false "nothing was executed / pending templates" banner; new "Verification status" table says exactly what was run, where, with what result, and what was NOT run; rewrote status taxonomy, tests table, performance and SQL sections, limitations, "Verify it yourself"; documented the demo endpoint as development-only.
- Deleted both `RESULTS_PENDING.md` files and the stale `performance/results/latest.md`; the author's run is kept as a labelled baseline (`docs/performance/baseline-pre-correction-20261207/`).
- `RUN_GUIDE.md`, `docs/security/security.md`, `docs/design/design-note.md`, `docs/requirements-traceability.md` aligned with the code; new `docs/verification/`, `docs/CHANGED_FILES.md`, `docs/final-compliance-report.md`.

### B. Submission hygiene
- One project root. Removed: nested duplicate `alt-bank/alt-bank/`, `.github/modernize/`, `backend/target/`, brace-named empty directories, and the real `.env` (placeholders stay in `.env.example`).
- `application-test.yml` (test JWT secret) moved from `src/main/resources` to `src/test/resources` so it is no longer packaged into the application jar.
- Original ZIP preserved as `backup/finalaltbankzip.ORIGINAL.zip`.

### C. Structured logging
- Removed the duplicate JSON keys (`transactionId`, `operation` were emitted from the MDC *and* as explicit arguments): logging moved into `transaction/OutcomeLogger`, which passes only the extra fields. Mandatory fields, correlation id and account masking are unchanged.
- New `logging/ExceptionSanitizer`: logs and `failed_transaction.technical_detail` receive only class names, SQLSTATE and up to 5 ALT Bank stack frames, never exception messages or raw stack traces (PostgreSQL messages contain row data). Applied in `TransactionProcessor`, `OutcomeLogger`, `GlobalExceptionHandler`.
- Duplicate conflicts (409) are now also logged by the processor at WARN with the transaction id, correlation id and masked accounts (before, only the HTTP error handler logged them, without those fields).
- Sample logs corrected mechanically (provenance in `docs/sample-logs/README.md`); `scripts/validate-sample-logs.sh` proves the old file was invalid and the new one valid; new `StructuredLogIT` + `scripts/refresh-sample-logs.sh` regenerate them from the real encoder.
- Business audit remains separate from logs (tables vs log lines).

### D. Performance benchmark
1. Latency is **end-to-end, measured after the commit** (`TransactionProcessor.process` -> `TransactionResult.withDurationMs`). Stored `duration_ms` stays in-transaction (documented).
2. New `performance/PerfMonitor`: own JDBC connection, never a pooled one.
3. Fair pool: constant 32 (>= largest worker count); the runner aborts if the pool is smaller; `scripts/run-perf.sh` no longer inherits the API's pool size from `.env`.
4. Monitor talks to the maintenance database so its queries are not in the benchmark's commit statistics (fallback subtracts one commit per sample); 11 s settle pause so lazily published PostgreSQL statistics are complete.
5. Every generated report states the scope (engine called directly: no HTTP/JWT/rate limiting).
6-8. Seeded workload, identical for 1/5/10/20 workers, 50,000 requests: unchanged.
9. TPS unchanged (requests / wall-clock); latency now consistent with throughput (Little's law check in the report). Commit counter documented as protocol-level/informational.
10. **Executed:** 4 x 50,000 transactions with the corrected runner in the review sandbox (1 vCPU): invariants OK; results in `docs/performance/sandbox-verification-20261210/`. **Numbers for your hardware: PENDING** (`scripts/run-perf.sh`); nothing was invented or extrapolated.
- Refactor: `PerformanceRunner` split into runner + `PerfMonitor` + `PerfReportWriter`; `PerfResult.withObservedBottleneck(...)` replaces the 27-argument copy; business-rejection logging at ERROR-only in the `perf` profile.

### E. SQL and database
- `ReportsIT` (new) + `reports-fixture.sql`: all five shipped reports on known data with hand-computed results and edge cases. The same fixture was run through the shipped SQL in real PostgreSQL (`docs/verification/reports-fixture-psql.txt`) and through the real `ReportRepository`.
- EXPLAIN now uses the shipped SQL files via `scripts/run-explain.sh`, after `VACUUM (ANALYZE)`; the previous hand-written simplified file is gone. Two engine hot-path queries added. Output is UTF-8 (the old file was UTF-16).
- **Report 3 index `ix_txn_success_processed`: kept, with evidence.** The earlier "no benefit" capture had no `VACUUM`, so the index-only scan was impossible. Measured on vacuumed data over 91 days: 23x / 4.3x / 1.8x faster for 1 / 7 / 30-day windows, neutral for the full range, ~1 µs per row write cost (`docs/database/report3-index-experiment.txt`, `scripts/report3-index-experiment.sh`). No migration needed.
- **Report 5 rewritten** (`UNION` -> `UNION ALL` with explicit exclusion): the old plan sorted 60,939 wide rows with a 10.8 MB disk spill. Proven equivalent on real data (`EXCEPT ALL` both ways, 3 customers); -32 % at 10 accounts, -57 % at ~1,000 accounts, no difference for 2 accounts. `ReportRepository` binds 3 parameters instead of 4; the API path and response are unchanged.
- `ReportRepository` caches the SQL text.

### F. Concurrency and thread safety
- `ForcedOrderingIT` (new): deterministic proof for both orders (7,000 first / 5,000 first); the second request is shown blocked on the row lock by PostgreSQL itself before the first is released.
- Opposite-direction transfer test strengthened: two detectors (application retry counter `transaction.retries`, and PostgreSQL's deadlock counter after the statistics flush delay); a deadlock victim that was retried could previously pass unnoticed.
- `RetryIT` (new): transient conflicts then success (one financial effect), bounded at 3 attempts then FAILED, retried transfer conserves money.
- `BackpressureIT` (new): HTTP-level queue-full -> immediate 503 with no row left; timeout -> 500, work completes once, retry returns the stored outcome.
- `ProcessingHooks` gained `afterLock` and `afterCredit` (no-ops in production, documented test seam) and the shared test `ScriptedHooks`.
- Metric `transaction.retries` added. Concurrency controls untouched: bounded `ThreadPoolExecutor`, `SELECT ... FOR UPDATE`, guarded update, ascending lock order, transaction boundaries, `CHECK (balance >= 0)`.

### G. Transactions and idempotency
- Replays write a `DUPLICATE_REPLAY` audit row; ID re-use with another payload writes `DUPLICATE_CONFLICT` (separate small transaction) - the previous gap "replays leave no audit row". Neither touches balances or the stored outcome; the 409 behaviour is unchanged. Uses the existing `event_type` column: no migration.
- Deposit credit now verifies it affected exactly one row (as transfer already did).
- Technical-failure semantics deliberately unchanged (one ID, one recorded outcome; client retries with a new ID); rationale and the timeout-recovery path documented.
- Rollback now tested after debit and after credit in transfer, and in withdrawal and deposit (previously transfer only).

### H. Security and exception handling
- Sanitised exception handling (see C); custom exceptions, global handler, JWT, BCrypt, RBAC, ownership checks, rate limiting unchanged.
- `DemoInfoController`: documented as development-only; refuses to start under the `prod` profile when enabled; logs a WARN when enabled.
- Remaining limitations documented rather than hidden (JWT not revocable, rate limiter keyed on remote address, audit trigger does not block TRUNCATE).

### I. Java code quality
- `TransactionProcessor`: logging extracted to `OutcomeLogger`, sanitising to `ExceptionSanitizer`; retry loop, money movement and transaction boundaries unchanged. No new abstraction layers.
- `BoundedWorkerPool`: shutdown race fixed. Blocked producers are released with `ServiceBusyException`; a task is never left queued without a worker; tasks discarded by `shutdownNow` fail their futures. The new test fails 10/10 on the old class and passes on the new one.
- `PerformanceRunner` / `PerfResult` / `ReportRepository` / `ProcessingHooks`: see D, E, F.

### Verification summary
Executed for real: 37 engine tests on PostgreSQL 16 (37/37), 26 unit tests (26/26), the benchmark (4 x 50,000, invariants OK), SQL/EXPLAIN experiments, JSON/YAML/XML/shell syntax checks, `javac --release 17` of all changed main classes.
Not executed: Maven build of the full Spring Boot application, Spring-based integration tests, Docker Compose, UI, Swagger, Prometheus. See `docs/verification/README.md` and run `mvn -f backend/pom.xml verify` before submitting.

## Revision 1
Original submission (see `finalaltbankzip.ORIGINAL.zip`).

---
File lists: [`docs/CHANGED_FILES.md`](docs/CHANGED_FILES.md).
