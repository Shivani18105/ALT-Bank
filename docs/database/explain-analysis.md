# EXPLAIN ANALYZE findings

**What was analysed.** The five required reports use the *shipped* SQL files in `database/reports/` (only the JDBC `?`
placeholders become `$1, $2 ...` in a `PREPARE`); two hot-path queries of the engine itself are added. Every capture is
produced by `scripts/run-explain.sh`, which runs `VACUUM (ANALYZE)` first, so planner statistics and the visibility map
are current. Raw plans: [`explain-output.txt`](explain-output.txt). The Report 3 index decision rests on
[`report3-index-experiment.txt`](report3-index-experiment.txt) (`scripts/report3-index-experiment.sh`).

**Where the numbers come from.** PostgreSQL 16.16 (Ubuntu package) on a 1-vCPU, 4 GB review sandbox, on the database left by the
50,000-transaction benchmark run (49,750 rows in `bank_transaction`, 1,000 accounts, 99,219 audit rows). They are NOT from
the author's machine; run `scripts/run-explain.sh` after `scripts/run-perf.sh` to refresh them there. Timings on this
single-core VM vary by roughly ±20 % between captures (for example Report 5: 41 ms and 49 ms in two captures); the plan shapes
and buffer counts are stable and are the more reliable evidence.

| # | Query | Plan observed | Buffers (shared hit) | Execution time |
|---:|---|---|---:|---:|
| 1 | Report 1: top 10 accounts by volume | Parallel Seq Scan on `bank_transaction` (both legs) → Hash Join `account` → Partial/Finalize HashAggregate → top-N sort. Aggregates every successful row, so a full scan is the right plan | 2,868 | ~60 ms |
| 2 | Report 2: failed/rejected by reason | Index Scan `ix_txn_unsuccessful_created` (partial index, 4,916 matching rows) → Hash Left Join `failed_transaction` → HashAggregate | 4,973 | ~6 ms |
| 3 | Report 3: daily amount by type | **Index Only Scan** `ix_txn_success_processed`, `Heap Fetches: 0` → Sort → GroupAggregate | 242 | ~23 ms |
| 4 | Report 4: accounts with more than N (N=100) | Index Only Scans on `ix_txn_source_created` and `ix_txn_dest_created` (`Heap Fetches: 0`) → Append → Hash Join → HashAggregate with HAVING filter | 382 | ~25 ms |
| 5 | Report 5: customer history (busiest customer, 100 rows) | two index-less branches (this customer owns all 1,000 accounts, so Seq Scans are correct) → Append (`UNION ALL`) → top-N heapsort; **no disk sort** | 2,702 | ~41–49 ms |
| 6 | Engine: idempotency lookup by `transaction_id` | Index Scan `uq_bank_transaction_txn_id`, 1 row | 4 | ~0.3 ms |
| 7 | Engine: account statement, busiest account, 20 rows | Bitmap Index Scans `ix_txn_dest_created` (685 rows) + `ix_txn_source_created` (621 rows) → Append → top-N sort | 1,070 | ~10 ms |

Observations:
* Hot-path lookup (6) is a single unique-index probe, which is what makes the idempotency claim step cheap.
* Reports 2, 3 and 4 are served from narrow (partial or covering) indexes; 3 and 4 never touch the table (`Heap Fetches: 0`).
* Report 1 scans the whole table by nature (an aggregate over all successful rows); at 50,000 rows it costs ~60 ms. At much larger
  scale a summary table or materialized view would be the next step. That is a design option, not something measured here.
* The benchmark leaves ALL rows within one day, and one customer owning every account; plans for narrow date windows and for
  typical 2-account customers are measured separately below.

## Report 3 index `ix_txn_success_processed` — decision: KEEP, with evidence

The earlier capture (author's run, 2026-12-07) found a sequential scan with and without the index (43.2 ms vs 45.2 ms) and
concluded the index showed no benefit. That capture was taken **without `VACUUM`**: an index-only scan needs the visibility
map, which a freshly bulk-loaded table does not have yet, so the planner could not choose it. After `VACUUM (ANALYZE)` the same
shipped query uses the index (row 3 of the table above: `Index Only Scan`, 242 buffers instead of 1,317).

A single day of data cannot show the value of a date-range index, so the experiment redistributes the same 44,834 successful rows
over 91 days, vacuums, and compares the shipped Report 3 with and without the index (dropped inside a transaction that is rolled
back; best of 3 runs; [`report3-index-experiment.txt`](report3-index-experiment.txt)):

| Window | With index | Without index | Plan with index | Buffers with / without |
|---|---:|---:|---|---:|
| last 1 day | 0.28 ms | 6.63 ms (23x slower) | Index Only Scan | 10 / 3,299 |
| last 7 days | 1.96 ms | 8.48 ms (4.3x) | Index Only Scan | 58 / 3,299 |
| last 30 days | 8.63 ms | 15.80 ms (1.8x) | Index Only Scan | 231 / 3,299 |
| all 91 days | 33.4 ms | 28.5 ms | Seq Scan (planner ignores the index) | 3,299 / 3,299 |
| benchmark data, 1 day = whole table | 23–27 ms | 32 ms | Index Only Scan vs Seq Scan | 239 / 1,317 |

Cost of keeping it: a bulk `INSERT` of 50,000 rows into a copy of the table took 336 ms with the index and 285 ms without (≈ 1 µs
per row, against ~2 ms to process one transaction); the index is 7 MB for a 26 MB table. It is a *partial* index
(`WHERE status = 'SUCCESS'`), so rejected and failed rows do not pay for it.

Conclusion: the index is a clear win for date-windowed reporting (the realistic use of a *daily* report), neutral for a scan of the whole
history, and cheap to maintain, so it stays. Caveats: it only pays off with an up-to-date visibility map (autovacuum normally
maintains it; run `VACUUM` after bulk loads) and it does nothing for a report over the entire table. No migration changes
it. (`V5` is already applied on existing databases, and editing an applied Flyway migration would break its checksum.)

## Report 5 query rewrite (measured, equivalent)

The earlier Report 5 combined the two legs with `UNION`, which de-duplicates complete wide rows: for the busiest customer
the plan sorted 60,939 rows of 1.8 kB-wide tuples with an **external merge sort (10.8 MB spilled to disk)** just to remove
duplicates, 170 ms. The shipped query now uses `UNION ALL` and removes the only possible duplicates (a transfer between two of
the customer's own accounts) with an explicit exclusion in the second branch; the customer's accounts are resolved once in a CTE.
Equivalence was checked on real data in both directions with `EXCEPT ALL` (0 rows only-old, 0 rows only-new, identical ordering)
for three customers, and `ReportsIT` / the fixture include the same-customer transfer case.

| Customer (accounts) | rows | Old (UNION) | New (UNION ALL) |
|---|---:|---:|---:|
| 2 accounts | 2,603 | 19.0 ms | 18.2 ms (no measurable difference) |
| 10 accounts | 9,828 | 32.8 ms | 22.2 ms (-32 %) |
| 988 accounts | 40,534 | 104.9 ms | 45.2 ms (-57 %, no disk sort) |

The gain is real but moderate and mostly for customers with many accounts. The typical 2-account customer sees no difference.

## Reproduce
```bash
scripts/run-perf.sh                     # fills altbank_perf with 50,000 transactions
scripts/run-explain.sh                  # VACUUM ANALYZE + EXPLAIN (ANALYZE, BUFFERS) of the shipped SQL -> explain-output.txt
createdb -T altbank_perf altbank_exp    # scratch copy: the next script rewrites timestamps
PSQL="psql -h localhost -U altbank -d altbank_exp" scripts/report3-index-experiment.sh
```
Plans describe this dataset, PostgreSQL version and hardware only; planner choices change with table size, statistics, cache state and selectivity.

## Local Machine Results � 12 December 2026

**Environment:** PostgreSQL 16.16 running in Docker, using the `altbank_perf` database after the 50,000-transaction benchmark. These measurements were captured on the author's local machine using `scripts/run-explain.sh` after `VACUUM (ANALYZE)`. Execution times are specific to this environment and should not be directly compared with the review sandbox.

| # | Query | Actual execution time | Shared buffer hits | Observed plan |
|---:|---|---:|---:|---|
| 1 | Report 1: Top 10 accounts | 40.372 ms | 2,712 | Parallel Seq Scan, Hash Join, HashAggregate, top-N heapsort |
| 2 | Report 2: Failed/rejected transactions | 9.418 ms | 4,954 | Index Scan, Hash Left Join, HashAggregate |
| 3 | Report 3: Daily amount by type | 37.717 ms | 242 | Index Only Scan, Sort, GroupAggregate |
| 4 | Report 4: Accounts over N | 49.610 ms | 357 | Two Index Only Scans, Append, Hash Join, HashAggregate |
| 5 | Report 5: Customer history | 75.632 ms | 2,598 | Sequential Scans, Append, top-N heapsort |
| 6 | Engine: Idempotency lookup | 0.090 ms | 4 | Unique Index Scan |
| 7 | Engine: Account statement | 11.033 ms | 1,075 | Bitmap Index Scans, Parallel Append, top-N sort |

### Local execution-plan observations

1. **Report 1:** PostgreSQL used parallel sequential scans because the query aggregates successful transactions across the complete transaction table.

2. **Report 2:** The partial index `ix_txn_unsuccessful_created` efficiently located unsuccessful transactions. The query returned 4,910 matching records.

3. **Report 3:** PostgreSQL selected `ix_txn_success_processed` for an index-only scan. Heap Fetches were zero, demonstrating that the required data was available through the index.

4. **Report 4:** PostgreSQL used `ix_txn_source_created` and `ix_txn_dest_created` as index-only scans to retrieve both transaction legs. Heap Fetches were zero.

5. **Report 5:** The benchmark customer owned all 1,000 accounts, so sequential scans were reasonable for this dataset. The query used `UNION ALL` and top-N heapsort without a disk sort.

6. **Idempotency lookup:** PostgreSQL used the unique index `uq_bank_transaction_txn_id`. The actual execution time was 0.090 ms.

7. **Account statement:** PostgreSQL used bitmap index scans on the source and destination account indexes, followed by a top-N sort.

**Conclusion:** All seven local execution plans were captured successfully. PostgreSQL used indexes for selective queries and sequential scans for queries requiring broad table access. The plans demonstrate the database's query execution and indexing behaviour under the local 50,000-transaction benchmark dataset.

Raw local execution plans are available in `explain-output.txt`.

