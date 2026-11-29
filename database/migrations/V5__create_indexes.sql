-- ALT Bank | V5: workload-driven indexes. Rationale for each: docs/design/design-note.md (section 7).
-- Already present through constraints: uq_bank_transaction_txn_id (idempotency lookup), uq_account_number,
-- uq_customer_number, uq_app_user_username, uq_failed_transaction_ref, ix_account_customer.

-- Account statement / recent history / reports 1, 4, 5 (source leg)
CREATE INDEX ix_txn_source_created ON bank_transaction (source_account_id, created_at DESC)
    WHERE source_account_id IS NOT NULL;
-- Same for the destination leg
CREATE INDEX ix_txn_dest_created ON bank_transaction (destination_account_id, created_at DESC)
    WHERE destination_account_id IS NOT NULL;
-- Report 2 + admin "recent failures": only the (small) failed/rejected slice is indexed
CREATE INDEX ix_txn_unsuccessful_created ON bank_transaction (created_at DESC)
    INCLUDE (error_category) WHERE status IN ('FAILED', 'REJECTED');
-- Report 3: daily amount by type, index-only scan over SUCCESS rows
CREATE INDEX ix_txn_success_processed ON bank_transaction (processed_at, type)
    INCLUDE (amount) WHERE status = 'SUCCESS';
-- FK index: audit lookup per transaction
CREATE INDEX ix_audit_txn ON transaction_audit (transaction_ref, id);
