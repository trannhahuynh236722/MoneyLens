# MVP-05D4B Additive Migration Proposal: `savings_contributions`

All SQL scripts in this folder are **intentionally inert** (`/* ... */` blocks) and are never executed automatically on application startup or against the personal MariaDB database (`moneylens_db` on port `3306`).

## Files

- `savings-contributions.preflight.readonly.sql` — Read-only checks for MariaDB version, `sql_mode`, `check_constraint_checks`, `users` / `wallets` / `savings_goals` compatibility, `uq_wallets_user_wallet`, and absence of `savings_contributions`.
- `savings-contributions.up.sql.proposed` — Adds `uq_sg_user_goal (user_id, goal_id)` on `savings_goals` and creates `savings_contributions`.
- `savings-contributions.down.sql.proposed` — Drops `savings_contributions` and removes `uq_sg_user_goal`.

## Design & Compatibility Notes

1. **Prerequisites:**
   - `users (user_id)`
   - `wallets (user_id, wallet_id)` with `uq_wallets_user_wallet` (`MVP-05D2B` + `MVP-05D2C`)
   - `savings_goals` (`MVP-05D4A`)
2. **Accounting Semantics (Tracking Only):**
   - Contributions adjust **only** derived Savings Goal totals (`totalSaved = initialAmount + SUM(active contributions)`).
   - Contributions never modify `initial_amount`, never insert into `transactions` or `wallet_transfers`, and never alter wallet balances.
   - `wallet_id` is nullable metadata protected by `CONSTRAINT fk_sc_wallet FOREIGN KEY (user_id, wallet_id) REFERENCES wallets (user_id, wallet_id) ON DELETE RESTRICT ON UPDATE RESTRICT` (`MATCH SIMPLE` in InnoDB permits `wallet_id IS NULL` while enforcing same-owner reference whenever `wallet_id IS NOT NULL`).
3. **Composite Ownership Protection:**
   - `uq_sg_user_goal (user_id, goal_id)` on `savings_goals` + `fk_sc_goal (user_id, goal_id)` enforces at the database layer that a contribution can never belong to a goal owned by a different user.
4. **Soft Deletion & UUID Idempotency:**
   - Soft deletion sets `deleted_at` (`DATETIME NULL`) instead of physical deletion, preserving audit history and excluding deleted rows from active lists and `SUM(amount)`.
   - `UNIQUE KEY uq_sc_user_client_uuid (user_id, client_uuid)` enforces per-account idempotency. Because deleted rows retain `client_uuid`, retrying a previously soft-deleted `client_uuid` fails deterministically with `409 Conflict` rather than silently recreating it.
5. **Goal Archiving & Account Deletion:**
   - Archiving a goal (`savings_goals.is_active = 0`) leaves historical `savings_contributions` rows intact and readable while rejecting new `POST` contributions.
   - `fk_sc_goal` and `fk_sc_wallet` use `ON DELETE RESTRICT` to prevent accidental child loss; account deletion (`DELETE FROM users`) cascades `savings_contributions` (`fk_sc_user`) and `savings_goals` (`fk_sg_user`)—note `fk_sc_user` / `fk_sc_goal` ordering requires dropping child contributions before parent goals/wallets if manually purging a user.

## Operational Backup & Rollback Risks

- **Pre-migration backup:** Always execute `backend/docs/migrations/readiness/backup-moneylens.manual.ps1` and verify restore integrity before applying `savings-contributions.up.sql.proposed` to a persistent database.
- **Rollback risk:** Executing `savings-contributions.down.sql.proposed` permanently drops `savings_contributions` and removes `uq_sg_user_goal` from `savings_goals`. Take a verified backup first.
