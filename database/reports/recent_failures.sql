-- Most recent failed/rejected transactions. Params: 1 = limit
SELECT t.transaction_id, t.type, t.status, t.amount, t.channel, t.error_category, t.failure_reason, t.created_at
FROM bank_transaction t
WHERE t.status IN ('FAILED', 'REJECTED')
ORDER BY t.created_at DESC
LIMIT ?
