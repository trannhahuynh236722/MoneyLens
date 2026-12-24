# MVP-05D4A Additive Migration Proposal: `savings_goals`

All SQL scripts in this folder are **intentionally inert** (`/* ... */` blocks) and are never executed automatically on application startup or against the personal MariaDB database (`moneylens_db` on port `3306`).

## Files

- `savings-goals.preflight.readonly.sql` — Read-only checks for MariaDB version, `sql_mode`, `check_constraint_checks`, `users.user_id` parent compatibility, and absence of `savings_goals`.
- `savings-goals.up.sql.proposed` — Additive DDL creating `savings_goals`.
- `savings-goals.down.sql.proposed` — Rollback DDL dropping `savings_goals`.

## Design & Compatibility Notes

1. **Dependencies:** Only depends on the existing `users (user_id)` InnoDB table. Does not alter `transactions`, `categories`, `wallets`, `wallet_transfers`, or `monthly_budgets`.
2. **Exact Integer VND:**
   - `target_amount`: `BIGINT` constrained to `1..999999999999999`.
   - `initial_amount`: `BIGINT` constrained to `0..999999999999999`.
   - No stored derived `total_saved`, `remaining_amount`, `progress`, or `status` columns; derived dynamically from `initial_amount` (and future MVP-05D4B contributions).
3. **Android Color Mapping (`color_index` `0..6`):**
   Matches `categoryBackgrounds` in `FinanceComponents.kt` and `SavingsGoalsScreens.kt`:
   - `0` -> `#FFE9CF`
   - `1` -> `#E3F1FF`
   - `2` -> `#FBE2EC`
   - `3` -> `#EEE6FF`
   - `4` -> `#E3F3ED`
   - `5` -> `#FFE9D5`
   - `6` -> `#E7E6F0`
4. **Client UUID Idempotency:**
   `UNIQUE KEY uq_sg_user_client_uuid (user_id, client_uuid)` enforces per-account idempotency for future sync/migration without leaking or colliding across different users. MariaDB permits multiple `NULL` `client_uuid` rows per user.
5. **Delete & Archive Policy:**
   Physical deletion (`DELETE`) is intentionally omitted in MVP-05D4A to preserve future contribution history (`MVP-05D4B`). Lifecycle archiving uses `is_active` (`1` = active, `0` = archived). Any future soft-delete or hard-delete decision must preserve or explicitly settle linked contributions.

## Operational Backup & Rollback Risks

- **Pre-migration backup:** Always execute `backend/docs/migrations/readiness/backup-moneylens.manual.ps1` and verify restore integrity before applying `savings-goals.up.sql.proposed` to a persistent database.
- **Rollback risk:** Executing `savings-goals.down.sql.proposed` (`DROP TABLE IF EXISTS savings_goals`) is destructive to persisted savings goal records and must only run after taking a verified backup. If MVP-05D4B `savings_contributions` FK exists later, drop dependent child tables before dropping `savings_goals`.
