# ALT Bank performance report

## Status — read this first
| Data set | Code version | Where measured | Status |
|---|---|---|---|
| **A. Baseline** — [`baseline-pre-correction-20261207/`](baseline-pre-correction-20261207/) | original (before the measurement fixes) | author's machine, 12 logical CPUs | measured; throughput and outcome counts valid, **latency and pool columns are not** (see its README) |
| **B. Verification run** — [`sandbox-verification-20261210/`](sandbox-verification-20261210/) | corrected | review sandbox, **1 vCPU** shared by Java and PostgreSQL | measured, 4 x 50,000 transactions, all invariants OK; **not representative of real hardware** |
| **C. Submission numbers on the author's hardware** | corrected | Windows 11 host, 12 logical CPUs; PostgreSQL 16.16 in Docker | measured 2026-12-14; 4 x 50,000 transactions, all invariants OK (section 5 and `corrected-run-20261214/`) |

No number in this report is estimated. Everything in sections 2-4 comes from the files in the two folders above.

## 1. What was corrected in the measurement, and why
| Problem found in the audit | Correction | Verified by |
|---|---|---|
| Latency was measured **before** COMMIT (understated; 1 worker: 13 ms per request wall-clock vs "6 ms" reported) | The result's duration, log duration, metrics and benchmark latency are measured **after** the commit returned, including retries. The `duration_ms` stored in the DB stays in-transaction (a value written before the commit cannot contain it) and is documented as such | `Sandbox.insufficientBalanceIsRejected_andDurationIsEndToEnd` (end-to-end >= stored); Little's-law check in section 3 |
| The sampler borrowed a connection from the Hikari pool: at 20 workers on a 20-connection pool it created the very "pool pressure" it reported | `PerfMonitor` uses its **own** JDBC connection (never pooled); the pool is 32 for every run and the runner **refuses to start** if the pool is smaller than the largest worker count | run B: pool peak in use = 1 / 5 / 10 / 20 = exactly the workers, 0 threads ever waited |
| Monitoring queries counted in `pg_stat_database` commit statistics | The monitor connects to the maintenance database (`postgres`), so its queries are counted in a different database row; if that is impossible it falls back and subtracts exactly one commit per sample | run B: `monitorOnSeparateDatabase = true` |
| Statistics read after 1.5 s (PostgreSQL publishes them lazily, up to ~10 s for an idle backend) | 11 s settle pause around each run (outside the timed section), `perf.stats-settle-millis` | run B: deltas identical to within 0.1 % between runs of the same workload |
| Pool size from `.env` (20, meant for the API) leaked into the benchmark | `scripts/run-perf.sh` sets the benchmark pool explicitly (32, `PERF_HIKARI_MAX_POOL_SIZE`) | script |
| Expected business rejections logged thousands of times to the console during the timed section | `OutcomeLogger` is set to ERROR in the `perf` profile (technical errors still logged) | `logback-spring.xml` |
| Scope was not stated | Every generated report states: engine called directly via the bounded pool, **no HTTP, JWT or rate limiting**, plus workload, state reset, pool, latency definition, TPS definition and monitor mode | `PerfReportWriter` |
| Insufficient balance counted as FAILED | Now REJECTED (Newgen wording); FAILED = technical failure only | see design note |

Preserved on purpose: the seeded deterministic workload (50,000 requests, seed 42, 1,000 accounts, 10 hot accounts, 250 deliberate replays),
identical for 1 / 5 / 10 / 20 workers, a full state reset before each run, and the post-run invariant checks (no negative balance, balances
reconcile with successful movements, one row per transaction ID, every row audited, every failure explained).

**Definitions.** TPS = total requests (including replays) / wall-clock time from first submission until last result. Latency = per
transaction, end to end, measured after commit, excluding time spent waiting in the submission queue and excluding replays
(a replay returns the original's stored duration). `xact_commit delta` is PostgreSQL's protocol-level counter: with pgjdbc every explicit
transaction counts about twice (its `BEGIN` is an implicit transaction of its own; 1.75 per request here, identical in all four runs), so it
is informational and is not the number of application transactions.

## 2. Results — verification run of the corrected code (data set B, 1 vCPU sandbox)
| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Avg / P95 latency (ms) | Hikari max / peak in use | Invariants |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|
| 1 | 50,000 | 97.54 | 44,841 | 4,909 | 0 | 250 | 513 | 2 / 4 | 32 / 1 | OK |
| 5 | 50,000 | 113.68 | 44,842 | 4,908 | 0 | 250 | 440 | 11 / 24 | 32 / 5 | OK |
| 10 | 50,000 | 118.93 | 44,826 | 4,924 | 0 | 250 | 420 | 23 / 45 | 32 / 10 | OK |
| 20 | 50,000 | 121.96 | 44,834 | 4,916 | 0 | 250 | 410 | 48 / 86 | 32 / 20 | OK |

Rejected = unknown account 196 + inactive account 455 + invalid amount 531 + insufficient balance ~3,730 (varies a little with the
interleaving: whether a withdrawal meets enough money depends on which deposits ran first). No technical failure, no rollback, no deadlock in any run.

**Workload reproducibility.** The 1-worker outcome counts are identical in the author's baseline and in this run on a different machine:
44,841 successes, 4,909 non-successes (1,182 + 3,727 in the baseline's old classification), 250 replays. With more workers the
counts differ by a few units between runs because the order in which concurrent requests meet a balance legitimately changes some insufficient-balance verdicts;
the invariant checks (not the counts) are the correctness criterion.

## 3. Reading the numbers (data set B)
**Internal consistency (Little's law).** Concurrency = throughput x latency, so average latency x TPS must be about the worker count:
2 ms x 513/s = 1.0; 11 ms x 440/s = 4.8; 23 ms x 420/s = 9.7; 48 ms x 410/s = 19.7. Measured latency and throughput agree
for 1 / 5 / 10 / 20 workers. The baseline did not (13 ms per request wall-clock but 6 ms "latency"), which is how the commit-time omission was found.

**This run does not scale, by construction.** One vCPU runs the Java process *and* PostgreSQL, so extra worker threads add
no CPU; throughput falls from 513 to 410 TPS (0.80x). It is the extreme case of the assignment's "why does adding threads stop
helping?" question, and the measured wait events show the mechanism:

| Workers | Sampled active backends: running / row locks / I/O / LWLock | Dominant waits (samples) |
|---:|---|---|
| 1 | 69 % / 0 % / 31 % / 0 % | CPU running 314, `IO:WALSync` 137 |
| 5 | 34 % / 6 % / 37 % / 23 % | `IO:WALSync` 650, running 588, `LWLock:WALWrite` 394, `Lock:transactionid` 97 |
| 10 | 23 % / 16 % / 28 % / 33 % | `LWLock:WALWrite` 1,186, `IO:WALSync` 1,002, running 833, `Lock:transactionid` 530 |
| 20 | 4 % / 32 % / 16 % / 48 % | `LWLock:WALWrite` 4,041, `Lock:transactionid` 2,357, `IO:WALSync` 1,386, `Lock:tuple` 382 |

* **I/O (commit flush):** with one worker about a third of the active time is `WALSync`, the fsync of each commit; this is the per-transaction floor.
* **Coordination overhead:** `LWLock:WALWrite` (backends queueing to write/flush the shared WAL) grows from 0 % to 48 % of active samples. With every commit going through one WAL stream, more committers means more waiting, not more flushing.
* **Lock contention:** `Lock:transactionid` / `Lock:tuple` (a transaction waiting for another to finish: hot-account row locks, serialised by `SELECT ... FOR UPDATE`) rises 0 % → 32 %. 20 % of the workload targets 10 accounts, so those rows are the serial section of the program (Amdahl).
* **Connection-pool limits:** not a factor here: the pool (32) always exceeded the workers, the peak in use equals the worker count and no thread ever waited.
* **CPU:** at 20 workers only 4 % of the active backend samples are running; the backends mostly wait. The machine is contention-bound, not compute-bound.

## 4. Baseline on 12 CPUs (data set A, original code) — for context only
| Workers | Time (s) | TPS | Speed-up | Notes |
|---:|---:|---:|---:|---|
| 1 | 653.04 | 77 | 1.00x | WALSync dominant; with 12 CPUs there is spare CPU, so adding workers helps |
| 5 | 235.16 | 213 | 2.78x | |
| 10 | 124.03 | 403 | 5.27x | |
| 20 | 101.81 | 491 | 6.41x | sub-linear: WALWrite, hot-account lock waits rose; the "pool pressure" noted then was the sampler's own connection |

With real cores the throughput does grow (6.4x at 20 workers) and then flattens for the reasons measured in section 3: a shared WAL, serialised hot rows and
coordination overhead. Its absolute numbers are valid; its latency/pool/commit columns are superseded (see its README). Do not compare TPS between A and B: different hardware.

## 5. Corrected results on the author's hardware (data set C)

Run completed 2026-12-14 using Java 23.0.2, Windows 11 with 12 logical CPUs, and PostgreSQL 16.16 in the Compose container. The same 50,000-request seeded workload was used at each worker count, with a fixed Hikari pool of 32. Full measurements, wait-event samples, and counter deltas are in [`corrected-run-20261214/performance-results.md`](corrected-run-20261214/performance-results.md) and [`corrected-run-20261214/performance-results.json`](corrected-run-20261214/performance-results.json). Machine-generated copies are also in `performance/results/`.

| Workers | Requests | Time (s) | Success | Rejected | Failed | Replays | TPS | Speed-up | Avg / P95 latency (ms) | Hikari max / peak in use | Invariants |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:--|
| 1 | 50,000 | 836.77 | 44,841 | 4,909 | 0 | 250 | 60 | 1.00x | 16 / 36 | 32 / 1 | OK |
| 5 | 50,000 | 202.93 | 44,846 | 4,904 | 0 | 250 | 246 | 4.12x | 20 / 37 | 32 / 5 | OK |
| 10 | 50,000 | 128.27 | 44,840 | 4,910 | 0 | 250 | 390 | 6.52x | 25 / 45 | 32 / 10 | OK |
| 20 | 50,000 | 91.55 | 44,828 | 4,922 | 0 | 250 | 546 | 9.14x | 36 / 66 | 32 / 20 | OK |

All runs completed with zero technical failures, rollbacks, or deadlocks. No thread waited for a pooled connection; the peak in-use connection count matched each worker count. Throughput rose with more workers but scaled sub-linearly: 20 workers delivered 9.14x the one-worker throughput. At 20 workers, measured samples show increased `LWLock:WALWrite` (1,219), transaction lock waits (598), and tuple lock waits (73), while running samples fell to 39%; this points to WAL serialization and hot-account row contention limiting further gains. The latency/throughput consistency check is also sound: average latency in seconds multiplied by TPS is 0.96, 4.92, 9.75, and 19.66 for 1, 5, 10, and 20 workers (approximately the worker counts).
