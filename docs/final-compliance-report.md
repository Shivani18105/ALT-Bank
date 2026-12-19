# Final Newgen requirement compliance report (revision 2)

Checked against both PDFs: *Multi-Threaded Banking Transaction Processing System* (assignment) and *Banking Transaction Processing System - candidate briefing*.
Nothing in the assignment was changed, removed or reinterpreted to make the project look compliant. Evidence codes: **A** = author's run of the original code (2026-12-07), **S** = review-sandbox evidence against corrected engine code (`docs/verification/`), **R** = corrected Spring application verification run on the author's machine (2026-12-14), **C** = compiled/type-checked only, **PENDING** = optional check not separately exercised.

| # | Requirement (source) | Status | Evidence |
|---|---|---|---|
| 1 | Java 17+, Maven/Gradle (assignment 9, briefing 13) | MET | `pom.xml` `java.version=17`; changed classes compile with `--release 17` (S) |
| 2 | PostgreSQL or MySQL; JDBC or JPA (9) | MET | PostgreSQL 16, Spring JDBC; migrations applied (A, S) |
| 3 | SLF4J + Logback/Log4j2; JUnit 5 (9) | MET | `logback-spring.xml`; full Maven run: 33 unit + 63 integration tests passed (R) |
| 4 | Maintain customers, accounts, balances, status, history (3) | MET | V1-V3, services, statement query (A) |
| 5 | Deposit, withdrawal, transfer; transfer = one atomic transaction (3, briefing 5) | MET | `TransactionProcessor`; rollback after debit/credit in all three operations (S) |
| 6 | Reject invalid account, invalid amount, inactive account, **insufficient balance** (3) | MET (corrected) | all four -> `REJECTED` with reason (S); insufficient balance was FAILED before |
| 7 | Record successful, failed and rejected transactions with an auditable reason (3) | MET | `bank_transaction`, `failed_transaction`, `transaction_audit`; plus duplicate replay/conflict audit (S) |
| 8 | Bounded thread pool; ExecutorService/futures (6.1) | MET | `BoundedWorkerPool` (bounded `ThreadPoolExecutor` + `CompletableFuture`), shutdown race fixed (S: fails on old, passes on new) |
| 9 | Simultaneous operations on one account cannot corrupt the balance (6.1) | MET | `SELECT ... FOR UPDATE` + guarded update + `CHECK`; 200-withdrawal and reconciliation tests (S) |
| 10 | **Mandatory scenario**: Rs 10,000, concurrent 7,000 and 5,000, both must not succeed (6.1, briefing 8) | MET | x25 repetitions, plus both forced orderings with PostgreSQL showing the lock wait (S) |
| 11 | Explicit transaction boundaries (6.2) | MET | `TransactionTemplate` per request; design note |
| 12 | Pessimistic/optimistic/atomic, documented (6.2) | MET | pessimistic + guarded update; design note section 3 |
| 13 | Deterministic lock order for transfers (6.2) | MET | ascending account id; 300 opposite-direction transfers, 0 retries, PostgreSQL deadlock counter unchanged (S) |
| 14 | Idempotency by application logic AND DB unique constraint, with automated test (6.3) | MET | `ON CONFLICT`, `uq_bank_transaction_txn_id`, 20-way concurrent test: one effect (A, S) |
| 15 | Log timestamp, transaction id, account, thread, operation, result, duration, error category (6.4) | MET | `OutcomeLogger` + MDC; full integration suite and strict JSON `StructuredLogIT` passed (R); fresh masked sample checked |
| 16 | Use DEBUG/INFO/WARN/ERROR appropriately (6.4) | MET | INFO success, WARN rejection/conflict/retry, ERROR technical; DEBUG in dev profile for `com.altbank` |
| 17 | No credentials / full sensitive data in logs (6.4) | MET (corrected) | masked accounts; exception messages never logged or persisted (S: real check violation) |
| 18 | Custom exceptions: InsufficientBalance, AccountNotFound, DuplicateTransaction, InvalidTransaction (6.4) | MET | `exception/*` |
| 19 | Normalized DDL with PK, FK, CHECK, UNIQUE (7) | MET | V1-V4 (A, S) |
| 20 | Create and justify indexes (7) | MET (evidence added) | V5; Report 3 index measured 1.8-23x for windowed use, ~1 us/row write cost (S) |
| 21 | Joins, aggregates, grouping, filtering, transactional SQL (7) | MET | `database/reports`, guarded updates |
| 22 | The five reports (7, briefing 11) | MET | shipped SQL run on known data (S); `ReportsIT` passed in current full Maven run (R) |
| 23 | EXPLAIN/EXPLAIN ANALYZE on >= 3 queries with observations (7) | MET | 5 reports + 2 hot paths on the **shipped** SQL after `VACUUM ANALYZE` (S) |
| 24 | >= 50,000 transactions; 1, 5, 10, 20 workers, comparable runs (8) | MET | Corrected build; 4 x 50,000 on author's Windows 11 host (2026-12-14), same seeded workload, invariants OK; `docs/performance/corrected-run-20261214/` |
| 25 | Capture total time, successful and failed, TPS, DB bottlenecks (8, briefing 12) | MET | report columns + wait events + Hikari usage; latency now end-to-end (S) |
| 26 | Explain why more threads stop improving throughput (8) | MET | measured wait-event analysis (WALWrite, row-lock waits, WALSync) in the performance report (S) |
| 27 | Unit tests and concurrency-focused integration tests (10) | MET | Current corrected build: 33 unit + 63 integration test executions passed, 0 failures/errors/skips; includes concurrency, duplicate, rollback and retry suites (R) |
| 28 | Rollback, duplicate, concurrency tests (briefing 4, 16) | MET | `RollbackIT`, `RetryIT`, `ConcurrencyIT`, `ForcedOrderingIT` all passed in current Maven run (R) |
| 29 | Source repository + README with setup, assumptions, run (10) | MET | Fresh submission ZIP extraction built and ran via Compose; health UP, UI/Swagger HTTP 200, demo login/account listing succeeded (R) |
| 30 | DDL, seed data, reporting SQL (10) | MET | `database/migrations`, `database/seed`, `database/reports` |
| 31 | Architecture and ER diagrams (10) | MET | Mermaid in `docs/architecture`, `docs/er-diagram` |
| 32 | Sample structured logs (10) | MET | Four real encoder records emitted by the corrected build in `StructuredLogIT` (2026-12-14); test parsed them with a strict duplicate-key-rejecting JSON parser |
| 33 | Performance results and analysis (10) | MET | Author-machine results and measured wait-event analysis in `docs/performance/performance-report.md`, section 5 |
| 34 | Short design note: transaction boundaries, locking, idempotency, indexes (10) | MET | `docs/design/design-note.md` (updated) |
| 35 | Acceptance: no corruption; no negative balance; no duplicate impact; failures have status, reason, logs; README setup (13) | MET | Concurrency/idempotency/rollback ITs passed; clean ZIP setup and demo login verified (R) |

## Honest summary of what is and is not proven
* Proven by execution: the corrected money-movement engine (locking, idempotency, retry, rollback, audit), the five SQL reports, the worker-pool fix, the corrected benchmark runner and its measurements, the sanitised exception detail.
* Proven by execution on the corrected build: all 33 unit and 63 integration test executions, the four 50,000-request benchmark runs, and fresh strict-JSON log capture.
* UI and Swagger were checked in the fresh ZIP deployment. Prometheus was not separately queried; the candidate briefing lists metrics as optional.
* No performance numbers were estimated; full measured results are preserved in `docs/performance/corrected-run-20261214/`.
