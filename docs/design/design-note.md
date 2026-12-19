# ALT Bank — Design Note


## 1. Transaction boundaries
Every monetary request executes its main processing within one database transaction
(`TransactionProcessor.processInTransaction`, `TransactionTemplate`,
READ COMMITTED + explicit row locks).

For unexpected technical failures, the main transaction is rolled back completely,
and a separate follow-up transaction records the FAILED outcome and sanitized
technical details.


```
BEGIN
  1 claim   INSERT bank_transaction(status=RECEIVED) ON CONFLICT (transaction_id) DO NOTHING   -- idempotency gate
  2 validate (amount, shape, currency)                    -> REJECTED if invalid (no account touched)
  3 lock    SELECT … FOR UPDATE (ascending account id)
  4 check   exists? ACTIVE? currency? balance >= amount?  -> REJECTED (no balance written yet)
  5 apply   guarded UPDATE debit, UPDATE credit
  6 finish  UPDATE bank_transaction(final status, ids, duration) + INSERT transaction_audit (+ failed_transaction)
COMMIT                                                    -- only now is SUCCESS reported to the caller
```
* Business rejections happen **before any balance UPDATE**, so the same transaction can safely *commit* the rejection record (status + reason + audit) — nothing to undo.
* Any unexpected exception (SQL error, injected fault, invariant breach) **rolls back everything**, including the claim row. The failure is then recorded in a second, tiny transaction (`FAILED / PROCESSING_ERROR`, technical detail stored internally only).
* Intermediate statuses (`RECEIVED`, `PROCESSING`) are never visible to other sessions (single transaction) but are preserved as audit rows so the full state machine is traceable.
* Deadlock/lock-timeout victims (`ConcurrencyFailureException`) are retried up to 3 times with small backoff; the whole transaction is re-run, which is safe because it was rolled back and the claim is idempotent. Every retry increments the `transaction.retries` metric and is logged at WARN; `RetryIT` injects such a conflict (2 transient failures then success = one financial effect; persistent conflict = bounded at 3 attempts, then `FAILED`, no money moved).
* **Durations.** `duration_ms` stored in `bank_transaction` / `transaction_audit` is measured *inside* the transaction, up to the final write: the commit has not happened yet, so it cannot be part of a value that is written before it. The duration in the returned result, the application log, the metrics and the benchmark is **end-to-end**, measured after the commit returned (including retries). Both are correct for what they measure; only the second one is a latency.

## 2. State machine
`RECEIVED → PROCESSING → {SUCCESS | FAILED | REJECTED}`, `RECEIVED → {REJECTED | FAILED}`. Terminal states have no outgoing edges
(`TransactionStatus.canTransitionTo`, `TransactionLifecycle`, unit-tested). The DB adds CHECK constraints: a `SUCCESS` row has a positive 2-decimal amount and no error; `FAILED/REJECTED` rows must carry category and reason.

| Outcome | When |
|---|---|
| SUCCESS | committed, money moved |
| REJECTED | the validation gate said no and no money moved: invalid amount, unknown account, inactive account, same-account transfer, currency mismatch, **insufficient balance** |
| FAILED | the request was valid and was attempted, but a technical error rolled it back (`PROCESSING_ERROR`) |

**Why insufficient balance is REJECTED (changed from FAILED in this revision).** The assignment says to "reject invalid accounts, invalid amounts, inactive accounts, and insufficient-balance transactions" and its validation gate ("account exists / amount valid / account active / balance sufficient") produces the REJECTED outcome. The earlier implementation recorded insufficient balance as FAILED because the verdict is only known under the row lock; that is an implementation detail, not a different business meaning, and it blurred business "no" answers with technical failures in the Failed column and in report 2. The check still runs under the lock, so the verdict stays race-free, and nothing else changed: same error code `INSUFFICIENT_BALANCE`, same HTTP status 422, same stored reason, no balance written. Only the stored/returned status value differs (`REJECTED` instead of `FAILED`). Existing rows written by the old version keep `FAILED`; reports group by status and category, so both appear correctly.

## 3. Locking strategy: pessimistic row locks (+ guarded update)
Choice: `SELECT … FOR UPDATE` on the account row, then check, then `UPDATE`.
* **Lost updates** – two writers cannot both read the same balance: the second blocks at `FOR UPDATE` until the first commits, then reads the *committed* new balance (READ COMMITTED re-reads the locked row version).
* **Dirty outcomes** – READ COMMITTED never exposes uncommitted balances; locks are held until commit/rollback.
* **Negative balances** – the sufficiency check and the debit are done under the same lock; additionally `UPDATE … WHERE balance >= ?` must affect exactly 1 row and `CHECK (balance >= 0)` rejects any buggy path.
* **Why not optimistic?** Banking accounts (salary account, merchant) are *hot*; optimistic retries under contention waste work and make the mandatory ₹7,000 vs ₹5,000 case a retry storm. Locks give simple, deterministic reasoning. **Why not only an atomic UPDATE?** It cannot validate account status/currency or distinguish failure reasons for the audit without extra reads; we use it as a safety net, not the primary mechanism.
* **Cost** – serialisation per hot account; documented in the performance analysis (lock waits).

## 4. Deadlock prevention
Transfers lock `min(srcId, dstId)` first and `max(...)` second. All transactions acquire account locks in the same global order, so a circular wait is impossible. Example: A→B and B→A both lock A then B (ids ascending). The remaining lock in each transaction is the unique-index insert on its own `transaction_id`, which cannot cycle with account locks. Verified by `oppositeDirectionTransfers_doNotDeadlock` (300 opposing transfers, no PostgreSQL deadlock, no failures). FK checks do not add cycles because account ids are written to the transaction row only *after* the accounts are locked by the same transaction.

## 5. Idempotency (application + database)
* **Database**: `UNIQUE (transaction_id)`.
* **Application**: the check is not "SELECT then INSERT" (racy). The gate is `INSERT … ON CONFLICT DO NOTHING RETURNING id`:
  * first request inserts and proceeds;
  * a concurrent duplicate **waits** on the other transaction's uncommitted index entry; if that transaction commits it gets *no row* → replay path (load stored outcome); if it rolled back, the duplicate inserts and processes (nothing happened the first time).
* Replay returns the original outcome with `Idempotent-Replay: true`; **no balance is touched**. Same ID with a different payload or a different requester → `409 DUPLICATE_TRANSACTION` (prevents ID reuse/squatting leaks).
* **Duplicates are audited, not just logged.** A replay writes one append-only `transaction_audit` row with `event_type = DUPLICATE_REPLAY` (same transaction, so it commits together with the read); a re-use with a different payload writes `DUPLICATE_CONFLICT` in a small separate transaction (the main one is rolled back by the exception) and is also logged at WARN. Neither touches balances nor the stored outcome. Lifecycle rows keep `event_type = STATE_CHANGE`, so "how many times was this request submitted" is a plain query.
* A rejected/failed ID is a recorded outcome: to retry, the client uses a **new** transactionId. This includes technical failures: the stored `FAILED / PROCESSING_ERROR` is replayed for the same ID. It is a deliberate trade-off (one simple, auditable contract: *one ID, one recorded outcome*) and it is safe in the money sense, because a FAILED outcome never moved money. If a timeout leaves the caller without an answer, the same ID can always be re-sent to learn the outcome (`BackpressureIT`).
* `Idempotency-Key` header = alias of `transactionId`; both given ⇒ must be equal. There is one mechanism, not two.
* Unauthorized (403) attempts are **not persisted**; otherwise a hostile user could occupy a victim's future IDs.

## 6. Bounded concurrency & connection pool
`BoundedWorkerPool`: `ThreadPoolExecutor(n, n, ArrayBlockingQueue(q))`. API policy = reject → HTTP 503 (`SERVICE_BUSY`); batch policy = blocking producer. Each in-flight transaction holds one JDBC connection, so **workers ≤ Hikari max pool size**; extra workers would only queue on `getConnection` (connection-timeout 5 s, then fail fast). Defaults: 10 workers / 20 connections (API: leaves headroom for reads/login).

## 7. Index choices
*(See the "Report 3 index" decision below the table; it is based on measured plans.)* (V5 + constraint indexes)
| Index | Query / path | Problem solved | Trade-off |
|---|---|---|---|
| `uq_bank_transaction_txn_id` (UNIQUE) | idempotency claim & replay lookup | O(log n) duplicate detection, correctness | one index write per insert (unavoidable) |
| `uq_account_number` | every request resolves account by number | index lookup instead of scan | – |
| `ix_account_customer` | customer's accounts, report joins | FK/join support | tiny |
| `ix_txn_source_created (source_account_id, created_at DESC) WHERE NOT NULL` | account statement, reports 1/4/5 (source leg) | avoids scanning all transactions per account, returns newest first without sort | write cost per insert; partial = smaller |
| `ix_txn_dest_created` | same, destination leg | same | same |
| `ix_txn_unsuccessful_created (created_at DESC) INCLUDE (error_category) WHERE status IN ('FAILED','REJECTED')` | report 2, "recent failures" | indexes only the small failure slice → near-free to maintain, fast scan | only helps these queries |
| `ix_txn_success_processed (processed_at, type) INCLUDE (amount) WHERE status='SUCCESS'` | report 3 daily amount by type | **index-only scan** over successful rows | extra write per successful insert and larger heap bloat; HOT updates disabled for indexed columns |
| `ix_audit_txn (transaction_ref, id)` | audit by transaction, FK maintenance | avoids seq scan on audit | – |
Indexes are a trade-off against insert throughput (≈2–3 extra index writes per transaction). The benchmark tool lets you compare; `explain_queries.sql` #6 shows a plan with the report-3 index dropped. *No index effect is claimed until you run it.*

## 8. Error handling & recording
**Exception hygiene.** Database exception *messages* can contain row data (PostgreSQL check violations print "Failing row contains (...)" with balances and account numbers). `ExceptionSanitizer` therefore never reads `getMessage()` and never logs a raw stack trace: logs and `failed_transaction.technical_detail` receive only the exception class, the root-cause class, the SQLSTATE (e.g. `23514`, `40P01`) and up to five ALT Bank stack frames (`RollbackIT.technicalDetailNeverContainsRowDataOrAccountNumbers` provokes a real check violation and asserts nothing leaks). The REST layer applies the same rule to unexpected exceptions.

Custom exceptions (`InsufficientBalanceException`, `AccountNotFoundException`, `InactiveAccountException`, `InvalidTransactionException`, `DuplicateTransactionException`, `UnauthorizedTransactionException`, `TransactionProcessingException`, `ServiceBusyException`) each carry an `ErrorCode` (→ HTTP status, stored `error_category`) and an outcome status. `BusinessRuleException` subtypes are recorded as REJECTED and committed; any other error rolls back and is recorded as FAILED. The API maps any failed result to one error body containing `transactionId`, `transactionStatus`, `code`, `correlationId`. Failure reasons are fixed strings (no amounts/PII), so "group by reason" reports are meaningful.

## 9. Audit
`transaction_audit` (append-only via trigger) stores for each event: type (`STATE_CHANGE`, `DUPLICATE_REPLAY`, `DUPLICATE_CONFLICT`), previous/new status, reason, actor (requesting user), channel, worker thread, duration (terminal, in-transaction), correlation id, timestamp. `bank_transaction` holds who/when/what/how much/result/why/ID/correlation/duration. `failed_transaction` holds category, reason and internal technical detail. Logs *explain execution*; the tables are the business record (assignment: "audit outcome ≠ log line").
Honest limit: a DB superuser/owner can still disable the trigger, and the row-level trigger does not block `TRUNCATE` (the benchmark truncates the audit table in its own throw-away database) — use separate privileges in production (see security doc).

## 10. Money rules
`BigDecimal` in Java, `NUMERIC(19,2)` for balances. Amounts must be > 0, ≤ configured max, ≤ 2 decimals — otherwise **rejected, never rounded**. Currency is explicit (`INR`); accounts and requests must match.
