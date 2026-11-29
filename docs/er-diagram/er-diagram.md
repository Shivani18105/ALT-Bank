# ALT Bank — ER Diagram

```mermaid
erDiagram
  CUSTOMER ||--o{ ACCOUNT : owns
  CUSTOMER ||--o{ APP_USER : "logs in as (customers only)"
  ACCOUNT  ||--o{ BANK_TRANSACTION : "source of"
  ACCOUNT  ||--o{ BANK_TRANSACTION : "destination of"
  BANK_TRANSACTION ||--|{ TRANSACTION_AUDIT : "state changes"
  BANK_TRANSACTION ||--o| FAILED_TRANSACTION : "failure detail"

  CUSTOMER { bigint id PK
    varchar customer_number UK
    varchar first_name
    varchar last_name
    varchar email UK
    varchar status }
  APP_USER { bigint id PK
    varchar username UK
    varchar password_hash
    varchar role
    bigint customer_id FK
    int failed_login_attempts
    timestamptz locked_until }
  ACCOUNT { bigint id PK
    varchar account_number UK
    bigint customer_id FK
    numeric balance "CHECK >= 0"
    char currency
    varchar status
    bigint version }
  BANK_TRANSACTION { bigint id PK
    varchar transaction_id UK "idempotency key"
    varchar type
    varchar source_account_no
    varchar destination_account_no
    bigint source_account_id FK
    bigint destination_account_id FK
    numeric amount
    varchar status
    varchar channel
    varchar error_category
    varchar failure_reason
    varchar requested_by
    varchar correlation_id
    bigint duration_ms }
  TRANSACTION_AUDIT { bigint id PK
    bigint transaction_ref FK
    varchar previous_status
    varchar new_status
    varchar reason
    varchar actor
    varchar thread_name
    bigint duration_ms
    varchar correlation_id }
  FAILED_TRANSACTION { bigint id PK
    bigint transaction_ref FK,UK
    varchar error_category
    varchar reason
    varchar technical_detail }
```
Logical `TRANSACTION` of the assignment = physical `bank_transaction` (TRANSACTION is a SQL keyword). Account numbers as submitted are kept in `*_account_no` so rejected requests for unknown accounts remain auditable; this small, deliberate denormalisation is the only one.
