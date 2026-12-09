`sample-structured-logs.jsonl` contains three real structured log records captured from the successful `mvn -f backend/pom.xml verify` integration-test run on 2026-12-07. They show a successful withdrawal, an insufficient-balance outcome, and a technical transfer failure recorded by the rollback integration test. Account numbers are masked as emitted by the application.

The technical failure is intentionally injected by `RollbackIT` to verify that a transfer debit is rolled back and the failure is audited; it is not an unexpected test failure.
