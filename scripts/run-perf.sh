#!/usr/bin/env bash
# Runs the 50,000-transaction benchmark (1/5/10/20 workers) against the dedicated altbank_perf database.
# Destructive for that database only. Usage: scripts/run-perf.sh   (needs docker compose up -d postgres, and: mvn -f backend/pom.xml package -DskipTests)
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
: "${DATABASE_USERNAME:?}" "${DATABASE_PASSWORD:?}" "${ALT_JWT_SECRET:?}"
export DATABASE_URL="jdbc:postgresql://localhost:5432/altbank_perf"
export SPRING_PROFILES_ACTIVE=perf PERF_CONFIRM_RESET=true
export PERF_TRANSACTIONS="${PERF_TRANSACTIONS:-50000}" PERF_WORKERS="${PERF_WORKERS:-1,5,10,20}"
java -jar backend/target/alt-bank.jar
echo "Results: performance/results/latest.md"
