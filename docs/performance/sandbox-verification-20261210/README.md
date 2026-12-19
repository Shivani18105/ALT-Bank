# Verification run of the corrected benchmark (review sandbox, 2026-12-10)

`latest.md` / `perf-20261210-164558.json`: the corrected `PerformanceRunner` executed for real: 4 x 50,000 transactions
(1 / 5 / 10 / 20 workers), same seeded workload, invariant checks passed in all four runs. `run-w*-console.log` are the console
logs of the four runs.

**Environment (important):** 1 vCPU (Intel Xeon 2.1 GHz), 4 GB RAM, PostgreSQL 16.16 from the Ubuntu package on the SAME machine
(default settings: `fsync=on`, `synchronous_commit=on`, `shared_buffers=128MB`), Java 21 runtime with the application classes compiled with
`--release 17`. The transaction engine, repositories, SQL and benchmark runner are the project's own code; the surrounding
Spring libraries were the older 4.3 line (equivalent `TransactionTemplate`/`JdbcTemplate`), because Maven Central was
not reachable from the sandbox, and Micrometer/logstash were replaced by minimal stand-ins. Spring Boot, HTTP and Docker were not part of this run.
Each worker count ran in its own JVM against a freshly created database (the sandbox restarts periodically, which kills long jobs); the
four result files were merged by the project's own `PerfReportWriter`. The numbers are therefore NOT the performance of
the author's machine and are not comparable with the baseline; they prove that the corrected measurement works and what it reports.
Run `scripts/run-perf.sh` on your own hardware for the submission numbers.
