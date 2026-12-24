# SS-01 Migration Proposal — Smart Snap Credit & Entitlement Foundation

- **Target engine:** MariaDB 10.4.32 (InnoDB, `utf8mb4_unicode_ci`)
- **Mode:** Additive-only, intentionally inert (`/* ... */` wrapped). Never auto-executed on startup and must **never** be executed against `moneylens_db` without preflight, verified backup, and separate deployment approval.
- **Tables added:**
  1. `smart_snap_entitlement_grants`
  2. `smart_snap_analysis_requests`
  3. `smart_snap_credit_ledger`

## Key Integrity Guarantees
1. **Exactly-once lifetime grant:** `UNIQUE (user_id, grant_key)` with `CHECK (grant_key = 'LIFETIME_FREE_10' AND credits_granted = 10)`.
2. **Idempotent request tracking:** `UNIQUE (user_id, idempotency_key)` with strict lowercase UUID v4 regex check and 64-hex SHA-256 `request_fingerprint`.
3. **Mutually exclusive `COMMIT` and `RELEASE`:** Generated stored column `settlement_slot` (`1` for `COMMIT`/`RELEASE`, `NULL` for `GRANT`/`RESERVE`) + `UNIQUE (request_id, settlement_slot)`. MariaDB 10.4 allows multiple `NULL`s in a UNIQUE index while rejecting two rows with `(request_id, 1)`.
4. **Cross-account ownership isolation:** Composite FKs `(user_id, grant_id)` and `(user_id, request_id)` prevent ledger entries from referencing another user's grant or request.
5. **Safe account deletion / privacy purge:** All child FKs use `ON DELETE CASCADE ON UPDATE RESTRICT` so `DELETE FROM users WHERE user_id = ?` succeeds cleanly without FK-1451 errors or orphan rows. Application code exposes no DELETE operations on grants, requests, or ledger rows.
6. **Deferred `snap_id` link:** No FK to `snaps` is created in SS-01; ownership-safe `(user_id, snap_id)` linkage is deferred to SS-02P.

## Execution Order (When Approved for Deployment)
1. Take and verify a fresh backup (`docs/migrations/readiness/backup-moneylens.manual.ps1`).
2. Run `smart-snap-credits.preflight.readonly.sql` and confirm zero conflicts.
3. Run `smart-snap-credits.up.sql.proposed` (uncommented) inside a controlled deployment window.
4. Rollback (if ever needed): run `smart-snap-credits.down.sql.proposed` (drops only the 3 new tables; `users`, `transactions`, and all Finance tables remain untouched).
