# Sample structured logs

`sample-structured-logs.jsonl` contains four real JSON records emitted by the corrected application's `LogstashEncoder` during `StructuredLogIT` on 2026-12-14. The integration test ran against PostgreSQL 16 in Testcontainers and passed (1 test, 0 failures/errors/skips). It parses captured output as strict JSON with duplicate-key rejection before writing the sample.

The records show a successful withdrawal, an insufficient-balance rejection, a successful transfer, and an unknown-account rejection. Account identifiers are masked. No balances, credentials, or exception messages are included.

Each line includes the timestamp, level, logger and thread, transaction ID, operation, correlation ID, masked account fields, status, duration, and channel. Rejections include `errorCategory` and a safe reason. The business audit remains in `transaction_audit` and `failed_transaction`.

Regenerate with `scripts/refresh-sample-logs.sh`. Validate a JSONL file with `scripts/validate-sample-logs.sh [file]`.
