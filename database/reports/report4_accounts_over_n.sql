-- Report 4: Accounts with more than N transactions (any status, both legs).
-- Params: 1 = N
WITH legs AS (
    SELECT source_account_id AS account_id FROM bank_transaction WHERE source_account_id IS NOT NULL
    UNION ALL
    SELECT destination_account_id          FROM bank_transaction WHERE destination_account_id IS NOT NULL
)
SELECT a.account_number,
       c.customer_number,
       COUNT(*) AS transaction_count
FROM legs l
JOIN account  a ON a.id = l.account_id
JOIN customer c ON c.id = a.customer_id
GROUP BY a.account_number, c.customer_number
HAVING COUNT(*) > ?
ORDER BY transaction_count DESC, a.account_number
