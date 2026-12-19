# Verification evidence

The project could not be built with Maven in the environment where this revision was prepared (Maven Central and Docker were not
reachable; Ubuntu packages and GitHub were). Instead of claiming nothing, the parts that could be executed were executed for real:

| File | What it is | Result |
|---|---|---|
| `engine-tests-run.txt` | `harness/Sandbox.java`: the **real** `TransactionProcessor`, repositories, `ReportRepository` and `BoundedWorkerPool` against a real PostgreSQL 16 (migrations V1-V5 applied) | **37 / 37 passed** |
| `unit-tests-run.txt` | the project's plain unit tests that need no Spring Boot: `MoneyAndValidatorTest`, `TransactionStatusTest`, `ExceptionSanitizerTest`, `BoundedWorkerPoolShutdownTest` | **26 / 26 passed** (`SupportClassesTest` needs jjwt and was not run) |
| `original-pool-code-vs-new-shutdown-test.txt` | the new shutdown test run against the **original** `BoundedWorkerPool` | **fails** (all 10 repetitions: "a producer is stuck after shutdown"; accepts work after shutdown), proving the test detects the bug and the fix removes it |
| `compile-check.txt` | `javac --release 17 -Xlint:all` of every changed main class; type-check of the new integration tests against signature stand-ins | clean |
| `../performance/sandbox-verification-20261210/` | the corrected `PerformanceRunner` itself: 4 x 50,000 transactions | invariants OK in all runs |
| `../database/explain-output.txt`, `report3-index-experiment.txt` | EXPLAIN of the shipped SQL after VACUUM ANALYZE; index experiment | see `explain-analysis.md` |
| `reports-fixture-psql.txt` | the five shipped report SQL files, executed unmodified (only `?` -> `$n`) on the known-data fixture | all match the hand-computed expectations |

## What "engine tests" means (and does not mean)
`harness/Sandbox.java` mirrors the new integration tests (`ConcurrencyIT`, `ForcedOrderingIT`, `RetryIT`, `RollbackIT`, `ReportsIT`, ...)
but calls the engine directly instead of through a Spring Boot context and Testcontainers. Spring Framework **4.3** (the only Spring in the
Ubuntu archive) supplied `TransactionTemplate`/`JdbcTemplate`/`DataSourceTransactionManager`, which behave the same for this purpose
as in Spring 6; Micrometer and the logstash encoder were replaced by minimal stand-ins (`harness/stubs`). The tests cover: the mandatory
10,000 / 7,000 / 5,000 scenario x25; both forced orderings (7,000 first, 5,000 first) with PostgreSQL confirming the second request blocked on
the row lock; 20 concurrent duplicates with 19 audited replays; payload-mismatch conflict audit; retry (2 transient failures then success, and exhausted
retries -> FAILED); rollback after debit/credit in transfer, withdrawal and deposit; a real PostgreSQL check violation whose row data
must not reach `technical_detail`; insufficient balance = REJECTED with end-to-end duration >= in-transaction duration; 300 opposite-direction
transfers with zero retries and an unchanged PostgreSQL deadlock counter; the five reports on known data; the pool shutdown race.

**What is NOT covered:** Spring Boot wiring, HTTP/security filters, JSON encoding by the real `LogstashEncoder`, Testcontainers, Docker,
the UI, Swagger/Prometheus. `mvn -f backend/pom.xml verify` on your machine remains the final check.

## Reproduce
```bash
# needs JDK 17+, PostgreSQL 16, JUnit 5 console + the Spring 4.3 / Hikari / pgjdbc / Logback jars (Ubuntu: apt install junit5 libspring-*-java ...)
harness/pgstart.sh altbank_h         # creates the database and applies database/migrations
# compile harness/Sandbox.java with -sourcepath backend/src/main/java and harness/stubs on the classpath, then run it with the JUnit console launcher
harness/runone.sh 20                 # one benchmark worker count in a fresh database; BenchMerge merges the four results
```
The scripts are the ones used here and contain absolute sandbox paths; read them as documentation of exactly what was executed.
