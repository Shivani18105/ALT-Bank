# ALT Bank — Step-by-Step Run Guide

Follow **Path A (Docker, recommended)** or **Path B (no Docker)**. Then continue with the common sections 5–11.
Commands are shown for Linux/macOS (bash). Windows notes are given where they differ (use PowerShell, or Git Bash/WSL for the `scripts/*.sh` files).

---
## 0. What talks to what (connections at a glance)

| Component | Address | Used by | Credentials come from |
|---|---|---|---|
| PostgreSQL | `localhost:5432` (host) / `postgres:5432` (inside Docker network) | API, Flyway, perf runner | `DATABASE_USERNAME`, `DATABASE_PASSWORD` |
| Databases | `altbank` (app) and `altbank_perf` (benchmark only, destructive) | API / perf runner | same user |
| API + Web UI | `http://localhost:8080` | browser, curl | JWT issued by `/api/v1/auth/login`, signed with `ALT_JWT_SECRET` |
| Swagger UI (dev profile only) | `http://localhost:8080/swagger-ui.html` | you | – |
| Health | `http://localhost:8080/actuator/health` | you / load balancer | public |
| Metrics | `http://localhost:8080/actuator/prometheus` | Prometheus | ADMIN bearer token |

Required secrets (never commit them): **`DATABASE_PASSWORD`** and **`ALT_JWT_SECRET`** (≥ 32 characters; the app refuses to start otherwise).

---
## 1. Prerequisites

| Tool | Needed for | Check |
|---|---|---|
| Docker Desktop / Engine + Compose v2 | Path A, tests (Testcontainers), perf | `docker --version` and `docker compose version` |
| JDK 17 or newer | Path B, tests, perf runner | `java -version` |
| Maven 3.9+ | Path B, tests, perf runner | `mvn -version` |
| PostgreSQL 14+ (16 recommended) | Path B only | `psql --version` |
| `curl`, `jq`, `openssl` | demo script, secret generation | `curl --version`, `jq --version`, `openssl version` |

Make sure Docker is **running** before `docker compose` or `mvn verify` (integration tests start a PostgreSQL container).

---
## 2. Get the project
```bash
unzip alt-bank.zip
cd alt-bank
ls            # you should see: backend  database  frontend  docs  scripts  docker-compose.yml  .env.example  README.md
```

---
## 3. Configure secrets (`.env`) — required for both paths

### 3.1 Create the file
```bash
cp .env.example .env
```
Windows PowerShell: `Copy-Item .env.example .env`

### 3.2 Generate strong secrets
```bash
openssl rand -base64 24     # -> use as DATABASE_PASSWORD
openssl rand -base64 48     # -> use as ALT_JWT_SECRET
```
No `openssl` (Windows PowerShell):
```powershell
[Convert]::ToBase64String((1..48 | % { Get-Random -Maximum 256 }) -as [byte[]])
```

### 3.3 Edit `.env` and replace every placeholder
```dotenv
POSTGRES_DB=altbank
DATABASE_URL=jdbc:postgresql://localhost:5432/altbank
DATABASE_USERNAME=altbank
DATABASE_PASSWORD=<paste generated password>
ALT_JWT_SECRET=<paste generated 48-byte secret>
SPRING_PROFILES_ACTIVE=dev
ALT_WORKER_POOL_SIZE=10
HIKARI_MAX_POOL_SIZE=20
ALT_CORS_ALLOWED_ORIGINS=
```
What each line means:
- `DATABASE_URL` — used by **Path B / tests / perf from the host**. In Docker the API container gets `jdbc:postgresql://postgres:5432/altbank` automatically from `docker-compose.yml`; you do not edit that.
- `DATABASE_USERNAME` / `DATABASE_PASSWORD` — the PostgreSQL superuser created by the Docker image, **and** the credentials the API uses.
- `ALT_JWT_SECRET` — at least 32 characters. Changing it later invalidates all issued tokens (users must log in again).
- `SPRING_PROFILES_ACTIVE=dev` — loads demo data (demo users/accounts), Swagger UI and readable logs. Use `prod` only for a real deployment (see section 12).
- `ALT_WORKER_POOL_SIZE` — API worker threads; must be **≤ `HIKARI_MAX_POOL_SIZE`** (one DB connection per in-flight transaction).
- `ALT_CORS_ALLOWED_ORIGINS` — leave empty (the UI is served from the same origin). Only fill in if another website calls the API, e.g. `https://app.example.com`.

> Tip: avoid the characters `$`, `#`, quotes and spaces in `DATABASE_PASSWORD` — Docker Compose and shells treat them specially. Base64 output may contain `+`, `/`, `=`, which are fine; if you see authentication errors, regenerate with `openssl rand -hex 24`.
> `.env` is already in `.gitignore`. Never commit it.

---
## 4A. PATH A — Run everything with Docker Compose (recommended)

```bash
docker compose up --build
```
First run downloads images and compiles the app (several minutes). Wait for these log lines:
1. `postgres` → `database system is ready to accept connections`
2. `alt-bank-api` → Flyway: `Successfully applied 6 migrations` (V1–V5 + V100 demo seed in `dev`)
3. `alt-bank-api` → `Started AltBankApplication`

Run in the background instead: `docker compose up --build -d`, follow logs with `docker compose logs -f alt-bank-api`.

Skip to **section 5 (verify)**.

What Compose did for you: started PostgreSQL 16 (data in volume `pgdata`, published on `127.0.0.1:5432` only), created databases `altbank` and (via `database/docker-init/create-perf-db.sql`) `altbank_perf`, built the app image from `backend/Dockerfile`, injected `DATABASE_URL/USERNAME/PASSWORD`, `ALT_JWT_SECRET`, pool settings and the profile.

---
## 4B. PATH B — Run without Docker (local PostgreSQL + Maven)

### B1. Install and start PostgreSQL
Install PostgreSQL 14+ for your OS and make sure the server is running on port 5432.

### B2. Create the database user and databases
Use the same user/password you put in `.env`.
```bash
psql -U postgres -h localhost
```
```sql
CREATE USER altbank WITH PASSWORD 'PASTE_THE_SAME_DATABASE_PASSWORD';
CREATE DATABASE altbank      OWNER altbank;
CREATE DATABASE altbank_perf OWNER altbank;   -- only needed for the performance test
\c altbank
CREATE EXTENSION IF NOT EXISTS pgcrypto;      -- needed by the dev demo seed (password hashing)
\c altbank_perf
CREATE EXTENSION IF NOT EXISTS pgcrypto;      -- harmless; keeps both databases uniform
\q
```
(If your PostgreSQL user cannot create the extension, run these two `CREATE EXTENSION` lines as the `postgres` superuser.)

Quick connection test:
```bash
PGPASSWORD='PASTE_THE_SAME_DATABASE_PASSWORD' psql -h localhost -U altbank -d altbank -c "select 1"
```

### B3. Export the environment variables
Linux/macOS (load everything from `.env`):
```bash
set -a; . ./.env; set +a
echo "$DATABASE_URL  $DATABASE_USERNAME  ${#ALT_JWT_SECRET} chars in JWT secret"   # sanity check (must be >= 32)
```
Windows PowerShell:
```powershell
$env:DATABASE_URL="jdbc:postgresql://localhost:5432/altbank"
$env:DATABASE_USERNAME="altbank"
$env:DATABASE_PASSWORD="<your password>"
$env:ALT_JWT_SECRET="<your 32+ char secret>"
$env:SPRING_PROFILES_ACTIVE="dev"
```

### B4. Build and start the application
```bash
mvn -f backend/pom.xml -DskipTests package         # builds backend/target/alt-bank.jar (includes UI, migrations, reports)
java -jar backend/target/alt-bank.jar              # or: mvn -f backend/pom.xml spring-boot:run
```
Flyway creates all tables and loads the demo data on startup. The log ends with `Started AltBankApplication`. Logs are also written as JSON to `logs/alt-bank.json` (relative to where you started the app).

---
## 5. Verify it is running
```bash
curl -s http://localhost:8080/actuator/health        # {"status":"UP"}
```
Open in a browser: **http://localhost:8080/** (UI) and **http://localhost:8080/swagger-ui.html** (API docs, dev only).

Check the database was migrated:
```bash
# Docker:
docker compose exec postgres psql -U "$DATABASE_USERNAME" -d altbank -c "select version, description, success from flyway_schema_history order by installed_rank;"
docker compose exec postgres psql -U "$DATABASE_USERNAME" -d altbank -c "select account_number, balance, status from account order by id;"
# Path B: use psql -h localhost -U altbank -d altbank -c "..."
```
Expected: versions 1–5 and 100 all `success = t`; six demo accounts (`ALT1000000001` … `ALT1000000006`).
(`$DATABASE_USERNAME` must be exported in your shell: `set -a; . ./.env; set +a`.)

---
## 6. Log in (demo credentials — dev profile only)

| Username | Password | Role |
|---|---|---|
| `admin` | `Admin@AltBank1` | ADMIN |
| `employee` | `Employee@AltBank1` | BANK_EMPLOYEE |
| `auditor` | `Auditor@AltBank1` | AUDITOR |
| `alice` | `Alice@AltBank1` | CUSTOMER — `ALT1000000001` (₹10,000), `ALT1000000002` (₹50,000) |
| `bob` | `Bob@AltBank1` | CUSTOMER — `ALT1000000003` (₹25,000), `ALT1000000004` (**INACTIVE**) |
| `carol` | `Carol@AltBank1` | CUSTOMER — `ALT1000000005`, `ALT1000000006` |

**In the UI:** open `http://localhost:8080/`, click one of the "Demo logins" buttons (shown in dev only), press *Sign in*.
**With curl:**
```bash
TOKEN=$(curl -s http://localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"Alice@AltBank1"}' | jq -r .accessToken)
echo "$TOKEN" | cut -c1-30
curl -s http://localhost:8080/api/v1/accounts/mine -H "Authorization: Bearer $TOKEN" | jq
```
**In Swagger UI:** call `POST /api/v1/auth/login`, copy `accessToken`, click **Authorize**, paste the token (without the word "Bearer").

Five wrong passwords lock a user for 15 minutes (login limit: 10 requests/min per IP). To unlock during development:
```sql
UPDATE app_user SET failed_login_attempts = 0, locked_until = NULL WHERE username = 'alice';
```

---
## 7. Demonstrate the core features (the assignment's demo flow)

> Start from a fresh database for the cleanest demo: `docker compose down -v && docker compose up -d` (Path B: drop and recreate the `altbank` database, then restart the app).

### 7.1 Core operations (deposit / withdraw / transfer)
```bash
./scripts/demo.sh        # needs curl + jq; prints status lines for: transfer, replay, insufficient funds, IDOR (403), inactive account
```
Or by hand (transfer ₹2,500 Alice → Bob):
```bash
curl -i http://localhost:8080/api/v1/transactions/transfer -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN100234","sourceAccount":"ALT1000000001","destinationAccount":"ALT1000000003","amount":2500.00,"channel":"MOBILE_BANKING"}'
```

### 7.2 Mandatory concurrency scenario (₹10,000; withdraw ₹7,000 and ₹5,000 simultaneously)
Use a fresh database so `ALT1000000001` still has exactly ₹10,000.
```bash
B=http://localhost:8080/api/v1/transactions/withdraw
H1="Authorization: Bearer $TOKEN"; H2='Content-Type: application/json'
curl -s -o /tmp/a.json -w "A: HTTP %{http_code}\n" $B -H "$H1" -H "$H2" -d '{"transactionId":"RACE-A-0001","sourceAccount":"ALT1000000001","amount":7000,"channel":"ATM"}' &
curl -s -o /tmp/b.json -w "B: HTTP %{http_code}\n" $B -H "$H1" -H "$H2" -d '{"transactionId":"RACE-B-0001","sourceAccount":"ALT1000000001","amount":5000,"channel":"ATM"}' &
wait
curl -s http://localhost:8080/api/v1/accounts/ALT1000000001/balance -H "$H1" | jq
```
Expected: one `HTTP 200` and one `HTTP 422` (`INSUFFICIENT_BALANCE`); final balance **3000.00 or 5000.00**, never negative. The rigorous, repeated proof is the automated test (section 9).

### 7.3 Idempotency
Send the same `transactionId` twice (command in 7.1): the second response carries header `Idempotent-Replay: true` and the balance changes only once. Same ID with a different amount → `409 DUPLICATE_TRANSACTION`.

### 7.4 Rejections and audit
- Inactive account: log in as `bob` and deposit to `ALT1000000004` → `422 ACCOUNT_INACTIVE`.
- Invalid amount: deposit `-5` → `400 INVALID_TRANSACTION` (recorded as REJECTED).
- Audit trail (admin/auditor):
```bash
ADMIN=$(curl -s http://localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' -d '{"username":"admin","password":"Admin@AltBank1"}' | jq -r .accessToken)
curl -s http://localhost:8080/api/v1/transactions/TXN100234/audit -H "Authorization: Bearer $ADMIN" | jq
curl -s http://localhost:8080/api/v1/reports/summary -H "Authorization: Bearer $ADMIN" | jq
```

### 7.5 The five SQL reports
```bash
for r in top-accounts failed-transactions daily-volume "busy-accounts?minTransactions=1" "customers/CUST100001/history"; do
  echo "== $r"; curl -s "http://localhost:8080/api/v1/reports/$r" -H "Authorization: Bearer $ADMIN" | jq -c '.[0:3]'
done
```
Or run the raw SQL files in `database/reports/` with psql. The UI offers the same under **Reports & audit** (admin/auditor).

---
## 8. Logs and metrics
- **Structured JSON logs:** dev profile → console (readable) **and** `logs/alt-bank.json` (JSON, one event per line; in Docker: `docker compose exec alt-bank-api sh -c 'tail -n 20 /app/logs/alt-bank.json'`). Non-dev profiles log JSON to the console.
  Look for fields `transactionId, operation, sourceAccount (masked), status, durationMs, thread_name, correlationId, errorCategory`.
- **Correlation:** send `-H 'X-Correlation-Id: demo-corr-0001'`; the same id appears in the response header, logs, and the `correlation_id` columns.
- **Metrics:** `curl -s http://localhost:8080/actuator/prometheus -H "Authorization: Bearer $ADMIN" | grep -E "^(transactions_total|transaction_processing|hikaricp_connections_active)"`

---
## 9. Run the automated tests
Docker must be running (integration tests start a throw-away PostgreSQL via Testcontainers; no `.env` or running app is needed).
```bash
mvn -f backend/pom.xml test       # unit tests only (fast, no Docker)
mvn -f backend/pom.xml verify     # unit + integration + concurrency tests
```
Run one class:
```bash
mvn -f backend/pom.xml -Dit.test=ConcurrencyIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false verify
mvn -f backend/pom.xml -Dit.test=RollbackIT   -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false verify
mvn -f backend/pom.xml -Dit.test=ApiSecurityIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false verify
```
Reports: `backend/target/surefire-reports/` and `backend/target/failsafe-reports/`. The mandatory ₹7,000/₹5,000 test runs 25 times (`mandatoryScenario_onlyOneOfTwoCompetingWithdrawalsSucceeds`). **Capture the green output for your submission.**

---
## 10. Run the 50,000-transaction performance test
Uses the separate `altbank_perf` database and **truncates its transaction tables** (your `altbank` data is untouched).

1. PostgreSQL must be running and `altbank_perf` must exist.
   - Docker path: created automatically **only when the data volume is first created**. If you started Compose before and it is missing:
     ```bash
     docker compose exec postgres psql -U "$DATABASE_USERNAME" -d postgres -c "CREATE DATABASE altbank_perf;"
     ```
   - Path B: created in step B2.
2. Make sure `.env` is filled in (the script loads it) and build the jar:
   ```bash
   mvn -f backend/pom.xml -DskipTests package
   ```
3. Run (Linux/macOS/Git Bash/WSL):
   ```bash
   scripts/run-perf.sh
   ```
   It runs the **same 50,000-request workload** with 1, 5, 10 and 20 workers (takes minutes), then prints a table and writes `performance/results/latest.md` and `perf-<timestamp>.json`.
   Smaller smoke run first: `PERF_TRANSACTIONS=5000 scripts/run-perf.sh`. Other worker counts: `PERF_WORKERS=1,2,4,8 scripts/run-perf.sh`.
   Windows without bash:
   ```powershell
   $env:DATABASE_URL="jdbc:postgresql://localhost:5432/altbank_perf"; $env:SPRING_PROFILES_ACTIVE="perf"; $env:PERF_CONFIRM_RESET="true"
   java -jar backend\target\alt-bank.jar
   ```
4. Read the result: exit code 0 means all invariants held (no negative balances, balances reconcile, one row per transaction ID, every row audited). If it prints `VIOLATED`, treat it as a bug and keep the output.
5. Pool size: the benchmark always uses one constant pool (`PERF_HIKARI_MAX_POOL_SIZE`, default 32) and the runner **aborts with an explanation** if the pool is smaller than the largest worker count, so no worker count is throttled by configuration. The API's own pool (`HIKARI_MAX_POOL_SIZE=20` in `.env`) is not used by the benchmark.
6. The measured 2026-12-14 results and analysis are recorded in section 5 of `docs/performance/performance-report.md`; the full Markdown and JSON output are in `docs/performance/corrected-run-20261214/`.

---
## 11. Capture EXPLAIN ANALYZE evidence
Run **after** the performance test (so tables hold ~50,000 rows).
```bash
scripts/run-explain.sh        # Docker path; saves plans to docs/database/explain-output.txt
```
Path B equivalent:
```bash
scripts/run-explain.sh   # VACUUM ANALYZE + EXPLAIN of the shipped report SQL -> docs/database/explain-output.txt
```
Fill the observations into `docs/database/explain-analysis.md`. (Query 6 drops an index inside a transaction and rolls it back — it does not change your database.)
Also run `scripts/refresh-sample-logs.sh` to replace `docs/sample-logs/sample-structured-logs.jsonl` with real, validated encoder output.

---
## 12. Running with the `prod` profile (real deployment)
`SPRING_PROFILES_ACTIVE=prod` loads **no demo data, no demo users, no Swagger**, and logs JSON to the console.
1. Use strong unique secrets, a managed PostgreSQL with TLS (`DATABASE_URL=jdbc:postgresql://host:5432/altbank?sslmode=require`), and put the app behind an HTTPS reverse proxy.
2. Because there is no seed, create the first admin user once (hash generated by PostgreSQL's bcrypt):
   ```sql
   CREATE EXTENSION IF NOT EXISTS pgcrypto;
   INSERT INTO app_user (username, password_hash, role)
   VALUES ('admin', crypt('REPLACE-WITH-A-LONG-UNIQUE-PASSWORD', gen_salt('bf', 12)), 'ADMIN');
   ```
3. Use separate DB roles (migration vs application) as described in `docs/security/security.md`.

---
## 13. Stop, restart, reset
| Goal | Command |
|---|---|
| Stop, keep data | `docker compose down` |
| Start again | `docker compose up -d` |
| **Wipe everything** (database too — needed after changing `DATABASE_PASSWORD`/`DATABASE_USERNAME`, or to get fresh demo data) | `docker compose down -v` |
| Rebuild after code change | `docker compose up --build -d` |
| Path B stop | `Ctrl+C` in the terminal running the app |

---
## 14. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `error while interpolating… set DATABASE_PASSWORD in .env` | `.env` missing or variable empty — redo section 3. |
| App exits: `ALT_JWT_SECRET must be at least 32 bytes long` | Secret too short/empty in `.env`/environment. |
| `Connection refused` / `UnknownHostException: postgres` | Path B: PostgreSQL not running or wrong `DATABASE_URL`. Docker: the API must use host `postgres` (set by Compose — do not run the jar inside Docker with `localhost`). |
| `password authentication failed for user` | Password in `.env` differs from the one the database was created with. Docker: `docker compose down -v` then up. Path B: `ALTER USER altbank PASSWORD '…';`. |
| Port 5432 already in use | A local PostgreSQL is running. Stop it, or change the published port in `docker-compose.yml` (e.g. `"127.0.0.1:5433:5432"`) and use port 5433 in host commands. |
| Port 8080 in use | Stop the other process or set `SERVER_PORT=8081` for the app (Path B) / change `"8080:8080"` in Compose. |
| Flyway: `permission denied to create extension "pgcrypto"` | Create it as superuser: `psql -U postgres -d altbank -c "CREATE EXTENSION pgcrypto;"` and restart. |
| Flyway checksum/validation error after editing a migration | Never edit applied migrations. For a dev reset: `docker compose down -v` (Path B: recreate the database). |
| `401` on every call | Missing/expired token (30 min) — log in again; header must be `Authorization: Bearer <token>`. |
| `403` | Role or ownership rule (e.g. a customer using another customer's account) — expected behaviour. |
| `429 RATE_LIMITED` | Login limit 10/min per IP or 120 transactions/min per user — wait 60 s. |
| `503 SERVICE_BUSY` | Worker queue (500) full — slow down or raise `ALT_WORKER_POOL_SIZE` (≤ `HIKARI_MAX_POOL_SIZE`). |
| `Connection is not available, request timed out after 5000ms` | More concurrent workers than DB connections — raise `HIKARI_MAX_POOL_SIZE` or lower workers (and check PostgreSQL `max_connections`, default 100). |
| UI loads but sign-in shows "Network error" | The API is not on the same origin/port; open `http://localhost:8080/` rather than a file or another dev server. |
| No "Demo logins" buttons in the UI | Profile is not `dev` (demo list is disabled by design outside dev). |
| `mvn verify`: `Could not find a valid Docker environment` | Start Docker Desktop/daemon; on Linux ensure your user can access `/var/run/docker.sock`. |
| Integration tests very slow the first time | Testcontainers is pulling `postgres:16-alpine`. |
| `run-perf.sh`: `Refusing to run … PERF_CONFIRM_RESET` | Use the script (it sets it) or export `PERF_CONFIRM_RESET=true`; only ever point it at `altbank_perf`. |
| `database "altbank_perf" does not exist` | See section 10 step 1. |
| Compile errors on first `mvn package` | This code base was not compiled by its author — paste the error to get it fixed; most likely a small import/type issue. |

---
## 15. Quick checklist before you submit
- [ ] `.env` created with your own secrets (not committed)
- [x] Clean ZIP extraction built and started with Compose; UI, Swagger and demo login checked on isolated ports
- [ ] `scripts/demo.sh` and the section 7.2 race show one success + one `INSUFFICIENT_BALANCE`
- [x] `mvn -f backend/pom.xml verify` is green (2026-12-14: 33 unit + 63 integration tests, 0 failures/errors/skips)
- [x] Corrected 50,000-request runs for 1/5/10/20 workers completed; report and Markdown/JSON evidence saved under `docs/performance/corrected-run-20261214/`
- [x] EXPLAIN/ANALYZE output and observations are recorded in `docs/database/explain-output.txt` and `docs/database/explain-analysis.md`
- [x] `docs/sample-logs/` contains fresh corrected-build JSON emitted by `StructuredLogIT`
