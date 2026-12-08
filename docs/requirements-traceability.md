# Requirements analysis & traceability (Phase 1 / final self-review)

Source of truth: *Banking Transaction Processing System – candidate briefing* and *B.Tech assignment* PDFs.
Legend — **Implemented**: code/SQL exists. **Tested**: an automated test exists *and has been written to prove it* — **not yet executed by the scaffold author** (no Maven/Docker/Postgres available); run `mvn verify`. **Documented**: described in docs.

| # | Mandatory requirement (PDF) | Implemented | Tested (written) | Documented | Where |
|---|---|---|---|---|---|
| 1 | Java 17+, Maven | YES | – | YES | `backend/pom.xml` |
| 2 | PostgreSQL (or MySQL) | YES | YES (Testcontainers) | YES | `database/` |
| 3 | JDBC or Spring Data JPA | YES (JDBC) | YES | YES | `repository/` |
| 4 | Concurrent processing, bounded thread pool | YES | YES | YES | `BoundedWorkerPool`, `ConcurrencyIT` |
| 5 | Deposit / withdrawal / transfer | YES | YES | YES | `TransactionProcessor` |
| 6 | Customers, accounts, balances, status, history | YES | partial | YES | V1–V3, `AccountService` |
| 7 | Reject invalid account/amount/inactive/insufficient | YES | YES | YES | `rejectionsAreRecordedWithReasonAndAudit`, ConcurrencyIT |
| 8 | Unique transactionId + idempotent processing (app + DB) | YES | YES | YES | `ON CONFLICT`, `uq_bank_transaction_txn_id`, `duplicateTransactionIds_*` |
| 9 | Record SUCCESS / FAILED / REJECTED with auditable reason | YES | YES | YES | `bank_transaction`, `failed_transaction`, `transaction_audit` |
| 10 | Explicit DB transaction boundaries | YES | YES | YES | design note §1 |
| 11 | Pessimistic / optimistic / atomic update (documented) | YES (pessimistic + guarded) | YES | YES | design note §3 |
| 12 | Deterministic lock order for transfers | YES | YES | YES | `oppositeDirectionTransfers_doNotDeadlock` |
| 13 | SLF4J + Logback, structured logs, levels, no secrets | YES | partial (masker unit test) | YES | `logback-spring.xml` |
| 14 | Custom exceptions (4 named + more) | YES | YES | YES | `exception/` |
| 15 | Normalized DDL: PK/FK/CHECK/UNIQUE | YES | YES (constraint tests) | YES | `database/migrations` |
| 16 | Indexes created and justified | YES | EXPLAIN pending | YES | V5, design note §7 |
| 17 | Joins, aggregates, grouping, filtering, transactional SQL | YES | – | YES | `database/reports` |
| 18 | 5 required reports | YES | – (run via API) | YES | `report1…5` |
| 19 | EXPLAIN/ANALYZE on ≥ 3 queries | script YES | **PENDING (run it)** | template | `database/explain`, `docs/database/explain-analysis.md` |
| 20 | ≥ 50,000 simulated transactions | tool YES | **PENDING (run it)** | YES | `PerformanceRunner` |
| 21 | 1/5/10/20 worker comparison; time, success/fail, TPS, bottlenecks | tool YES | **PENDING (run it)** | template | `docs/performance` |
| 22 | Explain why throughput stops scaling | – | – | YES | `docs/performance/performance-report.md` §3 |
| 23 | Unit tests | YES | YES | YES | `src/test/.../unit` |
| 24 | Concurrency-focused integration tests (mandatory ₹10,000 scenario) | YES | YES | YES | `ConcurrencyIT` |
| 25 | Duplicate-ID automated test | YES | YES | YES | `ConcurrencyIT` |
| 26 | Rollback test | YES | YES | YES | `RollbackIT` |
| 27 | Sample structured logs | specimen | – | YES (marked illustrative) | `docs/sample-logs` |
| 28 | Architecture + ER diagrams | YES (Mermaid) | N/A | YES | `docs/architecture`, `docs/er-diagram` |
| 29 | README with setup/run/demo | YES | – | YES | `README.md` |
| 30 | DDL, seed data, reporting SQL | YES | – | YES | `database/` |
| 31 | Design note (boundaries, locking, idempotency, indexes) | YES | N/A | YES | `docs/design/design-note.md` |

## Acceptance gate
| Criterion | Evidence |
|---|---|
| No balance corruption under concurrency | `ConcurrencyIT` (conservation/reconciliation tests) + benchmark invariant checker |
| No successful withdrawal leaves a negative balance | mandatory scenario ×25, 200-withdrawal test, `CHECK (balance >= 0)` |
| Duplicate IDs → no duplicate impact | 20-way concurrent duplicate test, API replay test |
| Failures have status, reason, traceable logs | failed_transaction + audit + structured logs; rejection test |
| README supports setup and demo | README, `scripts/demo.sh` |

## Additional (non-mandatory) features
JWT/RBAC, lockout, rate limiting, Flyway, Docker, Micrometer/Prometheus, OpenAPI, UI, immutable-audit trigger, invariant checker.

## Technology decisions vs the master prompt
Kept: Java 17, Spring Boot, PostgreSQL, Flyway, Logback JSON, Testcontainers, Docker, OpenAPI, Micrometer, BCrypt, JWT.
Changed on purpose: **Spring JDBC instead of JPA/Hibernate** (explicit locking/SQL, fewer hidden queries, assignment prefers SQL proficiency); **static no-build UI instead of React/Vite** (no Node toolchain, single origin, strict CSP, verifiable here). Both are easy to swap if your evaluator prefers them.

## Known gaps to close before submission
1. Run the build and all tests; fix compile/config problems if any.
2. Run the benchmark + EXPLAIN and paste real results.
3. Replace the illustrative sample logs with captured ones.
