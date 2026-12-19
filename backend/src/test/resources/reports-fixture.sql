-- Known data for ReportsIT (loaded by the test, also runnable by hand with psql against a scratch database).
-- 3 customers, 4 accounts, 13 transactions with fixed timestamps (UTC unless stated).
-- Transaction tables are emptied first so the five global reports see ONLY this data.
TRUNCATE transaction_audit, failed_transaction, bank_transaction RESTART IDENTITY;
DELETE FROM account  WHERE account_number LIKE 'ALTRPT%';
DELETE FROM customer WHERE customer_number LIKE 'CUSTRPT%';

INSERT INTO customer (customer_number, first_name, last_name, email) VALUES
  ('CUSTRPT01', 'Asha',   'Rao',   'rpt01@fixture.test'),
  ('CUSTRPT02', 'Bala',   'Iyer',  'rpt02@fixture.test'),
  ('CUSTRPT03', 'Chitra', 'Nair',  'rpt03@fixture.test');

INSERT INTO account (account_number, customer_id, account_type, balance) VALUES
  ('ALTRPT0001', (SELECT id FROM customer WHERE customer_number = 'CUSTRPT01'), 'SAVINGS', 0),
  ('ALTRPT0002', (SELECT id FROM customer WHERE customer_number = 'CUSTRPT01'), 'CURRENT', 0),
  ('ALTRPT0003', (SELECT id FROM customer WHERE customer_number = 'CUSTRPT02'), 'SAVINGS', 0),
  ('ALTRPT0004', (SELECT id FROM customer WHERE customer_number = 'CUSTRPT03'), 'SAVINGS', 0);

-- helper: account id by number
CREATE TEMP TABLE rpt_acc AS SELECT account_number, id FROM account WHERE account_number LIKE 'ALTRPT%';

INSERT INTO bank_transaction (transaction_id, type, source_account_no, destination_account_no, source_account_id,
        destination_account_id, amount, currency, status, channel, error_category, failure_reason, requested_by,
        created_at, processed_at)
SELECT v.txn, v.type, v.src, v.dst, s.id, d.id, v.amount, 'INR', v.status, 'BRANCH', v.cat, v.reason, 'fixture',
       v.created::timestamptz, v.processed::timestamptz
FROM (VALUES
  ('RPT-T01','DEPOSIT',   NULL,        'ALTRPT0001', 1000.00, 'SUCCESS',  NULL, NULL, '2026-03-01 10:00:00+00', '2026-03-01 10:00:00+00'),
  ('RPT-T02','DEPOSIT',   NULL,        'ALTRPT0003',  500.00, 'SUCCESS',  NULL, NULL, '2026-03-01 11:00:00+00', '2026-03-01 11:00:00+00'),
  ('RPT-T03','WITHDRAWAL','ALTRPT0001', NULL,         200.00, 'SUCCESS',  NULL, NULL, '2026-03-01 12:00:00+00', '2026-03-01 12:00:00+00'),
  ('RPT-T04','TRANSFER',  'ALTRPT0001','ALTRPT0003',  300.00, 'SUCCESS',  NULL, NULL, '2026-03-02 09:00:00+00', '2026-03-02 09:00:00+00'),
  ('RPT-T05','TRANSFER',  'ALTRPT0003','ALTRPT0002',  100.00, 'SUCCESS',  NULL, NULL, '2026-03-02 10:00:00+00', '2026-03-02 10:00:00+00'),
  ('RPT-T06','DEPOSIT',   NULL,        'ALTRPT0002',   50.00, 'SUCCESS',  NULL, NULL, '2026-03-02 11:00:00+00', '2026-03-02 11:00:00+00'),
  ('RPT-T07','WITHDRAWAL','ALTRPT0003', NULL,          50.00, 'SUCCESS',  NULL, NULL, '2026-03-02 12:00:00+00', '2026-03-02 12:00:00+00'),
  ('RPT-T08','WITHDRAWAL','ALTRPT0001', NULL,        5000.00, 'REJECTED', 'INSUFFICIENT_BALANCE', 'Insufficient balance for this transaction.', '2026-03-02 13:00:00+00', '2026-03-02 13:00:00+00'),
  ('RPT-T09','WITHDRAWAL','ALTRPT0003', NULL,        9000.00, 'REJECTED', 'INSUFFICIENT_BALANCE', 'Insufficient balance for this transaction.', '2026-03-02 14:00:00+00', '2026-03-02 14:00:00+00'),
  ('RPT-T10','DEPOSIT',   NULL,        'ALTRPT9999',   10.00, 'REJECTED', 'ACCOUNT_NOT_FOUND',     'Account not found.',                         '2026-03-02 15:00:00+00', '2026-03-02 15:00:00+00'),
  ('RPT-T11','DEPOSIT',   NULL,        'ALTRPT0002',   25.00, 'FAILED',   'PROCESSING_ERROR',      'Transaction could not be processed due to an internal error.', '2026-03-03 08:00:00+00', '2026-03-03 08:00:00+00'),
  -- 23:30 at UTC-05:00 = 04:30 UTC on 4 March: exercises the UTC day bucketing and the exclusive upper bound
  ('RPT-T12','DEPOSIT',   NULL,        'ALTRPT0001',   10.00, 'SUCCESS',  NULL, NULL, '2026-03-04 04:29:59+00', '2026-03-03 23:30:00-05'),
  -- transfer between two accounts of the SAME customer: Report 5 must list it once (UNION), Report 1/4 count both legs
  ('RPT-T13','TRANSFER',  'ALTRPT0001','ALTRPT0002',   20.00, 'SUCCESS',  NULL, NULL, '2026-03-03 09:00:00+00', '2026-03-03 09:00:00+00')
) AS v(txn, type, src, dst, amount, status, cat, reason, created, processed)
LEFT JOIN rpt_acc s ON s.account_number = v.src
LEFT JOIN rpt_acc d ON d.account_number = v.dst;

INSERT INTO failed_transaction (transaction_ref, error_category, reason)
SELECT id, error_category, failure_reason FROM bank_transaction WHERE status IN ('FAILED', 'REJECTED');

DROP TABLE rpt_acc;
