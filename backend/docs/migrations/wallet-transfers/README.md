# Wallet Transfers Migration Proposal (MVP-05D3B)

Status: **Proposed additive migration only.** Neither `wallet-transfers.up.sql.proposed` nor `wallet-transfers.down.sql.proposed` is wired into Spring SQL initialization, Flyway/Liquibase, or startup. All DDL statements in `.proposed` files are enclosed in `/* ... */` comments so they cannot execute accidentally.

Isolated QA integration tests extract and run the exact SQL from:
1. `qa/mariadb-schema.sql`
2. `docs/migrations/wallets/wallets.up.sql.proposed`
3. `docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed`
4. `docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed`

inside a disposable `mariadb:10.4.32` Testcontainers instance only. No personal MariaDB (`127.0.0.1:3306` / `moneylens_db`) is ever touched.

## Schema Rationale & Integrity Guarantees

1. **Separate Immutable Ledger Table (`wallet_transfers`)**
   - Transfers never create `transactions` rows and never alter income/expense reports.
   - `transactions` schema and DTOs remain completely untouched.
   - No `current_balance` cache column is added to `wallets`; wallet balances are always computed deterministically from `opening_balance + assignedIncome - assignedExpense + incomingTransfers - outgoingTransfers`.
   - Transfers are immutable in MVP-05D3B (`POST` + `GET` only; no update/reversal/delete endpoints).
2. **Database-Enforced Same-User Ownership (Composite Foreign Keys)**
   - Both `fk_wt_from_wallet (user_id, from_wallet_id)` and `fk_wt_to_wallet (user_id, to_wallet_id)` reference `wallets (user_id, wallet_id)` (`uq_wallets_user_wallet`) with `ON DELETE RESTRICT ON UPDATE RESTRICT`.
   - Even direct SQL `INSERT` or `UPDATE` attempting to move funds between User A's wallet and User B's wallet is rejected by MariaDB InnoDB itself.
   - `CONSTRAINT chk_wt_distinct_wallets CHECK (from_wallet_id <> to_wallet_id)` blocks self-transfers at DB level.
3. **Integer-VND Monetary Bounds**
   - `amount BIGINT NOT NULL` with `CONSTRAINT chk_wt_amount CHECK (amount >= 1 AND amount <= 999999999999999)`.
   - API request DTO deserializes `amount` as `BigDecimal`, rejects fractional VND (`400 Bad Request`) instead of rounding, and validates exact 64-bit `Long` arithmetic for both source deduction and destination addition.
4. **Canonical Idempotency (`uq_wallet_transfers_user_uuid` + `request_hash`)**
   - `client_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL` + `request_hash BINARY(32) NOT NULL`.
   - `UNIQUE KEY uq_wallet_transfers_user_uuid (user_id, client_uuid)` allows different users to use the same UUID independently while guaranteeing at most one transfer per `(user_id, client_uuid)`.
   - `request_hash` stores a deterministic SHA-256 canonical fingerprint of `(userId, fromWalletId, toWalletId, amount, normalizedNote)` so identical retries replay cleanly (`200 OK`, `Idempotency-Replayed: true`) and payload mismatches fail with `409 Conflict`.
5. **Archive Preservation & Account Deletion Behavior**
   - Archiving a wallet sets `wallets.is_active = 0` without deleting rows; historical transfers and `wallet_id` references remain intact (`ON DELETE RESTRICT`).
   - **Documented account-deletion behavior:** Because `fk_wt_from_wallet` and `fk_wt_to_wallet` use `ON DELETE RESTRICT`, hard-deleting an account (`DELETE FROM users WHERE user_id = ?`) fails if InnoDB attempts `wallets` cascade cleanup before `wallet_transfers`. Any future hard account-deletion routine must explicitly delete `wallet_transfers` (and `transaction_wallet_assignments`) for that `user_id` before deleting `wallets` / `users`.
6. **Concurrency, Lock Ordering & Snapshot Isolation**
   - `WalletTransferService.createTransferForSubject` runs in `@Transactional` (`REPEATABLE READ`) and acquires:
     1. `users(user_id) FOR UPDATE` (`[X]`) — serializes per-user wallet/category/assignment/transfer mutations and blocks concurrent `TransactionService` (`LOCK IN SHARE MODE` `[S]`) writers.
     2. `wallets(MIN(from, to)) FOR UPDATE` then `wallets(MAX(from, to)) FOR UPDATE` — ascending PK order prevents opposite-direction (`A -> B` vs `B -> A`) deadlocks.
     3. Non-locking consistent read on `wallet_transfers (user_id, client_uuid)` — avoids InnoDB `REPEATABLE READ` Gap Lock <-> Insert Intention deadlocks across distinct users.
     4. Consistent balance read via `WalletBalanceRepository.findWalletBalanceByIdAndUserId` **after** holding `users(user_id) [X]` and wallet `[X]` locks — guarantees the MVCC read view starts after all preceding same-user writers have committed, preventing stale balance reads and concurrent overspending.

## Execution Prerequisites & Rollback Notes

1. Prerequisites: `wallets` (MVP-05D2B) and `uq_wallets_user_wallet` from `transaction-wallet-assignments.up.sql.proposed` (MVP-05D2C) must exist first.
2. Run `wallet-transfers.preflight.readonly.sql` first to verify engine, `sql_mode`, `check_constraint_checks`, and prerequisite indexes.
3. Take a verified backup before running `up` or `down`. MariaDB 10.4 DDL statements commit implicitly and cannot be rolled back via `ROLLBACK`.
4. `wallet-transfers.down.sql.proposed` drops `wallet_transfers` (destroying saved transfer ledger rows) while preserving `users`, `wallets`, `categories`, `transactions`, and `transaction_wallet_assignments`.
