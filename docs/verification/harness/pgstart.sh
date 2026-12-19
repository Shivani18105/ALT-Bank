#!/bin/bash
pg_ctlcluster 16 main start 2>/dev/null; for i in $(seq 1 20); do su postgres -c "psql -tc 'select 1'" >/dev/null 2>&1 && break; sleep 1; done
export PGPASSWORD=x
for db in "$@"; do
  su postgres -c "dropdb --if-exists $db; createdb -O altbank $db"
  for f in /home/claude/work/alt-bank/database/migrations/V*.sql; do psql -q -h localhost -U altbank -d $db -v ON_ERROR_STOP=1 -f $f; done
done
