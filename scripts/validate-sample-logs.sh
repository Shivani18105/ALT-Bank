#!/usr/bin/env bash
# Validates a JSON-lines log file: every line must be valid JSON, contain no duplicate keys, and carry the fields the
# assignment requires (timestamp, transaction id, thread, operation, duration, result/status, level; error category
# on non-success lines; account identifiers only masked).  Usage: scripts/validate-sample-logs.sh [file]
set -euo pipefail
cd "$(dirname "$0")/.."
FILE="${1:-docs/sample-logs/sample-structured-logs.jsonl}"
PYTHON="/c/Python314/python.exe"

"$PYTHON" - "$FILE" <<'PY'
import json, re, sys
def no_dups(pairs):
    keys = [k for k, _ in pairs]
    dup = {k for k in keys if keys.count(k) > 1}
    if dup:
        raise ValueError("duplicate keys " + ", ".join(sorted(dup)))
    return dict(pairs)
required = ["@timestamp", "transactionId", "thread_name", "operation", "durationMs", "status", "level"]
bad = 0
lines = [l for l in open(sys.argv[1], encoding="utf-8") if l.strip()]
for n, line in enumerate(lines, 1):
    try:
        d = json.loads(line, object_pairs_hook=no_dups)
    except ValueError as e:
        print(f"line {n}: INVALID - {e}"); bad += 1; continue
    missing = [k for k in required if k not in d]
    if d.get("status") != "SUCCESS" and "errorCategory" not in d:
        missing.append("errorCategory")
    for k in ("sourceAccount", "destinationAccount"):
        v = d.get(k)
        if v is not None and not re.fullmatch(r"[A-Z]+\*+\d{4}", v):
            missing.append(f"{k} not masked")
    if missing:
        print(f"line {n}: missing/invalid {missing}"); bad += 1
    else:
        print(f"line {n}: ok  {d['level']:5} {d['operation']:10} {d['status']:8} {d['transactionId']}")
print(f"{len(lines)} line(s) checked, {bad} problem(s)")
sys.exit(1 if bad else 0)
PY
