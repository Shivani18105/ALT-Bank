# ALT Bank — Architecture

```mermaid
flowchart TB
  subgraph Clients
    UI[Web UI] --- ATM[ATM / Mobile / Branch / Internet clients]
  end
  Clients -->|HTTPS + JWT| SEC
  subgraph App[ALT Bank Spring Boot application]
    SEC[Security chain: CorrelationId, JWT filter, RateLimit, headers/CORS]
    CTRL[Controllers + DTO validation]
    SVC[Services: AccessPolicy, idempotency-key resolution, reports]
    EXEC[TransactionExecutionService]
    POOL[[BoundedWorkerPool: N threads + bounded queue]]
    PROC[TransactionProcessor: one DB tx per request]
    REPO[JDBC repositories]
    SEC --> CTRL --> SVC --> EXEC --> POOL --> PROC --> REPO
    EH[GlobalExceptionHandler] -.-> CTRL
    LOG[SLF4J/Logback JSON + MDC] -.-> PROC
    MET[Micrometer / Prometheus] -.-> PROC
  end
  REPO -->|HikariCP| PG[(PostgreSQL 16)]
  PG --- T1[customer, account]
  PG --- T2[bank_transaction UNIQUE transaction_id]
  PG --- T3[transaction_audit append-only, failed_transaction]
  PERF[PerformanceRunner profile perf] --> PROC
  FLY[Flyway migrations] --> PG
```

## Money-movement sequence
```mermaid
sequenceDiagram
  participant C as Client
  participant W as Worker thread
  participant DB as PostgreSQL
  C->>W: POST transfer (transactionId)
  W->>DB: BEGIN
  W->>DB: INSERT bank_transaction ... ON CONFLICT DO NOTHING
  alt duplicate (no row returned)
    W->>DB: SELECT stored outcome
    W-->>C: stored result (Idempotent-Replay)
  else first request
    W->>DB: SELECT ... FOR UPDATE (lower id, then higher id)
    W->>DB: guarded UPDATE debit / UPDATE credit
    W->>DB: UPDATE status + INSERT audit
    W->>DB: COMMIT
    W-->>C: SUCCESS (only after commit)
  end
```
Layering: Controller → Service → Domain/Transaction engine → Repository → PostgreSQL. Packages: `config, security, controller, service, domain, transaction, repository, dto, exception, logging, metrics, reporting, performance`.
