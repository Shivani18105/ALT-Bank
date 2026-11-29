-- ALT Bank | V1: customer master and application users (authentication)
CREATE TABLE customer (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_number VARCHAR(20)  NOT NULL,
    first_name      VARCHAR(100) NOT NULL,
    last_name       VARCHAR(100) NOT NULL,
    email           VARCHAR(254) NOT NULL,
    phone           VARCHAR(20),
    status          VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_customer_number UNIQUE (customer_number),
    CONSTRAINT uq_customer_email  UNIQUE (email),
    CONSTRAINT ck_customer_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT ck_customer_number CHECK (customer_number ~ '^CUST[0-9A-Z]{4,16}$'),
    CONSTRAINT ck_customer_phone  CHECK (phone IS NULL OR phone ~ '^[+0-9 -]{7,20}$')
);
CREATE SEQUENCE customer_number_seq START 100001;

-- Credentials live apart from the customer master: staff users have no customer row.
CREATE TABLE app_user (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username              VARCHAR(254) NOT NULL,
    password_hash         VARCHAR(100) NOT NULL,   -- BCrypt only, never plaintext
    role                  VARCHAR(20)  NOT NULL,
    customer_id           BIGINT REFERENCES customer (id),
    enabled               BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_login_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    last_login_at         TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_app_user_username UNIQUE (username),
    CONSTRAINT ck_app_user_username_lower CHECK (username = lower(username)),
    CONSTRAINT ck_app_user_role CHECK (role IN ('CUSTOMER', 'BANK_EMPLOYEE', 'ADMIN', 'AUDITOR')),
    CONSTRAINT ck_app_user_customer_link CHECK ((role = 'CUSTOMER') = (customer_id IS NOT NULL)),
    CONSTRAINT ck_app_user_attempts CHECK (failed_login_attempts >= 0)
);
CREATE INDEX ix_app_user_customer ON app_user (customer_id) WHERE customer_id IS NOT NULL;
