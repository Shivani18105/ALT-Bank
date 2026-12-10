<!-- # ALT Bank — Architecture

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
Layering: Controller → Service → Domain/Transaction engine → Repository → PostgreSQL. Packages: `config, security, controller, service, domain, transaction, repository, dto, exception, logging, metrics, reporting, performance`. -->



## 🏗️ System Architecture

ALT Bank follows a modular-monolith architecture built using Spring Boot. The application separates security, controllers, services, transaction processing, repositories, and database operations into independent logical components.

### 1. High-Level Architecture

```mermaid
flowchart TB
  subgraph Clients
    UI[Web UI] --- ATM[ATM / Mobile / Branch / Internet Clients]
  end

  Clients -->|HTTPS + JWT| SEC

  subgraph App[ALT Bank Spring Boot Application]
    SEC[Security Chain: Correlation ID, JWT, Rate Limiting, Headers and CORS]
    CTRL[Controllers and DTO Validation]
    SVC[Services: Access Policy, Idempotency and Reports]
    EXEC[TransactionExecutionService]
    POOL[[BoundedWorkerPool: N Threads + Bounded Queue]]
    PROC[TransactionProcessor: One DB Transaction per Request]
    REPO[JDBC Repositories]

    SEC --> CTRL --> SVC --> EXEC --> POOL --> PROC --> REPO

    EH[GlobalExceptionHandler] -.-> CTRL
    LOG[SLF4J / Logback JSON + MDC] -.-> PROC
    MET[Micrometer / Prometheus] -.-> PROC
  end

  REPO -->|HikariCP| PG[(PostgreSQL 16)]

  PG --- T1[Customer and Account]
  PG --- T2[Bank Transaction: Unique Transaction ID]
  PG --- T3[Transaction Audit and Failed Transaction]

  PERF[PerformanceRunner: Perf Profile] --> PROC
  FLY[Flyway Migrations] --> PG
```

### 2. Transaction Processing Sequence

The following sequence illustrates how a fund transfer is processed safely.

```mermaid
sequenceDiagram
  participant C as Client
  participant W as Worker Thread
  participant DB as PostgreSQL

  C->>W: POST Transfer (transactionId)
  W->>DB: BEGIN

  W->>DB: INSERT bank_transaction ON CONFLICT DO NOTHING

  alt Duplicate Transaction
    W->>DB: SELECT Stored Outcome
    W-->>C: Return Stored Result (Idempotent Replay)

  else First Request
    W->>DB: SELECT FOR UPDATE (Lower Account ID First)
    W->>DB: Guarded UPDATE Debit
    W->>DB: UPDATE Credit
    W->>DB: UPDATE Status + INSERT Audit
    W->>DB: COMMIT
    W-->>C: SUCCESS (After Commit)
  end
```

### 3. Application Layering

The application follows this logical processing hierarchy:

**Controller → Service → Domain / Transaction Engine → Repository → PostgreSQL**

| Layer | Responsibility |
|---|---|
| Security | JWT authentication, authorization, rate limiting and security headers |
| Controller | Handles REST API requests and response generation |
| Service | Business rules, access policies and idempotency resolution |
| Transaction Engine | Transaction validation, execution and concurrency management |
| Worker Pool | Executes transaction requests using bounded concurrency |
| Repository | Performs database operations using JDBC |
| PostgreSQL | Stores accounts, transactions, audit records and failed transactions |

### 4. Cross-Cutting Components

- **Global Exception Handler:** Centralized API error handling.
- **Structured Logging:** JSON-based application logs using SLF4J and Logback.
- **Monitoring:** Micrometer metrics and Prometheus integration.
- **Performance Runner:** Executes performance workloads under the performance profile.
- **Flyway:** Manages database schema migrations.