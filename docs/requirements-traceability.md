# Requirements traceability

Source of truth: the *Banking Transaction Processing System - candidate briefing* and the *B.Tech assignment* PDFs.

**Evidence legend.**
**A** = executed by the project user on 2026-12-07 against the ORIGINAL code (`mvn verify`: 18 unit + 46 integration tests passed; 4 x 50,000 benchmark).
**S** = executed in the review sandbox on 2026-12-10/11 against corrected engine code and PostgreSQL 16 (`docs/verification/`).
**R** = executed on the corrected Spring application on 2026-12-14: full `mvn verify` (33 unit + 63 integration tests), 4 x 50,000 benchmark, and fresh strict-JSON encoder logs.
**C** = compiled/type-checked only. **PENDING** = not separately exercised; there are no pending mandatory requirements in the table.

| # | Mandatory requirement (PDF) | Implementation (where) | Verified | Status |
|---|---|---|---|---|
| 1 | Java 17+, Maven | `backend/pom.xml` (`java.version` 17); changed classes compile with `javac --release 17` | S (compile) | OK |
| 2 | PostgreSQL | `database/migrations` (Flyway V1-V5); applied to a real PG 16 | A, S | OK |
| 3 | JDBC or Spring Data JPA | `repository/*` (Spring JDBC) | A, S | OK |
| 4 | Concurrent processing, bounded thread pool | `BoundedWorkerPool` (`ThreadPoolExecutor`, bounded queue; shutdown race fixed) | A, S (`BoundedWorkerPoolShutdownTest` fails on the old pool, passes on the new one) | OK |
| 5 | Deposit / withdrawal / transfer | `TransactionProcessor.applyMoneyMovement` | A, S | OK |
| 6 | Customers, accounts, balances, status, history | V1-V3, `AccountService`, `findForAccount` | A (partial), S (SQL) | OK |
| 7 | Reject invalid accounts/amounts, inactive accounts, insufficient balance | validator + `requireActive` + guarded debit; **insufficient balance is now REJECTED** | S (`insufficientBalanceIsRejected_*`, mandatory scenario) | OK, changed (see CHANGELOG) |
| 8 | Unique transactionId + idempotent processing (application + DB) | `ON CONFLICT DO NOTHING`, `uq_bank_transaction_txn_id`, payload comparison, replay/conflict audit | A, S (20-way concurrent duplicates, replay audit) | OK |
| 9 | Record SUCCESS / FAILED / REJECTED with auditable reason | `bank_transaction`, `failed_transaction`, `transaction_audit` (`STATE_CHANGE`, `DUPLICATE_REPLAY`, `DUPLICATE_CONFLICT`) | A, S | OK |
| 10 | Explicit DB transaction boundaries | `TransactionTemplate` per request, design note §1 | A, S | OK |
| 11 | Pessimistic / optimistic / atomic update, documented | pessimistic `FOR UPDATE` + guarded `UPDATE` + `CHECK`, design note §3 | A, S | OK |
| 12 | Deterministic lock order for transfers | lower account id first | A, S (300 opposite-direction transfers: 0 retries, PostgreSQL deadlock counter unchanged) | OK |
| 13 | SLF4J + Logback, structured logs, levels, no sensitive data | `logback-spring.xml`, `OutcomeLogger`, `ExceptionSanitizer`, `AccountMasker` | R (`StructuredLogIT`, strict JSON, masked account sample); S (sanitizer check-violation test) | OK |
| 14 | Custom exceptions | `exception/*` (4 named + more) | A, S | OK |
| 15 | Normalized DDL: PK/FK/CHECK/UNIQUE | `database/migrations` | A, S | OK |
| 16 | Indexes created and justified | V5; `ix_txn_success_processed` justified by measured plans and write cost: `docs/database/explain-analysis.md` | S | OK |
| 17 | Joins, aggregates, grouping, filtering, transactional SQL | `database/reports`, guarded updates | S | OK |
| 18 | 5 required reports | `report1...5_*.sql` (Report 5 rewritten to `UNION ALL`, proven equivalent) | S (5 reports on known data through shipped repository); R (`ReportsIT`) | OK |
| 19 | EXPLAIN/ANALYZE on >= 3 queries | `scripts/run-explain.sh` on the **shipped** SQL after `VACUUM ANALYZE`: 5 reports + 2 hot-path queries | S (`docs/database/explain-output.txt`) | OK |
| 20 | >= 50,000 simulated transactions | `PerformanceRunner`, 50,000 per run | A, S | OK |
| 21 | 1/5/10/20 workers; time, success/failed, TPS, bottlenecks | corrected runner (end-to-end latency, own monitor connection, constant pool 32, settle time) | R (4 x 50,000 runs, invariants OK; results in `docs/performance/corrected-run-20261214/`) | OK |
| 22 | Explain why throughput stops scaling | `docs/performance/performance-report.md` section 3 (measured wait events) | S | OK |
| 23 | Unit tests | `src/test/.../unit` | A (18), S (26 runnable here) | OK |
| 24 | Concurrency integration tests (mandatory 10,000 / 7,000 / 5,000) | `ConcurrencyIT` (x25), `ForcedOrderingIT` (both orders, forced), harness equivalents | R (both IT suites passed); S (engine harness) | OK |
| 25 | Duplicate-ID automated test | `ConcurrencyIT.duplicateTransactionIds_*` | R (`ConcurrencyIT` passed) | OK |
| 26 | Rollback test | `RollbackIT` (transfer both points, withdrawal, deposit) + `RetryIT` | R (both IT suites passed) | OK |
| 27 | Sample structured logs | `docs/sample-logs` (real encoder output, duplicate-key rejection, masked accounts) | R (`StructuredLogIT` passed; sample revalidated) | OK |
| 28 | Architecture + ER diagrams | `docs/architecture`, `docs/er-diagram` (Mermaid) | n/a | OK |
| 29 | README with setup/run/demo | `README.md`, `RUN_GUIDE.md` | R (fresh ZIP extraction; Compose build/start, health, UI, Swagger, demo login) | OK |
| 30 | DDL, seed data, reporting SQL | `database/` | S | OK |
| 31 | Design note | `docs/design/design-note.md` | n/a | OK |

## Acceptance gate (assignment section 13 / briefing p.14)
| Criterion | Evidence |
|---|---|
| No balance corruption under concurrency | engine tests (conservation, reconciliation, forced orderings) + benchmark invariant checker (OK in all 4 runs) |
| No successful withdrawal leaves a negative balance | mandatory scenario x25, both forced orders, 200-withdrawal test, `CHECK (balance >= 0)` |
| Duplicate IDs cause no duplicate financial impact | 20-way concurrent duplicate test, payload-mismatch test, replay audit |
| Failures have consistent status, reason and traceable logs | `failed_transaction` + audit + sanitised structured logs; rejection, rollback and retry tests |
| README supports setup and demonstration | fresh ZIP extraction built and started with Compose; health UP; UI/Swagger returned HTTP 200; seeded demo login and account listing succeeded |

## Additional (non-mandatory) features, all preserved
JWT/RBAC, lockout, rate limiting, Flyway, Docker, Micrometer/Prometheus, OpenAPI, UI, immutable-audit trigger, invariant checker, idempotency-key header.

## Technology decisions
Kept: Java 17, Spring Boot 3.3, PostgreSQL 16, Spring JDBC, Flyway, Logback JSON, Testcontainers, Docker, OpenAPI, Micrometer, BCrypt, JWT.
Chosen: Spring JDBC instead of JPA (explicit locking/SQL), static no-build UI.

## Open items before submission (nothing hidden)
1. The Prometheus metrics endpoint was not separately queried. It is an optional accelerator in the candidate briefing.
