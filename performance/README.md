# Performance tooling

* Generator: `backend/src/main/java/com/altbank/performance/WorkloadGenerator.java` (deterministic, seed 42; 40 % deposit / 35 % withdrawal / 25 % transfer, 20 % hot-account traffic, ~1 % invalid amounts, ~0.5 % unknown accounts, ~0.5 % same-account transfers, ~0.5 % replays).
* Runner: `PerformanceRunner` (profile `perf`) — resets state between runs, executes with 1/5/10/20 workers, verifies invariants, writes results.
* Run: `scripts/run-perf.sh` (uses database `altbank_perf`; destructive for that DB only).
* Output: `performance/results/latest.md` and `perf-<timestamp>.json`.
* Configure via env: `PERF_TRANSACTIONS`, `PERF_WORKERS`, `PERF_ACCOUNTS`, `PERF_HOT_ACCOUNTS`, `PERF_SEED`, `HIKARI_MAX_POOL_SIZE`.

Results status: see `results/RESULTS_PENDING.md`.
