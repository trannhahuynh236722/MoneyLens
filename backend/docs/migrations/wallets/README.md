# Wallet Foundation Migration Proposal (MVP-05D2B)

Status: **Proposed additive migration only.** Neither `wallets.up.sql.proposed` nor `wallets.down.sql.proposed` is wired into Spring SQL initialization, Flyway/Liquibase, or startup. All SQL statements in `.proposed` files are enclosed in `/* ... */` comments so they cannot execute accidentally.

Isolated QA integration tests extract and run the exact SQL from `wallets.up.sql.proposed` (and test `wallets.down.sql.proposed`) inside a disposable `mariadb:10.4.32` Testcontainers instance only. No personal MariaDB (`127.0.0.1:3306` / `moneylens_db`) is ever touched.

## Schema Design & Integrity Guarantees

1. **Ownership & Foreign Key (`users.user_id`)**
   - `wallets.user_id` is signed `BIGINT NOT NULL`, matching `users.user_id`, with `CONSTRAINT fk_wallets_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE ON UPDATE RESTRICT`.
   - Existing `users`, `categories`, and `transactions` tables are **not modified**.
2. **Integer-VND Monetary Semantics**
   - `opening_balance BIGINT NOT NULL DEFAULT 0` with `CHECK (opening_balance >= 0 AND opening_balance <= 999999999999999)` matches Android `FinanceWallet.openingBalance: Long` (`0..999_999_999_999_999L`).
   - API DTOs deserialize `openingBalance` as `BigDecimal`, explicitly reject fractional VND amounts (`stripTrailingZeros().scale() > 0`) with `400 Bad Request` instead of silently rounding, and convert via `longValueExact()`.
   - No duplicated `current_balance` column is stored; derived balances will be computed later from `opening_balance`, assigned transactions, and transfers.
3. **Wallet Name Uniqueness Policy**
   - Service layer trims leading/trailing whitespace (`name.strip()`, `1..50` chars) and checks case-insensitive duplicates across the user's wallets (`equalsIgnoreCase`) under a per-user `FOR UPDATE` lock.
   - Database enforces `UNIQUE KEY uq_wallets_user_name (user_id, name)` under `utf8mb4_unicode_ci`, providing DB-level defense against concurrent duplicate creation.
   - **Documented collation caveat:** MariaDB `utf8mb4_unicode_ci` is both case-insensitive and accent-insensitive (`Cafe` and `Café` collide at DB level), so any `DuplicateKeyException` from `uq_wallets_user_name` is mapped to `409 Conflict`.
4. **Client UUID Idempotency (`client_uuid`)**
   - `client_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL` with `UNIQUE KEY uq_wallets_user_client_uuid (user_id, client_uuid)` and lowercase canonical UUID `CHECK`.
   - MariaDB allows multiple `NULL` values in `UNIQUE (user_id, client_uuid)` for server-only creates without a client UUID, while enforcing at most one row per `(user_id, client_uuid)` when a client UUID is supplied.
   - Retrying `POST /api/v1/finance/wallets` with the same `clientUuid` and equivalent normalized create payload returns the existing wallet (`200 OK`, `Idempotency-Replayed: true`) without inserting a duplicate; retrying the same `clientUuid` with a different create payload returns `409 Conflict`.
5. **Archive & Default Wallet Consistency**
   - Archiving sets `is_active = 0` and `is_default = 0` without deleting the row, preserving the `wallet_id` for future historical transaction/transfer references.
   - `CHECK (NOT (is_active = 0 AND is_default = 1))` guarantees at database level that an archived wallet can never remain active default.
   - **Single-default concurrency guarantee & limitation:** MariaDB `10.4.32` does not support partial unique indexes (`WHERE is_default = 1`). Single-default-per-user is enforced by acquiring an InnoDB row lock on the owning user (`SELECT user_id FROM users WHERE user_id = ? FOR UPDATE`) and locking the user's wallet rows (`FOR UPDATE`) inside `@Transactional` before clearing `is_default` and updating the target wallet. This serializes concurrent `POST`, `PUT`, `archive`, and `default` calls per user, with the documented limitation that direct out-of-band SQL writers bypassing the service lock are not blocked by a partial unique index.

## Execution Prerequisites & Rollback Notes

1. Run `wallets.preflight.readonly.sql` in a read-only transaction to confirm `users.user_id` is signed `BIGINT`, InnoDB + `utf8mb4_unicode_ci` are active, `check_constraint_checks = ON`, and `wallets` does not already exist.
2. Take a verified logical/physical backup before running `wallets.up.sql.proposed`.
3. MariaDB 10.4 DDL statements (`CREATE TABLE`, `DROP TABLE`) perform an **implicit commit**. `ROLLBACK` cannot undo DDL.
4. Once transactions or transfers reference `wallets.wallet_id` in future milestones, running `wallets.down.sql.proposed` would require removing/detaching dependent foreign keys first and would erase wallet metadata; always snapshot data before any rollback.
