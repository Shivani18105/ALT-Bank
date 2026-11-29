-- ALT Bank | V3: transaction requests and outcomes (logical TRANSACTION table)
-- "transaction" is a SQL keyword, so the physical table is bank_transaction.
CREATE TABLE bank_transaction (
    id                     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id         VARCHAR(64)   NOT NULL,          -- business idempotency key
    type                   VARCHAR(12)   NOT NULL,
    -- Account numbers exactly as submitted (so rejected requests for unknown accounts stay auditable)
    source_account_no      VARCHAR(20),
    destination_account_no VARCHAR(20),
    -- Resolved FKs, filled once the accounts were found and locked
    source_account_id      BIGINT REFERENCES account (id),
    destination_account_id BIGINT REFERENCES account (id),
    amount                 NUMERIC(19,4),                   -- as requested; NULL if absent/unrepresentable
    currency               CHAR(3)       NOT NULL,
    status                 VARCHAR(10)   NOT NULL,
    channel                VARCHAR(20)   NOT NULL,
    error_category         VARCHAR(40),
    failure_reason         VARCHAR(200),
    requested_by           VARCHAR(254)  NOT NULL,
    correlation_id         VARCHAR(64),
    processed_by_thread    VARCHAR(80),
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    processed_at           TIMESTAMPTZ,
    duration_ms            BIGINT,
    CONSTRAINT uq_bank_transaction_txn_id UNIQUE (transaction_id),
    CONSTRAINT ck_txn_type    CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER')),
    CONSTRAINT ck_txn_status  CHECK (status IN ('RECEIVED', 'PROCESSING', 'SUCCESS', 'FAILED', 'REJECTED')),
    CONSTRAINT ck_txn_channel CHECK (channel IN ('ATM', 'INTERNET_BANKING', 'MOBILE_BANKING', 'BRANCH', 'SYSTEM')),
    CONSTRAINT ck_txn_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_txn_duration CHECK (duration_ms IS NULL OR duration_ms >= 0),
    CONSTRAINT ck_txn_shape CHECK (
           (type = 'DEPOSIT'    AND destination_account_no IS NOT NULL AND source_account_no IS NULL)
        OR (type = 'WITHDRAWAL' AND source_account_no IS NOT NULL AND destination_account_no IS NULL)
        OR (type = 'TRANSFER'   AND source_account_no IS NOT NULL AND destination_account_no IS NOT NULL)),
    -- A SUCCESS row always carries a valid positive 2-decimal amount.
    CONSTRAINT ck_txn_success_amount CHECK (status <> 'SUCCESS' OR (amount IS NOT NULL AND amount > 0 AND amount = round(amount, 2))),
    -- Every FAILED / REJECTED row carries a category and a reason.
    CONSTRAINT ck_txn_failure_reason CHECK (status NOT IN ('FAILED', 'REJECTED') OR (error_category IS NOT NULL AND failure_reason IS NOT NULL)),
    CONSTRAINT ck_txn_success_clean CHECK (status <> 'SUCCESS' OR (error_category IS NULL AND failure_reason IS NULL))
);
