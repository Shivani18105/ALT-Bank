#!/usr/bin/env bash
# Regenerates docs/sample-logs/sample-structured-logs.jsonl from REAL output of the application's own JSON encoder:
# StructuredLogIT runs transactions, encodes the log events with LogstashEncoder, rejects invalid JSON / duplicate keys
# and writes backend/target/sample-logs/structured-logs.jsonl, which is validated again and copied here.
set -euo pipefail
cd "$(dirname "$0")/.."
mvn -f backend/pom.xml -q -DskipTests=false -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dit.test=StructuredLogIT verify
scripts/validate-sample-logs.sh backend/target/sample-logs/structured-logs.jsonl
cp backend/target/sample-logs/structured-logs.jsonl docs/sample-logs/sample-structured-logs.jsonl
scripts/validate-sample-logs.sh
echo "docs/sample-logs/sample-structured-logs.jsonl refreshed from real encoder output."
