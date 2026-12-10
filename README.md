# 🏦 ALT Bank – Multi-Threaded Banking Transaction Processing System

A robust banking transaction processing system built using **Java 17, Spring Boot 3, PostgreSQL 16, and Docker**. ALT Bank is designed to process deposits, withdrawals, and fund transfers concurrently while maintaining data consistency, transaction integrity, and financial accuracy.

The system uses a bounded worker thread pool, database-level transaction management, pessimistic locking, and idempotency mechanisms to ensure reliable banking operations under concurrent workloads.

---

## 📌 Project Overview

ALT Bank is a modular-monolith banking application that demonstrates how real-world financial transaction systems handle concurrent requests safely.

Multiple customers can perform banking operations simultaneously without causing inconsistent account balances, duplicate transactions, or unauthorized financial operations.

The application supports multiple banking channels:

- ATM Banking
- Internet Banking
- Mobile Banking
- Branch Banking

### Key Objectives

- Process multiple banking transactions concurrently.
- Prevent duplicate transaction execution.
- Maintain accurate account balances.
- Prevent overdrafts and race conditions.
- Ensure atomicity using database transactions.
- Maintain an immutable transaction audit trail.
- Generate structured application logs.
- Measure system performance under different worker-thread configurations.

---

## ✨ Key Features

### 1. Customer and Account Management

- Customer registration and management.
- Bank account creation.
- Account balance management.
- Active and inactive account status.
- Transaction history.

### 2. Banking Transactions

- Deposit money.
- Withdraw money.
- Transfer money between accounts.
- Transaction status tracking.
- Transaction validation.
- Support for multiple banking channels.

### 3. Concurrent Transaction Processing

- Bounded worker thread pool.
- Configurable worker-thread count.
- Concurrent transaction execution.
- Pessimistic database row locking.
- Deterministic account-locking order.
- Protection against race conditions and lost updates.

### 4. Transaction Safety

- Database transaction management.
- Idempotency using unique transaction IDs.
- Duplicate transaction prevention.
- Automatic rollback on failures.
- Balance validation.
- Prevention of negative account balances.

### 5. Security

- JWT-based authentication.
- Role-Based Access Control (RBAC).
- BCrypt password hashing.
- Login rate limiting
 