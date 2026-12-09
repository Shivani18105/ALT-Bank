# ALT Bank performance run 20261207-212351

Measured on: Java 23.0.2, 12 logical CPUs, PostgreSQL 16.16 on x86_64-pc-linux-musl, compiled by gcc (Alpine 15.2.0) 15.2.0, 64-bit

Workload: 50000 requests (seed 42, 1000 accounts), identical for every run. Replays = deliberate duplicate transactionIds (idempotent, no second effect).

| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari pool (max / peak active) | Invariants |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|
| 1 | 50000 | 653.04 | 44841 | 1182 | 3727 | 250 | 77 | 1.00x | 6 / 12 | 20 / 1 | OK |
| 5 | 50000 | 235.16 | 44840 | 1182 | 3728 | 250 | 213 | 2.78x | 10 / 15 | 20 / 5 | OK |
| 10 | 50000 | 124.03 | 44843 | 1182 | 3725 | 250 | 403 | 5.27x | 11 / 24 | 20 / 10 | OK |
| 20 | 50000 | 101.81 | 44839 | 1182 | 3729 | 250 | 491 | 6.41x | 21 / 48 | 20 / 19 | OK |

## Database bottleneck signals (measured)

### 1 worker(s)

- active-backend samples: CPU/running 66%, row/tuple locks 0%, I/O (incl. WAL) 33%, LWLock 0%, waiting on client 1%
- avg process CPU load 4%; commits 56000, rollbacks 0, deadlocks 0; buffer hits 4249904 / reads 87
- top wait events (samples of active backends): None:running=1705, IO:WALSync=838, Client:ClientRead=34, IO:WALWrite=2, IO:DataFileExtend=2, IO:WALInitSync=1
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3727, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 5 worker(s)

- active-backend samples: CPU/running 58%, row/tuple locks 2%, I/O (incl. WAL) 26%, LWLock 8%, waiting on client 5%
- avg process CPU load 7%; commits 51382, rollbacks 0, deadlocks 0; buffer hits 4315405 / reads 12
- top wait events (samples of active backends): None:running=1324, IO:WALSync=586, LWLock:WALWrite=182, Client:ClientRead=118, Lock:transactionid=49, IO:DataFileExtend=6
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3728, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 10 worker(s)

- active-backend samples: CPU/running 58%, row/tuple locks 5%, I/O (incl. WAL) 16%, LWLock 13%, waiting on client 7%
- avg process CPU load 9%; commits 50980, rollbacks 0, deadlocks 0; buffer hits 7561778 / reads 10
- top wait events (samples of active backends): None:running=2110, IO:WALSync=568, LWLock:WALWrite=481, Client:ClientRead=252, Lock:transactionid=187, Lock:tuple=10
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3725, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

### 20 worker(s)

- active-backend samples: CPU/running 48%, row/tuple locks 14%, I/O (incl. WAL) 12%, LWLock 18%, waiting on client 8%; connection pool saturated (2 threads waited for a connection)
- avg process CPU load 10%; commits 50645, rollbacks 0, deadlocks 0; buffer hits 4221515 / reads 10
- top wait events (samples of active backends): None:running=2254, LWLock:WALWrite=843, Lock:transactionid=568, IO:WALSync=541, Client:ClientRead=389, Lock:tuple=69
- outcomes by error code: {ACCOUNT_INACTIVE=455, ACCOUNT_NOT_FOUND=196, INSUFFICIENT_BALANCE=3729, INVALID_TRANSACTION=531}
- invariant check: no negative balances; balances reconcile with successful deposits/withdrawals; one row per distinct transactionId; every row audited; every failure explained

