-- Report 1: Top 10 accounts by transaction volume (successful movements; both legs of a transfer count).
-- Params: none
WITH legs AS (
    SELECT source_account_id AS account_id, amount
    FROM bank_transaction
    WHERE status = 'SUCCESS' AND source_account_id IS NOT NULL
    UNION ALL
    SELECT destination_account_id, amount
    FROM bank_transaction
    WHERE status = 'SUCCESS' AND destination_account_id IS NOT NULL
)
SELECT a.account_number,
       c.customer_number,
       COUNT(*)      AS transaction_count,
       SUM(l.amount) AS total_amount
FROM legs l
JOIN account  a ON a.id = l.account_id
JOIN customer c ON c.id = a.customer_id
GROUP BY a.account_number, c.customer_number
ORDER BY total_amount DESC, transaction_count DESC, a.account_number
LIMIT 10
