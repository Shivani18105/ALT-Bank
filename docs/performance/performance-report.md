# ALT Bank performance report

Measured results from `performance/results/perf-20261207-212351.md`. Each worker-count run processed the same deterministic workload and passed the benchmark's invariant checks.

## 1. Environment and workload

| Item | Measured value |
|---|---|
| Java | 23.0.2 |
| PostgreSQL | 16.16 on x86_64 Linux (Alpine) |
| Logical CPUs | 12 |
| RAM / disk | Not recorded by the benchmark |
| Hikari maximum pool | 20 connections |
| Worker queue capacity | 1,000 |
| Workload | 50,000 requests per run; seed 42; 1,000 accounts, 10 hot accounts |
| Mix | 40% deposits, 35% withdrawals, 25% transfers, with generated invalid requests and replays |

## 2. Results

| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari max / peak active | Invariants |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|
| 1 | 50,000 | 653.04 | 44,841 | 1,182 | 3,727 | 250 | 77 | 1.00x | 6 / 12 | 20 / 1 | OK |
| 5 | 50,000 | 235.16 | 44,840 | 1,182 | 3,728 | 250 | 213 | 2.78x | 10 / 15 | 20 / 5 | OK |
| 10 | 50,000 | 124.03 | 44,843 | 1,182 | 3,725 | 250 | 403 | 5.27x | 11 / 24 | 20 / 10 | OK |
| 20 | 50,000 | 101.81 | 44,839 | 1,182 | 3,729 | 250 | 491 | 6.41x | 20 / 48 | 20 / 19 | OK |

Every run reported: no negative balances; balances reconcile with successful deposits and withdrawals; one row per distinct transaction ID; every transaction is audited; every failure is explained.

## 3. Measured bottleneck signals

Throughput increased from 77 TPS at one worker to 491 TPS at twenty workers. The gain was substantial but sublinear: five workers gave 2.78x speed-up, ten gave 5.27x, and twenty gave 6.41x. Moving from ten to twenty workers improved throughput from 403 to 491 TPS while average/P95 latency rose from 11/24 ms to 20/48 ms.

The sampled PostgreSQL waits point to shared database work as concurrency rises. WAL sync was a leading wait at 1 and 5 workers; at 10 and 20 workers, WAL write and transaction/tuple lock waits increased. The benchmark observed no deadlocks or rollbacks. Average process CPU load was 4–10%, so these results do not show CPU saturation as the limiting factor.

At twenty workers the 20-connection Hikari pool reached 19 active connections and briefly had two threads waiting for a connection. This indicates pool pressure at the highest tested concurrency. Row-lock contention also rose as workers increased, consistent with multiple operations contending for the workload's hot accounts. The twenty-worker result was still faster overall, but latency increased and the speed-up curve flattened.

| Workers | Avg process CPU | Active-backend samples: running / row locks / I/O / LWLock / client wait | Top sampled waits | Pool observation |
|---:|---:|---|---|---|
| 1 | 4% | 66% / 0% / 33% / 0% / 1% | WALSync=838; WALWrite=2 | No wait observed |
| 5 | 7% | 58% / 2% / 26% / 8% / 5% | WALSync=586; WALWrite=182; transaction locks=49 | No wait observed |
| 10 | 9% | 58% / 5% / 16% / 13% / 7% | WALSync=568; WALWrite=481; transaction locks=187 | No wait observed |
| 20 | 10% | 48% / 14% / 12% / 18% / 8% | WALWrite=843; transaction locks=568; WALSync=541 | 19/20 peak active; two waiting threads observed |

Wait percentages are samples of active PostgreSQL backends, not percentages of total wall-clock time. CPU is the benchmark process's average load. The observed errors were workload outcomes (inactive/unknown accounts, insufficient funds, and invalid amounts), not unexpected processing failures.

## 4. Reproduce

The measured run is in `performance/results/perf-20261207-212351.md`; structured output is in the corresponding timestamped JSON file. To repeat the benchmark, use the dedicated `altbank_perf` database because each worker run truncates its transaction tables and resets its performance accounts.

```bash
docker compose up -d postgres
mvn -f backend/pom.xml -DskipTests package
scripts/run-perf.sh
```
