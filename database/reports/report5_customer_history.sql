-- Report 5: Complete transaction history for a customer (all accounts, either leg), newest first, paged.
-- Params: 1 = customer_number, 2 = limit, 3 = offset
-- A transaction touching the customer on both legs (transfer between two of their accounts) is listed once:
-- the second branch excludes rows already returned by the first. This is equivalent to the earlier UNION of the two
-- branches but needs no sort/de-duplication of the wide rows (measured: docs/database/explain-analysis.md, section 5).
WITH acc AS (
    SELECT a.id FROM account a JOIN customer c ON c.id = a.customer_id WHERE c.customer_number = ?
)
SELECT h.transaction_id, h.type, h.status, h.amount, h.currency, h.channel,
       h.source_account_no, h.destination_account_no, h.error_category, h.failure_reason,
       h.created_at, h.processed_at, h.duration_ms
FROM (
    SELECT t.* FROM bank_transaction t
    WHERE t.source_account_id IN (SELECT id FROM acc)
    UNION ALL
    SELECT t.* FROM bank_transaction t
    WHERE t.destination_account_id IN (SELECT id FROM acc)
      AND (t.source_account_id IS NULL OR t.source_account_id NOT IN (SELECT id FROM acc))
) h
ORDER BY h.created_at DESC, h.id DESC
LIMIT ? OFFSET ?
