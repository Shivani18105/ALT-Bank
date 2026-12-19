# ALT Bank performance run 20261210-164558

Measured on: Java 21.0.13.1, 1 logical CPUs, PostgreSQL 16.16 (Ubuntu 16.16-0ubuntu0.24.04.1) on x86_64-pc-linux-gnu, compiled by gcc (Ubuntu 13.3.0-6ubuntu2~24.04.1) 13.3.0, 64-bit

## Methodology

- **Scope:** the benchmark calls the transaction engine (`TransactionProcessor`) directly through the bounded worker pool. It does NOT go through HTTP, JWT authentication, rate limiting or request logging, so the numbers describe the engine and the database, not the REST API.
- **Workload:** 50000 requests, seed 42, 1000 accounts (10 hot accounts receive a disproportionate share), identical for every worker count. Replays are deliberate duplicate transactionIds (idempotent, no second effect).
- **State:** transaction tables are truncated and balances reset before each run.
- **Connection pool:** Hikari maximum pool size 32 for every run (constant, at least the largest worker count), so no run is pool-limited by configuration.
- **Latency:** end-to-end per transaction, measured after the database commit returned (includes deadlock retries, excludes time queued before a worker picked the task up). Replays are excluded from latency statistics.
- **TPS:** total requests (including replays) divided by wall-clock time from the first submission until the last result.
- **Monitoring:** wait events and pool usage are sampled every 50 ms on a dedicated connection that is not taken from the pool; it uses the maintenance database, so its queries are not in the benchmark commit counters.
- **Database counters:** commits / rollbacks / deadlocks / buffer reads are deltas of PostgreSQL's cumulative statistics (pg_stat_database), read after a settle time because backends publish them lazily. They are informational: PostgreSQL's commit counter is protocol-level, and with pgjdbc each explicit transaction is counted about twice (its BEGIN runs as an implicit transaction of its own), so it is not the number of application transactions; the correctness checks use the invariant queries instead.
- **Outcome classes:** SUCCESS; REJECTED = business rule said no (unknown or inactive account, invalid amount, insufficient balance, currency mismatch); FAILED = technical failure after a rollback.

## Results

| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari pool (max / peak in use) | Invariants |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|
| 1 | 50000 | 97.54 | 44841 | 4909 | 0 | 250 | 513 | 1.00x | 2 / 4 | 32 / 1 | OK |
| 5 | 50000 | 113.68 | 44842 | 4908 | 0 | 250 | 440 | 0.86x | 11 / 24 | 32 / 5 | OK |
| 10 | 50000 | 118.93 | 44826 | 4924 | 0 | 250 | 420 | 0.82x | 23 / 45 | 32 / 10 | OK |
| 20 | 50000 | 121.96 | 44834 | 4916 | 0 | 250 | 410 | 0.80x | 48 / 86 | 32 / 20 | OK |

## Database bottleneck signals (measured)

### 1 worker(s)

- active-backend samples: CPU/running 69%, row/tuple locks 0%, I/O (incl. WAL) 31%, LWLock 0%, waiting on client 0%
- avg process CPU load 22% (Java process only); PostgreSQL xact_commit delta 87614, rollbacks 0, deadlocks 0; buffer hits 9189774 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): None:running=314, IO:WALSync=137, Client:ClientRead=1, IO:WALWrite=1, IO:DataFileExtend=1
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3727, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 5 worker(s)

- active-backend samples: CPU/running 34%, row/tuple locks 6%, I/O (incl. WAL) 37%, LWLock 23%, waiting on client 0%
- avg process CPU load 22% (Java process only); PostgreSQL xact_commit delta 87628, rollbacks 0, deadlocks 0; buffer hits 10663566 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): IO:WALSync=650, None:running=588, LWLock:WALWrite=394, Lock:transactionid=97, LWLock:BufferContent=11, Lock:tuple=5
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3726, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 10 worker(s)

- active-backend samples: CPU/running 23%, row/tuple locks 16%, I/O (incl. WAL) 28%, LWLock 33%, waiting on client 0%
- avg process CPU load 23% (Java process only); PostgreSQL xact_commit delta 87643, rollbacks 0, deadlocks 0; buffer hits 10601649 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): LWLock:WALWrite=1186, IO:WALSync=1002, None:running=833, Lock:transactionid=530, Lock:tuple=37, LWLock:BufferContent=10
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3742, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 20 worker(s)

- active-backend samples: CPU/running 4%, row/tuple locks 32%, I/O (incl. WAL) 16%, LWLock 48%, waiting on client 0%
- avg process CPU load 28% (Java process only); PostgreSQL xact_commit delta 87673, rollbacks 0, deadlocks 0; buffer hits 4646673 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): LWLock:WALWrite=4041, Lock:transactionid=2357, IO:WALSync=1386, Lock:tuple=382, None:running=329, LWLock:BufferContent=119
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3734, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

