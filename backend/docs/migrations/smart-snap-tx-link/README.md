# SS-02P Migration Proposal — Smart Snap Scan Transaction Foundation

- **Target engine:** MariaDB 10.4.32 (InnoDB, `utf8mb4_unicode_ci`)
- **Mode:** Additive-only, intentionally inert (`/* ... */` wrapped). Never auto-executed on startup and must **never** be executed against `moneylens_db` without preflight, verified backup, and separate deployment approval.
- **Prerequisites (must exist before running UP):**
  1. `users (user_id BIGINT NOT NULL PRIMARY KEY)` (InnoDB)
  2. `snaps (snap_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL)` (InnoDB, with `FK (user_id) -> users(user_id)`)
  3. `transactions` with `UNIQUE KEY uq_transactions_user_tx (user_id, transaction_id)` (introduced by `transaction-wallet-assignments.up.sql.proposed`)
  4. `wallets` and `transaction_wallet_assignments` (when wallet assignment is used during scan confirmation)

## Schema Audit Findings (Verified on `moneylens_db` via SS-02P.1 Read-Only Preflight)

1. **Verified `moneylens_db.snaps` structure (`InnoDB`, `utf8mb4_unicode_ci`, 10 columns, 0 rows):**
   - `snap_id BIGINT(20) NOT NULL AUTO_INCREMENT PK`
   - `user_id BIGINT(20) NOT NULL` with `fk_snaps_user -> users(user_id) ON DELETE CASCADE ON UPDATE RESTRICT`
   - `image_url VARCHAR(1000) NULL` (already nullable — metadata-only rows keep `image_url = NULL` with zero fake URLs)
   - `barcode_value VARCHAR(100) NULL`
   - `scan_type ENUM('PRODUCT','RECEIPT','BASKET','BARCODE') NOT NULL` (mapped 1-to-1 from `PRODUCT_SCAN`/`RECEIPT_SCAN`/`BASKET_SCAN`/`BARCODE_SCAN`; no redundant `scan_source_type` column is added to `snaps`)
   - `status ENUM('PENDING','PROCESSING','NEED_CONFIRMATION','CONFIRMED','FAILED','DELETED') NOT NULL DEFAULT 'PENDING'`
   - `captured_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP()`
   - `confirmed_at DATETIME NULL`
   - `created_at TIMESTAMP`, `updated_at TIMESTAMP`
   - Confirmation transitions `snaps.status` to `'CONFIRMED'` with `confirmed_at = UTC_TIMESTAMP()` inside the same ACID transaction and rejects `status = 'DELETED'`.
2. **Deferred tables (`scan_items`, `transaction_items`, `products`, `ai_analyses`):**
   - Verified present on `moneylens_db` (`InnoDB`), but structured line-item and AI-analysis persistence remain explicitly out of scope for SS-02P. The SS-02P API rejects unknown/unsupported fields (including item arrays) rather than silently discarding them.

## Integrity Guarantees

1. **Ownership-safe Snap identity & stable client draft UUID (`snaps`):**
   - Additive columns only: `client_uuid` (`CHAR(36) NULL`) and `image_storage_mode` (`ENUM('METADATA_ONLY') NOT NULL DEFAULT 'METADATA_ONLY'`). Existing columns on `snaps` are untouched.
   - `UNIQUE KEY uq_snaps_user_snap (user_id, snap_id)` enables composite ownership foreign keys.
   - `UNIQUE KEY uq_snaps_user_client_uuid (user_id, client_uuid)` with lowercase UUID v4 `CHECK` binds each client draft UUID uniquely per user while allowing `NULL` for non-draft rows.
2. **Ownership-safe 1-to-1 Snap-to-Transaction linkage (`smart_snap_transaction_links`):**
   - Preserves existing `transactions.fk_transactions_snap (ON DELETE SET NULL)` untouched without rewriting historical transactions.
   - Enforces at MariaDB InnoDB level:
     - `PRIMARY KEY (snap_id)` — a Snap can be confirmed into at most one transaction.
     - `UNIQUE KEY uq_sstl_tx (transaction_id)` — a transaction links to at most one Snap.
     - `UNIQUE KEY uq_sstl_user_client_uuid (user_id, client_uuid)` — a client draft UUID can never produce two transactions, even across different `Idempotency-Key`s.
     - Composite FKs `(user_id, snap_id) -> snaps(user_id, snap_id)` and `(user_id, transaction_id) -> transactions(user_id, transaction_id)` reject cross-account linkage (`ERROR 1452`).
3. **Independent durable scan confirmation idempotency (`smart_snap_scan_confirm_idempotency`):**
   - Independent of the disabled MANUAL `transaction_idempotency` feature.
   - `UNIQUE KEY uq_ss_scan_idem_user_key (user_id, idempotency_key)` stores SHA-256 canonical payload fingerprint and serialized JSON response inside the same ACID financial transaction.
   - Soft-deleting a transaction (`transactions.deleted_at`) preserves both `smart_snap_transaction_links` and `smart_snap_scan_confirm_idempotency`, preventing replay resurrection.
4. **Account deletion / privacy purge compatibility:**
   - All FKs on `smart_snap_transaction_links` and `smart_snap_scan_confirm_idempotency` use `ON DELETE CASCADE ON UPDATE RESTRICT`.
   - Note: per `transaction-wallet-assignments/README.md`, `transaction_wallet_assignments.fk_twa_wallet` uses `ON DELETE RESTRICT`; hard account deletion for users with wallet assignments deletes `transaction_wallet_assignments` first before `DELETE FROM users`, leaving zero orphaned Snap, link, or idempotency rows.

## Execution Order (When Separately Approved)
1. Take and verify a fresh backup (`docs/migrations/readiness/backup-moneylens.manual.ps1`).
2. Run `smart-snap-tx-link.preflight.readonly.sql` and confirm zero blockers.
3. Run `smart-snap-tx-link.up.sql.proposed` (uncommented) inside a controlled maintenance window.
4. Keep `moneylens.smartsnap.scan-transactions.enabled=false` until postflight verification passes.
5. Rollback (only before production data is written or after verified backup): run `smart-snap-tx-link.down.sql.proposed`. MariaDB 10.4 DDL statements commit implicitly.
