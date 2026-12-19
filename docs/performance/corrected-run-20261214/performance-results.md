# ALT Bank performance run 20261214-131605

Measured on: Java 23.0.2, 12 logical CPUs, PostgreSQL 16.16 on x86_64-pc-linux-musl, compiled by gcc (Alpine 15.2.0) 15.2.0, 64-bit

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
| 1 | 50000 | 836.77 | 44841 | 4909 | 0 | 250 | 60 | 1.00x | 16 / 36 | 32 / 1 | OK |
| 5 | 50000 | 202.93 | 44846 | 4904 | 0 | 250 | 246 | 4.12x | 20 / 37 | 32 / 5 | OK |
| 10 | 50000 | 128.27 | 44840 | 4910 | 0 | 250 | 390 | 6.52x | 25 / 45 | 32 / 10 | OK |
| 20 | 50000 | 91.55 | 44828 | 4922 | 0 | 250 | 546 | 9.14x | 36 / 66 | 32 / 20 | OK |

## Database bottleneck signals (measured)

### 1 worker(s)

- active-backend samples: CPU/running 53%, row/tuple locks 0%, I/O (incl. WAL) 43%, LWLock 1%, waiting on client 3%
- avg process CPU load 4% (Java process only); PostgreSQL xact_commit delta 50164, rollbacks 0, deadlocks 0; buffer hits 4188720 / reads 50; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): None:running=1722, IO:WALSync=1367, Client:ClientRead=109, LWLock:WALWrite=19, IO:WALWrite=5, IO:DataFileExtend=2
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3727, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 5 worker(s)

- active-backend samples: CPU/running 59%, row/tuple locks 2%, I/O (incl. WAL) 21%, LWLock 11%, waiting on client 6%
- avg process CPU load 6% (Java process only); PostgreSQL xact_commit delta 50066, rollbacks 0, deadlocks 0; buffer hits 4141888 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): None:running=2006, IO:WALSync=703, LWLock:WALWrite=364, Client:ClientRead=208, Lock:transactionid=78, IO:WALWrite=12
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3722, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 10 worker(s)

- active-backend samples: CPU/running 50%, row/tuple locks 6%, I/O (incl. WAL) 16%, LWLock 20%, waiting on client 8%
- avg process CPU load 8% (Java process only); PostgreSQL xact_commit delta 50058, rollbacks 0, deadlocks 0; buffer hits 4964539 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): None:running=1898, LWLock:WALWrite=753, IO:WALSync=575, Client:ClientRead=312, Lock:transactionid=196, Lock:tuple=13
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3728, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 20 worker(s)

- active-backend samples: CPU/running 39%, row/tuple locks 14%, I/O (incl. WAL) 11%, LWLock 26%, waiting on client 9%
- avg process CPU load 10% (Java process only); PostgreSQL xact_commit delta 50046, rollbacks 0, deadlocks 0; buffer hits 4140165 / reads 10; threads that waited for a pooled connection (peak) 0
- top wait events (samples of active backends): None:running=1858, LWLock:WALWrite=1219, Lock:transactionid=598, IO:WALSync=508, Client:ClientRead=441, Lock:tuple=73
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3740, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

