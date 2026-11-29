-- ALT Bank | DEMO SEED (dev / test-api profiles only - never loaded with the prod profile).
-- All data is synthetic. Passwords are hashed with BCrypt (pgcrypto) at seed time.
CREATE EXTENSION IF NOT EXISTS pgcrypto;

INSERT INTO customer (customer_number, first_name, last_name, email, phone) VALUES
 ('CUST100001', 'Alice', 'Sharma', 'alice@example.test', '+91 90000 00001'),
 ('CUST100002', 'Bob',   'Verma',  'bob@example.test',   '+91 90000 00002'),
 ('CUST100003', 'Carol', 'Iyer',   'carol@example.test', '+91 90000 00003');
SELECT setval('customer_number_seq', 100010);

INSERT INTO account (account_number, customer_id, account_type, balance, status)
SELECT v.no, c.id, v.typ, v.bal, v.st
FROM (VALUES
  ('ALT1000000001', 'CUST100001', 'SAVINGS', 10000.00, 'ACTIVE'),   -- concurrency demo: Rs 10,000
  ('ALT1000000002', 'CUST100001', 'CURRENT', 50000.00, 'ACTIVE'),
  ('ALT1000000003', 'CUST100002', 'SAVINGS', 25000.00, 'ACTIVE'),
  ('ALT1000000004', 'CUST100002', 'SAVINGS',  5000.00, 'INACTIVE'), -- inactive-account demo
  ('ALT1000000005', 'CUST100003', 'SAVINGS', 100000.00, 'ACTIVE'),
  ('ALT1000000006', 'CUST100003', 'CURRENT',  2500.00, 'ACTIVE')
) AS v(no, cn, typ, bal, st)
JOIN customer c ON c.customer_number = v.cn;
SELECT setval('account_number_seq', 1000000020);

-- DEMO CREDENTIALS (documented in README; dev profile only)
INSERT INTO app_user (username, password_hash, role, customer_id)
SELECT v.u, crypt(v.p, gen_salt('bf', 10)), v.r, c.id
FROM (VALUES
  ('admin',    'Admin@AltBank1',    'ADMIN',         NULL),
  ('employee', 'Employee@AltBank1', 'BANK_EMPLOYEE', NULL),
  ('auditor',  'Auditor@AltBank1',  'AUDITOR',       NULL),
  ('alice',    'Alice@AltBank1',    'CUSTOMER',      'CUST100001'),
  ('bob',      'Bob@AltBank1',      'CUSTOMER',      'CUST100002'),
  ('carol',    'Carol@AltBank1',    'CUSTOMER',      'CUST100003')
) AS v(u, p, r, cn)
LEFT JOIN customer c ON c.customer_number = v.cn;
