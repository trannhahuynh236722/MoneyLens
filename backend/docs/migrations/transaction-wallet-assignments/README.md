# Transaction-to-Wallet Association Migration Proposal (MVP-05D2C)

Status: **Proposed additive migration only.** Neither `transaction-wallet-assignments.up.sql.proposed` nor `transaction-wallet-assignments.down.sql.proposed` is wired into Spring SQL initialization, Flyway/Liquibase, or startup. All DDL statements in `.proposed` files are enclosed in `/* ... */` comments.

Isolated QA integration tests extract and run the exact SQL from `wallets.up.sql.proposed` followed by `transaction-wallet-assignments.up.sql.proposed` (and verify `transaction-wallet-assignments.down.sql.proposed`) inside a disposable `mariadb:10.4.32` Testcontainers instance only. No personal MariaDB (`127.0.0.1:3306` / `moneylens_db`) is ever touched.

## Schema Rationale & Ownership Integrity

1. **Separate Association Table (`transaction_wallet_assignments`)**
   - Keeps `transactions` columns, `TransactionController`, `CreateTransactionRequest`, `UpdateTransactionRequest`, and `TransactionResponse` completely unchanged.
   - An unassigned transaction simply has no row in `transaction_wallet_assignments`.
   - Unassignment (`DELETE`) removes the association row without deleting or altering the transaction or wallet.
   - No stored `current_balance` column is introduced anywhere.
2. **Database-Enforced Same-User Ownership (Composite Foreign Keys)**
   - A simple `FOREIGN KEY (wallet_id) REFERENCES wallets(wallet_id)` does **not** prove `transaction.user_id == wallet.user_id` in SQL.
   - Because `transactions.transaction_id` and `wallets.wallet_id` are already `PRIMARY KEY`s, `(user_id, transaction_id)` on `transactions` and `(user_id, wallet_id)` on `wallets` are inherently unique for every row.
   - Adding supporting composite unique indexes (`uq_transactions_user_tx` and `uq_wallets_user_wallet`) enables two composite foreign keys on `transaction_wallet_assignments`:
     - `fk_twa_tx (user_id, transaction_id) -> transactions (user_id, transaction_id)` (`ON DELETE CASCADE`)
     - `fk_twa_wallet (user_id, wallet_id) -> wallets (user_id, wallet_id)` (`ON DELETE RESTRICT`)
   - Even direct SQL `INSERT` or `UPDATE` attempting to link User A's transaction to User B's wallet (regardless of whether `user_id` is set to User A or User B) is rejected by MariaDB InnoDB itself.
3. **0..1 Cardinality & Query Indexes**
   - `PRIMARY KEY (transaction_id)` guarantees at most one active wallet assignment per transaction and zero duplicate assignment rows.
   - `KEY idx_twa_user_wallet_tx (user_id, wallet_id, transaction_id)` supports account-scoped wallet balance and lookup queries without scanning unrelated accounts.
4. **Archive & Soft-Delete Compatibility**
   - `fk_twa_wallet` uses `ON DELETE RESTRICT` so historical assignments cannot be orphaned by physical wallet deletion; wallets are archived (`wallets.is_active = 0`) instead of deleted.
   - Because `transactions` uses soft-delete (`deleted_at DATETIME DEFAULT NULL`), `fk_twa_tx` remains intact if a transaction is soft-deleted; API queries and future balance calculations filter `transactions.deleted_at IS NULL`.
   - **Documented account-deletion note:** Because `fk_twa_wallet` is `ON DELETE RESTRICT`, if a future hard account-deletion routine runs `DELETE FROM users`, it must delete `transaction_wallet_assignments` for that user first before deleting `wallets` / `users` (or rely on explicit cleanup order).

## Prerequisites & Rollback Notes

1. Prerequisite: `wallets` table from MVP-05D2B must already exist.
2. Run `transaction-wallet-assignments.preflight.readonly.sql` first to confirm `transactions` and `wallets` engines (`InnoDB`), `user_id` types (`BIGINT`), and that `transaction_wallet_assignments`, `uq_transactions_user_tx`, and `uq_wallets_user_wallet` do not already exist.
3. Take a verified backup before applying `up` or `down`. MariaDB 10.4 DDL statements (`ALTER TABLE`, `CREATE TABLE`, `DROP TABLE`) commit implicitly and cannot be rolled back with `ROLLBACK`.
4. Note on `ALTER TABLE transactions ADD UNIQUE KEY`: on a large production `transactions` table, verify online DDL metadata lock window during maintenance.
5. `transaction-wallet-assignments.down.sql.proposed` drops `transaction_wallet_assignments` and drops only the two new supporting unique indexes, leaving `users`, `transactions`, and `wallets` rows intact (any saved wallet-to-transaction associations are lost on `DOWN`).
