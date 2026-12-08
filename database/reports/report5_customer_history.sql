-- Report 5: Complete transaction history for a customer (all accounts, either leg).
-- Params: 1 = customer_number, 2 = customer_number, 3 = limit, 4 = offset
SELECT h.transaction_id, h.type, h.status, h.amount, h.currency, h.channel,
       h.source_account_no, h.destination_account_no, h.error_category, h.failure_reason,
       h.created_at, h.processed_at, h.duration_ms
FROM (
    SELECT t.* FROM bank_transaction t
    WHERE t.source_account_id IN (SELECT a.id FROM account a JOIN customer c ON c.id = a.customer_id WHERE c.customer_number = ?)
    UNION
    SELECT t.* FROM bank_transaction t
    WHERE t.destination_account_id IN (SELECT a.id FROM account a JOIN customer c ON c.id = a.customer_id WHERE c.customer_number = ?)
) h
ORDER BY h.created_at DESC, h.id DESC
LIMIT ? OFFSET ?
