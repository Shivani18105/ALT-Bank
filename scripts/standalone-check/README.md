Dependency-free smoke check of the pure-Java classes (money rules, state machine, bounded pool, rate limiter, masker, workload generator).
Needs only a JDK. From `backend/src/main/java/com/altbank`:
`javac -d /tmp/out ../../../../../../scripts/standalone-check/Check.java domain/*.java exception/{AltBankException,BusinessRuleException,InvalidTransactionException,ServiceBusyException}.java logging/AccountMasker.java performance/WorkloadGenerator.java security/FixedWindowRateLimiter.java transaction/BoundedWorkerPool.java`
then `java -cp /tmp/out Check`. (Excludes `domain/TransactionResult.java`, which needs Jackson annotations.)
Result when this check was first written: 19 checks, all passed. This does NOT replace `mvn verify`.
