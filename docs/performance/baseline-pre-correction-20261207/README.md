# Baseline run of the original code (author's machine, 2026-12-07)

`perf-20261207-212351.md|json` are the unmodified results of the first 4 x 50,000-transaction benchmark (12 logical CPUs,
Docker PostgreSQL 16, Hikari pool 20). They are kept as a historical baseline. They were produced BEFORE the
measurement corrections, and these four points must be kept in mind when reading them:

1. **Latency understated.** The per-transaction duration was taken before COMMIT, so it excluded the commit (a WAL fsync). At one worker
   the run needed 653 s / 50,000 = 13 ms per request, but the table says "6 ms average latency".
2. **"Pool pressure" at 20 workers was an artifact.** The benchmark's own sampler borrowed one connection from the 20-connection
   pool, so 20 workers + sampler = 21 connections wanted; the reported "19 peak active / two threads waited" came from the sampler, not
   from the workers.
3. **Commit counters included the sampler's queries** (same database), and statistics were read after only 1.5 s.
4. **Insufficient balance was counted as FAILED** (3,727 of the "failed"); it is now REJECTED, so the same workload now reports
   4,909 rejected and 0 failed (1,182 + 3,727).

Do not quote the latency or pool columns of this run. Its TPS, success counts and invariant results are valid; the workload and
the outcome counts are reproducible (see `docs/performance/performance-report.md`).
