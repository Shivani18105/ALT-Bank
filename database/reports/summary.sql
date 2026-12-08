-- Admin dashboard summary.
SELECT (SELECT COUNT(*) FROM customer) AS total_customers,
       (SELECT COUNT(*) FROM account)  AS total_accounts,
       COUNT(*)                                                       AS total_transactions,
       COUNT(*) FILTER (WHERE status = 'SUCCESS')                     AS successful,
       COUNT(*) FILTER (WHERE status = 'FAILED')                      AS failed,
       COUNT(*) FILTER (WHERE status = 'REJECTED')                    AS rejected,
       COALESCE(SUM(amount) FILTER (WHERE status = 'SUCCESS'), 0)     AS successful_volume
FROM bank_transaction
