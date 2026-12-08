# Performance report — **PENDING: no measurements have been taken yet**

> The numbers below must come from `scripts/run-perf.sh` (writes `performance/results/latest.md`). Nothing in this file is an estimate. Replace each `PENDING`.

## 1. Environment (fill from the generated report)
| Item | Value |
|---|---|
| CPU / RAM / disk | PENDING |
| Java / PostgreSQL version | PENDING (the tool prints them) |
| Hikari max pool, queue capacity | PENDING (default perf pool 32, queue 1000) |
| Workload | 50,000 requests, seed 42, 1,000 accounts (10 hot), 40/35/25 % deposit/withdraw/transfer |

## 2. Results
| Workers | Total | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg/P95 ms | DB bottleneck (measured signals) |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | 50,000 | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | 1.00x | PENDING | PENDING |
| 5 | 50,000 | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING |
| 10 | 50,000 | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING |
| 20 | 50,000 | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING | PENDING |

Invariant check per run (generated): PENDING.

## 3. Why throughput stops improving with more threads (explanation to adapt to your measured data)
Verify each point against the generated wait-event samples, Hikari peak usage, CPU and commit counts:
* **Per-transaction cost is mostly DB round trips + WAL flush.** Each request performs ~8–10 statements and one commit (`fsync` of WAL). More threads overlap network latency, but the **commit/WAL fsync and disk I/O** become shared limits (seen as `IO:WALSync/WALWrite`, `LWLock:WALWrite` samples). PostgreSQL group-commit helps only up to a point.
* **Row-lock contention.** 20 % of operations hit 10 hot accounts; `SELECT … FOR UPDATE` serialises them (`Lock:transactionid/tuple`). Adding workers adds *waiting*, not throughput, for hot rows. This is the price of correctness.
* **Connection pool.** Every in-flight transaction holds one connection. With workers > pool size, threads queue in `getConnection` (`hikariMaxThreadsAwaitingObserved > 0`). Experiment: run 20 workers with `HIKARI_MAX_POOL_SIZE=10`.
* **CPU saturation / context switching.** Once the DB server's cores (and the JVM's) are busy, extra runnable threads only add scheduling overhead; PostgreSQL uses a process per connection, so very high connection counts cost memory and context switches.
* **Contention on shared structures.** The unique-index insert on `transaction_id`, sequences/identity columns, and WAL insertion locks are small serial sections (Amdahl's law).
* **Coordination overhead on the JVM side** (blocking queue hand-off, result collection) is small but non-zero.
Therefore speed-up from 1 → 5 → 10 → 20 workers is expected to be *sub-linear and to flatten*; the exact knee depends on your hardware — **report what you measured**, not this expectation.

## 4. Database-side observations
PENDING — copy `latest.md` section "Database bottleneck signals" and add your interpretation (which wait events dominated, did the pool saturate, deadlocks = 0?).

## 5. Reproduce
```bash
docker compose up -d postgres && mvn -f backend/pom.xml -DskipTests package && scripts/run-perf.sh
```
