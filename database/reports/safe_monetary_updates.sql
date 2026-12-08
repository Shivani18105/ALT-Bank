-- Reference only (not loaded by the app): the transactional SQL pattern used for money movement.
-- Pessimistic locking, deterministic order (lower account id first), then guarded updates.
BEGIN;
  SELECT id, balance, status, currency FROM account WHERE id = 1 FOR UPDATE;   -- lower id first
  SELECT id, balance, status, currency FROM account WHERE id = 2 FOR UPDATE;   -- then higher id
  UPDATE account SET balance = balance - 500.00, version = version + 1, updated_at = now()
   WHERE id = 1 AND balance >= 500.00;                                          -- 0 rows => abort
  UPDATE account SET balance = balance + 500.00, version = version + 1, updated_at = now()
   WHERE id = 2;
COMMIT;
