# Monthly Budgets Migration Proposal (MVP-05D3C)

Status: **Proposed additive migration only.** Neither `monthly-budgets.up.sql.proposed` nor `monthly-budgets.down.sql.proposed` is wired into Spring SQL initialization, Flyway/Liquibase, or startup. All DDL statements in `.proposed` files are enclosed in `/* ... */` comments so they cannot execute accidentally.

Isolated QA integration tests extract and run the exact SQL from:
1. `qa/mariadb-schema.sql`
2. `docs/migrations/wallets/wallets.up.sql.proposed`
3. `docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed`
4. `docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed`
5. `docs/migrations/monthly-budgets/monthly-budgets.up.sql.proposed`

inside a disposable `mariadb:10.4.32` Testcontainers instance only. No personal MariaDB (`127.0.0.1:3306` / `moneylens_db`) is ever touched.

## Schema Design & Integrity Guarantees

1. **Overall & Category Uniqueness (`scope_key` Generated Column)**
   - MariaDB `UNIQUE KEY (user_id, budget_month, category_id)` allows multiple rows with `category_id IS NULL`.
   - `monthly_budgets` adds a persistent generated column `scope_key`:
     - `'OVERALL'` when `category_id IS NULL`
     - `CONCAT('CAT:', category_id)` when `category_id IS NOT NULL`
   - `UNIQUE KEY uq_mb_user_month_scope (user_id, budget_month, scope_key)` guarantees at the database level:
     - At most one overall budget per `(user_id, budget_month)`.
     - At most one category budget per `(user_id, budget_month, category_id)`.
   - `category_id` remains genuinely `NULL` for overall budgets.
2. **Canonical Month Representation (`budget_month`)**
   - `budget_month CHAR(7) CHARACTER SET ascii COLLATE ascii_bin NOT NULL` stores canonical `YYYY-MM`.
   - `chk_mb_month` enforces `^[1-9][0-9]{3}-(0[1-9]|1[0-2])$` (valid SQL years `1000..9999`, months `01..12`), avoiding day-of-month ambiguity and timezone conversion.
3. **Database-Enforced Category Ownership Including System Categories (`user_id IS NULL`)**
   - `categories` supports shared system categories (`user_id IS NULL`) alongside user-owned categories (`user_id > 0`).
   - A naive nullable composite FK `(user_id, category_id)` would allow InnoDB `MATCH SIMPLE` to skip FK validation whenever the owner column is `NULL`, which would silently permit cross-user category references.
   - Instead, `monthly-budgets.up.sql.proposed` adds an additive persistent generated column on `categories`:
     - `owner_scope_id BIGINT GENERATED ALWAYS AS (COALESCE(user_id, 0)) PERSISTENT`
     - `UNIQUE KEY uq_categories_owner_cat (owner_scope_id, category_id)`
   - On `monthly_budgets`, `category_owner_scope BIGINT DEFAULT NULL` is constrained by BOTH:
     - `chk_mb_category_scope`: requires `(category_id IS NULL AND category_owner_scope IS NULL)` OR `(category_id IS NOT NULL AND category_owner_scope IS NOT NULL AND (category_owner_scope = 0 OR category_owner_scope = user_id))`.
     - `fk_mb_category_owner (category_owner_scope, category_id) REFERENCES categories (owner_scope_id, category_id) ON DELETE RESTRICT ON UPDATE RESTRICT`.
   - Together, even direct SQL `INSERT`/`UPDATE` cannot:
     - link User A's budget to User B's private category (`category_owner_scope` cannot be `B`, and `(0, catB)` / `(A, catB)` do not exist in `categories`),
     - link a non-existent `category_id`,
     - delete or reassign ownership of a category referenced by a budget.
   - Prerequisite verified by preflight: no `categories` row has `user_id <= 0` (`users.user_id` is positive).
4. **Integer-VND Monetary Limit (`limit_amount`)**
   - `limit_amount BIGINT NOT NULL` with `chk_mb_limit_amount CHECK (limit_amount >= 1 AND limit_amount <= 999999999999999)`.
   - API request DTOs parse `limitAmount` as `BigDecimal`, reject fractional values (`400 Bad Request`) without silent rounding, and convert via `longValueExact()`.
   - Budgets are spending limits only; creating/updating/deleting budgets never alters `wallets`, `wallet_transfers`, or `transactions`.
5. **Non-Destructive Compatibility & Account Deletion Note**
   - Adding `owner_scope_id` as a `GENERATED ALWAYS AS ... PERSISTENT` column on `categories` does not modify existing columns or break explicit-column `INSERT` statements.
   - `fk_mb_category_owner` uses `ON DELETE RESTRICT` to protect category/budget history. Any future hard account-deletion routine (`DELETE FROM users WHERE user_id = ?`) must delete `monthly_budgets` for that `user_id` before deleting `categories` / `users`.

## Execution Prerequisites, Backup & Rollback Notes

1. Run `monthly-budgets.preflight.readonly.sql` first in a read-only transaction to confirm InnoDB, `utf8mb4_unicode_ci`, `sql_mode`, `check_constraint_checks = ON`, `invalid_zero_user_categories = 0`, and that `owner_scope_id` / `monthly_budgets` do not already exist.
2. Take a verified logical/physical backup before executing `monthly-budgets.up.sql.proposed` or `monthly-budgets.down.sql.proposed`.
3. MariaDB 10.4 DDL statements (`ALTER TABLE`, `CREATE TABLE`, `DROP TABLE`) commit implicitly and cannot be rolled back with `ROLLBACK`.
4. Note on `ALTER TABLE categories`: on a large production table, schedule during maintenance window for metadata lock / persistent column backfill.
5. `monthly-budgets.down.sql.proposed` drops `monthly_budgets` (removing saved remote budget limits) and removes `uq_categories_owner_cat` + `owner_scope_id` from `categories`, preserving all `users`, `categories`, `transactions`, `wallets`, `transaction_wallet_assignments`, and `wallet_transfers` data.
