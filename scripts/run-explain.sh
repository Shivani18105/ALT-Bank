#!/usr/bin/env bash
# Runs database/explain/explain_queries.sql against the perf database (after scripts/run-perf.sh) and stores the plans.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a
docker compose exec -T postgres psql -U "$DATABASE_USERNAME" -d altbank_perf -f - < database/explain/explain_queries.sql \
  | tee docs/database/explain-output.txt
