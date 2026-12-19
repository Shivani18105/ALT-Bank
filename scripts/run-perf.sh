#!/usr/bin/env bash
# Runs the 50,000-transaction benchmark (1/5/10/20 workers) against the dedicated altbank_perf database.
# DESTRUCTIVE for that database only (truncates its transaction tables).
#
# Prerequisites: docker compose up -d postgres   and   mvn -f backend/pom.xml package -DskipTests
# Usage:         scripts/run-perf.sh
# Takes roughly 10-15 minutes (the runs themselves plus a settle pause around every run, see the report).
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
: "${DATABASE_USERNAME:?set DATABASE_USERNAME in .env}" "${DATABASE_PASSWORD:?set DATABASE_PASSWORD in .env}" "${ALT_JWT_SECRET:?set ALT_JWT_SECRET in .env}"

# The benchmark database is created by database/docker-init on a fresh volume; create it if the volume pre-dates that.
if command -v docker >/dev/null 2>&1 && docker compose ps --status running postgres 2>/dev/null | grep -q postgres; then
  docker compose exec -T postgres psql -U "$DATABASE_USERNAME" -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='altbank_perf'" | grep -q 1 \
    || docker compose exec -T postgres createdb -U "$DATABASE_USERNAME" altbank_perf
fi

export DATABASE_URL="jdbc:postgresql://localhost:5432/altbank_perf"
export SPRING_PROFILES_ACTIVE=perf PERF_CONFIRM_RESET=true
export PERF_TRANSACTIONS="${PERF_TRANSACTIONS:-50000}" PERF_WORKERS="${PERF_WORKERS:-1,5,10,20}"

# FAIR BENCHMARK: the pool must be at least as large as the largest worker count and identical for every run.
# The pool size from .env (HIKARI_MAX_POOL_SIZE=20 for the API) is deliberately NOT used here; override with
# PERF_HIKARI_MAX_POOL_SIZE if you test other worker counts (the runner refuses pool < largest worker count).
export HIKARI_MAX_POOL_SIZE="${PERF_HIKARI_MAX_POOL_SIZE:-32}"

java -jar backend/target/alt-bank.jar
echo "Results: performance/results/latest.md  (JSON and timestamped copies are in the same folder)"
