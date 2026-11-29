-- ALT Bank | V4: immutable audit trail and failure investigation data
CREATE TABLE transaction_audit (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_ref  BIGINT       NOT NULL REFERENCES bank_transaction (id),
    event_type       VARCHAR(30)  NOT NULL DEFAULT 'STATE_CHANGE',
    previous_status  VARCHAR(10),
    new_status       VARCHAR(10)  NOT NULL,
    reason           VARCHAR(200),
    actor            VARCHAR(254) NOT NULL,
    channel          VARCHAR(20)  NOT NULL,
    thread_name      VARCHAR(80),
    duration_ms      BIGINT,
    correlation_id   VARCHAR(64),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_audit_new_status CHECK (new_status IN ('RECEIVED', 'PROCESSING', 'SUCCESS', 'FAILED', 'REJECTED')),
    CONSTRAINT ck_audit_prev_status CHECK (previous_status IS NULL OR previous_status IN ('RECEIVED', 'PROCESSING', 'SUCCESS', 'FAILED', 'REJECTED'))
);

-- Audit rows can never be changed or removed through SQL UPDATE/DELETE.
CREATE FUNCTION prevent_audit_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'transaction_audit is append-only (% blocked)', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_immutable
    BEFORE UPDATE OR DELETE ON transaction_audit
    FOR EACH ROW EXECUTE FUNCTION prevent_audit_mutation();

CREATE TABLE failed_transaction (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_ref  BIGINT       NOT NULL REFERENCES bank_transaction (id),
    error_category   VARCHAR(40)  NOT NULL,
    reason           VARCHAR(200) NOT NULL,
    technical_detail VARCHAR(500),          -- internal only, never returned by the API
    thread_name      VARCHAR(80),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_failed_transaction_ref UNIQUE (transaction_ref)
);
