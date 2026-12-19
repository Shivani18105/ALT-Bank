#!/usr/bin/env bash
# Evidence for (or against) the Report 3 index ix_txn_success_processed. Compares the SHIPPED Report 3 query with and
# without the index (the index is dropped inside a transaction that is rolled back) for time windows of 1/7/30/all days,
# after redistributing the transactions over 90 days, and measures the write cost of keeping the index.
#
# DESTRUCTIVE: it rewrites processed_at/created_at of the target database. Run it on a SCRATCH COPY, e.g.
#   createdb -T altbank_perf altbank_exp
#   PSQL="psql -h localhost -U altbank -d altbank_exp" scripts/report3-index-experiment.sh
set -euo pipefail
cd "$(dirname "$0")/.."
: "${PSQL:?set PSQL to a psql command for a scratch database copy, see the header}"
P="$PSQL -v ON_ERROR_STOP=1 -X -q -A"
SQL_FILE=$(mktemp)
awk -v n=0 '/^--/ {next} { s=$0; out=""; while ((i=index(s,"?"))>0) { n++; out=out substr(s,1,i-1) "$" n; s=substr(s,i+1) } print out s }' \
    database/reports/report3_daily_amount_by_type.sql | sed -e '$ s/;[[:space:]]*$//' > "$SQL_FILE"

echo "# Report 3 index experiment  $(date -u +%Y-%m-%dT%H:%MZ)"
$P -tc "SELECT version()"
$P -c "UPDATE bank_transaction SET processed_at = date_trunc('second', now() - (random()*90 || ' days')::interval) WHERE status = 'SUCCESS'"
$P -c "UPDATE bank_transaction SET created_at = processed_at WHERE processed_at IS NOT NULL AND created_at > processed_at"
$P -c "VACUUM (ANALYZE) bank_transaction"       # separate statement: VACUUM cannot run inside a transaction block
echo "data: $($P -tc "SELECT count(*) FILTER (WHERE status='SUCCESS') || ' successful rows, ' || min(processed_at)::date || ' .. ' || max(processed_at)::date FROM bank_transaction")"

measure() { # label, days, drop(0/1)
  local from to pre="BEGIN;"; [ "$3" = 1 ] && pre="BEGIN; DROP INDEX ix_txn_success_processed;"
  from=$($P -tc "SELECT to_char(now() - interval '$2 days','YYYY-MM-DD HH24:MI+00')")
  to=$($P -tc "SELECT to_char(now() + interval '1 day','YYYY-MM-DD HH24:MI+00')")
  { echo "$pre"; echo "PREPARE r3(timestamptz,timestamptz) AS $(cat "$SQL_FILE");"
    for _ in 1 2 3; do echo "EXPLAIN (ANALYZE, BUFFERS) EXECUTE r3('$from','$to');"; done; echo "ROLLBACK;"; } | $P > "$SQL_FILE.plan"
  printf '%-14s index %-8s best of 3: %8s ms | %s | %s\n' "$1" "$([ "$3" = 1 ] && echo dropped || echo present)" \
    "$(grep 'Execution Time' "$SQL_FILE.plan" | sed 's/.*: //; s/ ms//' | sort -n | head -1)" \
    "$(grep -E 'Scan (using|on) ' "$SQL_FILE.plan" | tail -3 | head -1 | sed -E 's/^ *(->)? *//; s/ +\(cost.*//')" \
    "$(grep 'Buffers: shared' "$SQL_FILE.plan" | tail -1 | sed 's/^ *//')"
}
for w in "1 day:1" "7 days:7" "30 days:30" "all 90 days:91"; do
  measure "last ${w%%:*}" "${w##*:}" 0; measure "last ${w%%:*}" "${w##*:}" 1
done

echo "# write cost: INSERT of every row of bank_transaction into a copy table, best of 5"
$P -c "DROP TABLE IF EXISTS bt_copy" -c "CREATE TABLE bt_copy (LIKE bank_transaction INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING INDEXES)"
IDX=$($P -tc "SELECT indexname FROM pg_indexes WHERE tablename='bt_copy' AND indexdef ILIKE '%processed_at%' AND indexdef ILIKE '%WHERE%'")
bulk() { for _ in 1 2 3 4 5; do $P -c "TRUNCATE bt_copy"; echo "EXPLAIN (ANALYZE) INSERT INTO bt_copy SELECT * FROM bank_transaction;" | $P | grep "Execution Time" | sed 's/.*: //; s/ ms//'; done | sort -n | head -1; }
echo "index present: $(bulk) ms"; $P -c "DROP INDEX $IDX"; echo "index dropped: $(bulk) ms"
$P -c "DROP TABLE bt_copy"
echo "index size: $($P -tc "SELECT pg_size_pretty(pg_relation_size('ix_txn_success_processed')) || ' (table ' || pg_size_pretty(pg_relation_size('bank_transaction')) || ')'")"
rm -f "$SQL_FILE" "$SQL_FILE.plan"
