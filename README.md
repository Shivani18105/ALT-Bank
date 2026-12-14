# ALT Bank

ALT Bank is a Java 17 and Spring Boot banking application backed by PostgreSQL. It demonstrates safe processing of deposits, withdrawals, and transfers when many requests arrive at the same time.

The application combines database transactions, row-level locking, idempotency keys, and a bounded worker pool to protect balances and transaction records. It includes a browser interface, a REST API, role-based access control, audit history, and performance tooling.

## Features

- Customer, account, and transaction management
- Deposits, withdrawals, and transfers through a REST API and web interface
- Concurrent transaction processing with pessimistic database locks
- Duplicate request protection, balance checks, and automatic rollback on failure
- JWT authentication and role-based authorization
- Transaction audit records and structured application logs
- Health and Prometheus metrics endpoints
- SQL reports and performance testing utilities

## Technology

- Java 17, Spring Boot 3, Maven
- PostgreSQL 16
- Flyway database migrations
- Docker Compose
- HTML, CSS, and JavaScript served by the backend

## Run with Docker

1. Install Docker Desktop or Docker Engine with Compose v2.
2. Copy `.env.example` to `.env` and replace the placeholder values for `DATABASE_PASSWORD` and `ALT_JWT_SECRET`. Use a JWT secret of at least 32 characters. Keep `.env` private; it is ignored by Git.
3. From the repository root, start the application:

   ```bash
   docker compose up --build
   ```

4. Open [http://localhost:8080](http://localhost:8080). The development profile also provides Swagger UI at [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html).

Check application health at [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health). Demo accounts and credentials are documented in [RUN_GUIDE.md](RUN_GUIDE.md).

## Run locally without Docker

Install JDK 17+, Maven 3.9+, and PostgreSQL 14+ (16 recommended). Create the `altbank` database and configure the environment variables described in `.env.example`. Then run:

```bash
mvn -f backend/pom.xml spring-boot:run
```

For database setup, demo credentials, API examples, tests, and performance runs, see the [step-by-step run guide](RUN_GUIDE.md).

## Build and tests

From the repository root:

```bash
mvn -f backend/pom.xml package
mvn -f backend/pom.xml test
mvn -f backend/pom.xml verify
```

`verify` includes integration tests that use Testcontainers and therefore requires Docker to be running.

## Repository layout

```text
backend/       Spring Boot application, tests, and Maven build
database/      Flyway migrations, seed data, and SQL reports
frontend/      Static web interface served by the backend
docs/          Architecture, database, security, and performance notes
scripts/       Demo, performance, and database helper scripts
```

The Maven build packages files from `database/` and `frontend/public/` as application resources. Some IDE Java project diagnostics may flag those resource folders as outside `backend/`; that is expected for this repository layout. Maven resolves the paths relative to `backend/pom.xml` and includes them in the packaged application.

## Configuration and security

Set secrets through environment variables or a local `.env` file. Never commit credentials, production tokens, or real customer data. The development profile is intended for local use and enables demo data; use the production profile and deployment guidance in [RUN_GUIDE.md](RUN_GUIDE.md) for deployment.

## Documentation

- [Step-by-step run guide](RUN_GUIDE.md)
- [Architecture documentation](docs/architecture/architecture.md)
- [Database query plans and analysis](docs/database/explain-analysis.md)
- [Security documentation](docs/security/security.md)
- [Performance report](docs/performance/performance-report.md)

