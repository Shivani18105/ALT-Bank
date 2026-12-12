# EXPLAIN analysis

The EXPLAIN queries are no longer a separate hand-written file: a copy can drift from the SQL that is actually shipped.
`scripts/run-explain.sh` reads `database/reports/*.sql` directly, runs `VACUUM (ANALYZE)` and writes
`docs/database/explain-output.txt`; the analysis is in `docs/database/explain-analysis.md`.
