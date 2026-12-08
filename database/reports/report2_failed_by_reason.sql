-- Report 2: Failed and rejected transactions grouped by reason.
-- Params: 1 = from (timestamptz, inclusive), 2 = to (timestamptz, exclusive)
SELECT t.status,
       ft.error_category,
       t.failure_reason,
       COUNT(*)                     AS occurrences,
       COALESCE(SUM(t.amount), 0)   AS total_requested_amount,
       MIN(t.created_at)            AS first_seen,
       MAX(t.created_at)            AS last_seen
FROM bank_transaction t
LEFT JOIN failed_transaction ft ON ft.transaction_ref = t.id
WHERE t.status IN ('FAILED', 'REJECTED')
  AND t.created_at >= ? AND t.created_at < ?
GROUP BY t.status, ft.error_category, t.failure_reason
ORDER BY occurrences DESC, t.status, ft.error_category
