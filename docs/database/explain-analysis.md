# EXPLAIN ANALYZE findings

Captured against `altbank_perf` after the 50,000-transaction benchmark. Plans are in `docs/database/explain-output.txt`. Times below are the measured execution times from that capture and can vary between runs.

| # | Query | Observed plan | Actual rows | Buffers (shared) | Execution time |
|---:|---|---|---:|---:|---:|
| 1 | Idempotency lookup by transaction ID | Index Scan using `uq_bank_transaction_txn_id`; matched `PERF00000132` | 1 | 4 hits | 0.126 ms |
| 2 | Account statement, two legs ordered by creation time | Bitmap Index Scans using `ix_txn_dest_created` and `ix_txn_source_created`; Parallel Append and Gather Merge; top-N sort for the 20 newest rows | 20 returned; 685 destination and 621 source matches | 1,053 hits | 16.596 ms |
| 3 | Failed transactions grouped by reason | Index Scan using `ix_txn_unsuccessful_created`; Hash Left Join to a sequential scan of `failed_transaction`; HashAggregate and small sort | 4,911 joined rows; 5 groups | 4,947 hits | 11.209 ms |
| 4 | Daily successful amount by type | Sequential Scan on `bank_transaction`, then quicksort and GroupAggregate; the planner did not use `ix_txn_success_processed` | 44,839 rows matched; 3 groups | 1,278 hits | 43.167 ms |
| 5 | Top 10 accounts by successful transaction amount | Sequential scans for both transaction legs; Append, Hash Join to `account`, HashAggregate, and top-N heapsort | 55,728 legs; 990 account groups; 10 returned | 2,582 hits | 48.433 ms |
| 6 | Query 4 with `ix_txn_success_processed` dropped in a transaction | Sequential Scan, quicksort, and GroupAggregate; the transaction is rolled back afterward | 44,839 rows matched; 3 groups | 1,272 hits | 45.213 ms |

## Interpretation

- The transaction ID lookup returned a real row and used its unique index. The measured execution was 0.126 ms with four shared-buffer hits.
- The account statement plan used both account-leg indexes. PostgreSQL combined the results in parallel and used a top-N sort to return the newest 20 rows; it did not sort the full result set.
- The failure report used the partial unsuccessful-transaction index. PostgreSQL scanned `failed_transaction` and built a hash table for the join; that table contained 4,911 rows in this run.
- For the daily summary, the planner chose a sequential scan even with `ix_txn_success_processed` available. It read 44,839 qualifying rows and sorted them for grouping. Dropping the index for Query 6 still produced a sequential scan. The observed times (43.167 ms with the index present and 45.213 ms without it) are close, so this run does not demonstrate a measurable benefit from that index for this data size and query selectivity.
- The top-accounts report also used sequential scans for both transaction legs, then a hash join and aggregate. It processed 55,728 account legs and used a top-N sort for the final 10 rows.

Query 6 runs between `BEGIN` and `ROLLBACK`; the index is restored when the transaction rolls back. These plans describe this dataset and PostgreSQL run only. Planner choices can change with table size, statistics, cache state, and selectivity.
