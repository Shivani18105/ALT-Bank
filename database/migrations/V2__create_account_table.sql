-- ALT Bank | V2: accounts and balances
CREATE SEQUENCE account_number_seq START 1000000001;

CREATE TABLE account (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_number VARCHAR(20)   NOT NULL,
    customer_id    BIGINT        NOT NULL REFERENCES customer (id),
    account_type   VARCHAR(10)   NOT NULL,
    balance        NUMERIC(19,2) NOT NULL DEFAULT 0,
    currency       CHAR(3)       NOT NULL DEFAULT 'INR',
    status         VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',
    version        BIGINT        NOT NULL DEFAULT 0,   -- bumped on every balance change (audit aid)
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_account_number UNIQUE (account_number),
    -- Last line of defence: even a buggy code path cannot persist a negative balance.
    CONSTRAINT ck_account_balance_non_negative CHECK (balance >= 0),
    CONSTRAINT ck_account_number_format CHECK (account_number ~ '^ALT[0-9A-Z]{6,16}$'),
    CONSTRAINT ck_account_type   CHECK (account_type IN ('SAVINGS', 'CURRENT')),
    CONSTRAINT ck_account_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'CLOSED')),
    CONSTRAINT ck_account_currency CHECK (currency ~ '^[A-Z]{3}$')
);
CREATE INDEX ix_account_customer ON account (customer_id);
