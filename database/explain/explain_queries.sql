-- EXPLAIN (ANALYZE, BUFFERS) for the important queries. Run: scripts/run-explain.sh
-- 1. Idempotency lookup (unique index)
EXPLAIN (ANALYZE, BUFFERS) SELECT id, status FROM bank_transaction WHERE transaction_id = 'PERF00000132';

-- 2. Account statement: union of two partial composite indexes
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, transaction_id, created_at FROM (
  SELECT id, transaction_id, created_at FROM bank_transaction WHERE source_account_id = 1
  UNION ALL
  SELECT id, transaction_id, created_at FROM bank_transaction WHERE destination_account_id = 1) s
ORDER BY created_at DESC LIMIT 20;

-- 3. Report 2: failed transactions grouped by reason
EXPLAIN (ANALYZE, BUFFERS)
SELECT t.status, ft.error_category, t.failure_reason, COUNT(*) FROM bank_transaction t
LEFT JOIN failed_transaction ft ON ft.transaction_ref = t.id
WHERE t.status IN ('FAILED','REJECTED') AND t.created_at >= now() - interval '30 days'
GROUP BY 1,2,3 ORDER BY 4 DESC;

-- 4. Report 3: daily amount by type (index-only scan candidate)
EXPLAIN (ANALYZE, BUFFERS)
SELECT (processed_at AT TIME ZONE 'UTC')::date, type, COUNT(*), SUM(amount)
FROM bank_transaction WHERE status = 'SUCCESS' AND processed_at >= now() - interval '30 days' GROUP BY 1,2;

-- 5. Report 1: top 10 accounts (join + aggregate over both legs)
EXPLAIN (ANALYZE, BUFFERS)
WITH legs AS (
 SELECT source_account_id AS account_id, amount FROM bank_transaction WHERE status='SUCCESS' AND source_account_id IS NOT NULL
 UNION ALL
 SELECT destination_account_id, amount FROM bank_transaction WHERE status='SUCCESS' AND destination_account_id IS NOT NULL)
SELECT a.account_number, COUNT(*), SUM(l.amount) FROM legs l JOIN account a ON a.id = l.account_id
GROUP BY a.account_number ORDER BY 3 DESC LIMIT 10;

-- 6. Same as 4 but with the supporting index disabled for comparison (run inside a transaction)
BEGIN;
DROP INDEX ix_txn_success_processed;
EXPLAIN (ANALYZE, BUFFERS)
SELECT (processed_at AT TIME ZONE 'UTC')::date, type, COUNT(*), SUM(amount)
FROM bank_transaction WHERE status = 'SUCCESS' AND processed_at >= now() - interval '30 days' GROUP BY 1,2;
ROLLBACK;

