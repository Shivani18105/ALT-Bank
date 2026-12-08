-- Report 3: Daily successful transaction amount by transaction type (UTC days).
-- Params: 1 = from (timestamptz, inclusive), 2 = to (timestamptz, exclusive)
SELECT (t.processed_at AT TIME ZONE 'UTC')::date AS day,
       t.type,
       COUNT(*)      AS transaction_count,
       SUM(t.amount) AS total_amount,
       AVG(t.amount) AS average_amount
FROM bank_transaction t
WHERE t.status = 'SUCCESS'
  AND t.processed_at >= ? AND t.processed_at < ?
GROUP BY 1, 2
ORDER BY day DESC, t.type
