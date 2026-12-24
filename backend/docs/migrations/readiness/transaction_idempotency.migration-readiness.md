# Transaction idempotency: migration readiness

Status updated by BACKEND-01: **PREFLIGHT / BACKUP SHA / ISOLATED RESTORE / THREE CORE DDL COMPARISONS: USER-REPORTED successful. Detailed independent acceptance: NOT VERIFIED. Production migration and flag enablement: DEFERRED.**

See [current evidence and QA handoff](../../qa/backend-01-foundation.md). Historical phase statements and pending gates below are not new BACKEND-01 executions or blockers for independent auth development.

Scope is inspection and planning only. QA success grants no production write permission. Normal configuration remains moneylens.transactions.idempotency-enabled=false; this phase has not changed application code or configuration, Android, Figma, local data, or deployment.

## Evidence and current decision

- User supplied: Tests run: 72, Failures: 0, Errors: 0, Skipped: 0; BUILD SUCCESS.
- IDE-read Surefire XML independently totals 72 with no failures/errors/skips; 22 idempotency MariaDB tests passed. See ../../qa/phase-2c1-idempotency-qa-success-evidence.txt and the updated QA report.
- QA image: mariadb:10.4.34. Latest report endpoint: localhost:60420/moneylens_qa_9b0d1bdf878049a7866b6be8e14e1912. No production datasource used for that run.
- Configured XAMPP target: jdbc:mariadb://127.0.0.1:3306/moneylens_db. Client C:/xampp/mysql/bin/mysql.exe exists; its local --version reports Distrib 10.4.32-MariaDB. This is the CLIENT version, not SELECT VERSION() from the server. mysqldump.exe also exists; neither binary check connected to a server.
- Proposed commented production artifact SHA-256: 9855668F93FC133CFC55C9138F253078B08474014447664F047BD9A23CF87CAB. This identifies the current unapproved proposal, not a runnable migration or permission to execute it.
- Historical IDE inspection lacked MONEYLENS_DB_PASSWORD and stopped before connecting. In the subsequent PHASE 2C1-IDEMPOTENCY-BACKUP-VERIFICATION message, the user confirmed successful manual XAMPP preflight: actual server 10.4.32-MariaDB, database moneylens_db, database_gate=PASS, engine_gate=PASS, user_key_gate=PASS; check_constraint_checks/foreign_key_checks/unique_checks all ON; receipt table absent with expected ERROR 1146.
- This is actual preflight evidence supplied by the user, not a new IDE connection. The full SHOW CREATE TABLE output, detailed FK inventory and SQL mode were not included in that summary; do not claim an independent column-by-column production DDL comparison without them.
- This phase connects ONLY to a new Testcontainers MariaDB 10.4.32 instance with synthetic fixtures. See backup-verification.md for the targeted DDL results and the manual backup/restore procedure.
- A credential configured only in another PowerShell session is not inherited by an already-running IDE. Do not paste it in chat, SQL, command arguments, or logs.

BACKEND-01 reconciliation: retain the USER-REPORTED successful CLI connection, inventory, backup SHA, isolated restore and three core DDL comparisons. Do not require repeating that restore merely because the earlier handoff said pending. Detailed acceptance not supplied remains NOT VERIFIED. Production migration work is DEFERRED and does not block isolated BACKEND-02 work; no repeat XAMPP connection is authorized by this update.

## Read-only inspection

For the authorized read-only inspection, the operator can use a hidden interactive password prompt (do not paste the password in chat):
```powershell
& 'C:/xampp/mysql/bin/mysql.exe' '--no-defaults' '--protocol=TCP' '--host=127.0.0.1' '--port=3306' '--user=moneylens_app' '--password' '--database=moneylens_db' '--batch' '--raw' '--execute=source D:/doan2/backend/docs/migrations/readiness/transaction_idempotency.preflight.readonly.sql'
```
This command is for metadata only and was NOT run here. Review the SQL first. Share its output and any error code, not the password. The final missing-table error may be expected as described below.

The preflight file contains only transaction control for a read-only transaction, SELECT, SHOW, and ROLLBACK. It obtains server version/time/database, three complete table definitions, settings, columns, indexes, foreign keys and CHECK expressions. It never selects application rows.

The last SHOW CREATE TABLE transaction_idempotency distinguishes an existing table from ERROR 1146 after confirming the database and sufficient metadata visibility. ERROR 1142/denied privilege is not evidence of absence. Empty information_schema results alone are not proof: restricted accounts may hide objects. Confirm visibility with an authorized operator; do not dump SHOW GRANTS because it can contain authentication hashes.

If the receipt table exists, stop. Compare its complete DDL and aggregate state through a separately reviewed read-only inspection; do not CREATE IF NOT EXISTS, overwrite, DROP, ALTER, or clean up records.

CHECK enforcement is assessed read-only using MariaDB version support, stored CHECK clauses, and session/global check_constraint_checks. This does not empirically prove rejection of invalid production writes. Invalid INSERT probes are prohibited here. Reproduce the actual version/DDL/settings in an isolated container for behavioral checks if they differ from the passing QA environment.

## Compatibility matrix — expected versus actual

Actual results below distinguish the user's verified summary from details not present in the supplied evidence. Full metadata is still needed to close all comparison rows. Any mismatch blocks approval; do not silently adapt the migration or change existing tables.

| Dependency | Passed QA expectation | XAMPP |
| --- | --- | --- |
| Server | QA backend 10.4.34; DDL now separately tested on 10.4.32 | 10.4.32-MariaDB, user-reported actual server |
| users | InnoDB; signed BIGINT user_id NOT NULL PRIMARY KEY; QA parent is minimal, production may have additional columns | engine_gate and user_key_gate PASS reported; full users DDL still needed for independent comparison |
| transactions identifiers | transaction_id signed BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY; user_id signed BIGINT NOT NULL; category_id/source_snap_id signed BIGINT nullable | Unverified |
| transactions values | transaction_type ENUM(INCOME,EXPENSE); title VARCHAR(180); amount DECIMAL(15,2) positive CHECK; merchant_name VARCHAR(180) nullable; transaction_date DATETIME(0); note TEXT nullable | Unverified |
| transactions lifecycle | source_type ENUM(MANUAL,PRODUCT_SCAN,RECEIPT_SCAN,BASKET_SCAN,BARCODE_SCAN), default MANUAL; created_at/updated_at TIMESTAMP; deleted_at DATETIME nullable | Unverified |
| transactions FK | user->users CASCADE; category->categories SET NULL; source_snap->snaps SET NULL; compare UPDATE rules from full DDL | Unverified |
| categories identifiers | category_id signed BIGINT AUTO_INCREMENT PK; user_id signed BIGINT nullable -> users CASCADE | Unverified |
| categories values | name/icon_key VARCHAR(80); type ENUM(INCOME,EXPENSE); color_hex CHAR(7); is_default TINYINT(1) default 0; is_active TINYINT(1) default 1; created_at/updated_at TIMESTAMP | Unverified |
| categories index | UNIQUE(user_id,name,type), plus user/type indexes | Unverified |
| engines/text | InnoDB for parent and transactional tables; categories/transactions utf8mb4_unicode_ci | engine_gate PASS confirms three InnoDB tables; collations need full metadata |
| SQL mode | Strict transactional mode, no unsupported runtime normalization; compare actual session/global modes with QA report/environment | Unverified |
| Integrity switches | check_constraint_checks, foreign_key_checks, unique_checks enabled on migration AND application connections | All three ON in user-reported preflight; verify effective runtime sessions at rollout |
| Receipt existence and constraint names | Absent; no schema-wide FK name collision fk_ti_user on MariaDB 10.4 | Absent, expected ERROR 1146 reported; exact constraint-name inventory still needed |

All QA receipt columns are preserved without type changes:
- idempotency_id BIGINT signed NOT NULL AUTO_INCREMENT PRIMARY KEY.
- user_id BIGINT signed NOT NULL; FK users(user_id), DELETE CASCADE, UPDATE RESTRICT.
- idempotency_key VARBINARY(36) NOT NULL, byte-length CHECK 36.
- fingerprint_version SMALLINT UNSIGNED NOT NULL, CHECK >=1; request_fingerprint BINARY(32) NOT NULL.
- state ENUM(PENDING,COMPLETED) NOT NULL; shape CHECK distinguishes both states.
- transaction_id BIGINT signed nullable, historical ID without FK; ordinary index.
- response_version/response_status SMALLINT UNSIGNED nullable; completed version >=1 and status 201.
- response_body MEDIUMTEXT utf8mb4_bin nullable, completed snapshot JSON_VALID.
- created_at DATETIME(6) NOT NULL; completed_at DATETIME(6) nullable; supplied with UTC_TIMESTAMP(6).
- UNIQUE uq_ti_user_key(user_id,idempotency_key); table InnoDB/utf8mb4_unicode_ci.
- PENDING-no-commit is an application invariant tested in QA, not something the table CHECK alone guarantees.

The production proposal differs from the passing QA DDL only by explicit moneylens_db qualification on the new table and referenced users table. No new category/transaction FK is introduced, no backfill is needed, no existing transaction is assigned a key.

## Preconditions for an approved execution

1. Obtain and archive dated read-only metadata output without financial rows or credentials. Resolve every Unverified cell above, including absence with adequate privileges and all existing FK types/actions.
2. Confirm a reviewed exact file hash, version/SQL-mode compatibility, constraint namespace availability, disk capacity and an execution window. If metadata or proposal changes, invalidate approval and re-review.
3. Check effective runtime flag OFF on every instance/profile/environment/launch override; a false property in the repository alone does not prove runtime configuration.
4. Approve full backup, secured destination, restoration rehearsal, acceptable RPO/RTO, and an operator. Finish backup validation before DDL.
5. Pause all application writers/schedulers and DDL during migration. This is a proposed future operation requiring approval, not performed now. Use a dedicated migration identity; do not give the application CREATE/ALTER/DROP rights.
6. Keep CHECK/FK/unique enforcement ON. Never disable integrity checks to make migration succeed.
7. Execute in a fresh dedicated connection with no pending DML and finite lock/statement deadlines reviewed for the actual server. Metadata lock timeout or an error means STOP; never retry DDL blindly.
8. Separate migration permission from flag-enable permission: an approved table creation alone does not allow turning ON.

## Risk levels

Read-only metadata inspection: LOW operational risk (short metadata reads, no row payload); preflight gates are now supplied by the user, with full metadata review still pending. Additive table DDL: MEDIUM until schema/backup checks complete, because FK validation, metadata locks and implicit commit can affect availability. Flag ON with incompatible Android or mixed writers: HIGH functional/duplicate risk. Full production restore: HIGH/destructive and incident-specific. A proposal cannot reduce these to zero without the missing evidence.

## Commands requiring separate approval — none executed

| Operation | Exact scope | Risk / gate |
| --- | --- | --- |
| Backup | Matching XAMPP mysqldump, full moneylens_db, proposed options below | Sensitive export, disk/I/O, secured location; must validate restoration |
| Restore rehearsal | Import full backup into a disposable isolated MariaDB server with matching version | Writes only isolated server; verify endpoint, no production volumes or network access |
| Production DDL | The single commented CREATE TABLE in transaction_idempotency.production.sql.proposed | Metadata locks, implicit commit, privileges, FK/version compatibility; exact hash and window approval |
| Migration tracking | Record approved artifact hash/operator/time outside DB in protected audit records | No unreviewed INSERT into a migration history table; tooling that adds writes needs separate review |
| Verification | transaction_idempotency.postflight.readonly.sql | Read-only; checks exact DDL/indexes/FK/CHECK, empty table and unchanged parents |
| Optional production restore | Full coordinated database restore only under a separate incident-specific approval | High/destructive risk; cannot use as an automatic down migration |
| Flag ON / Android rollout | Separate coordinated deployment/configuration change | Contract and duplicate risk for legacy clients; not authorized here |

There is no automatic migration resource, no runnable production DDL file, no down script, no backfill, and no production write smoke test. The proposal stays inside a block comment so accidental sourcing is a no-op. A future approved operator must produce/review the runnable artifact from that exact approved DDL; do not assume SELECT gates cause a SQL client to abort automatically.

## Historical backup and verification plan — see current USER-REPORTED status above

The current executable MANUAL-ONLY scripts and updated dump format are documented in [backup-verification.md](backup-verification.md). That procedure supersedes the older command template below: it deliberately omits --databases so the new isolated QA schema is selected by the restore client. No backup/restore script was executed by the agent.

First inspect all moneylens_db table engines, not just the three application tables, plus routines/events/triggers and available storage/backup privilege. Use the XAMPP client version compatible with the actual server. Do not copy an active XAMPP mysql/data directory as a backup.

Use the current manual script in backup-verification.md instead of the superseded --databases/defaults-file template. It creates a new timestamped protected directory, prompts for the password without storing it, and writes SQL through the native --result-file option. It omits --databases so a fresh QA schema can be selected during restore. Do not use PowerShell text redirection/Out-File for SQL.

For a full InnoDB database, single-transaction provides a consistent snapshot with no concurrent DDL. If any tables are nontransactional, do not claim cross-table consistency: keep all writers paused and arrange a separately reviewed backup strategy. Keep the write pause through backup/migration/postflight when no loss is acceptable; approve the availability cost.

Backup acceptance:
- Check client exit code zero, stderr without errors, file exists/nonzero, secured ACLs and enough free storage. Never output the dump contents to logs/chat.
- Record start/end time, client/server versions, target identity, options excluding secrets, and SHA-256 of the dump. Copy to an independently protected destination and compare SHA-256. A hash alone is not proof of recoverability.
- Restore into a disposable server of the actual MariaDB version, bound only to localhost at a separately verified port (never production 3306), no host database volumes, event scheduler OFF, and no application connectivity.
- The --databases dump contains CREATE/USE moneylens_db. Therefore rehearse on a completely separate server; do not import into another schema on the XAMPP server and assume USE statements are harmless.
- Verify DDL, table inventory, constraints, routines/events/triggers, exact table counts and referential integrity without printing financial rows. Compare source aggregates captured during the paused-writer window to restored aggregates; estimates from information_schema.TABLE_ROWS are insufficient.
- Full dumps do not preserve all server users/grants/configuration. Inventory those dependencies securely for restoration, without printing authentication hashes. Disable restored scheduled events until explicitly approved.
- Rehearse the proposed migration against the restored schema on that isolated server after separate approval, retain flag OFF, run postflight, and run compatibility tests using synthetic data isolated from the restored financial data. No restored real data is used for payload logs.
- Document measured restore duration, operator, RPO/RTO acceptance and retention/encryption policy before production DDL approval.

## Failure and recovery

Before flag ON: stop on DDL errors or lost acknowledgement; reconnect read-only and inspect table existence plus SHOW CREATE TABLE. Creation may have succeeded even if the client saw an error. Do not retry, ALTER, or DROP automatically. Leave flag OFF. The default recovery for this additive migration is to retain the unreferenced table for review; no existing table is intended to change.

BEGIN/ROLLBACK cannot undo CREATE TABLE. Do not offer a transactional rollback script. If existing tables unexpectedly differ, pause writers, preserve evidence/backups, and require incident-specific approval before restoring.

After flag ON: retain every receipt. Do not simply revert to a legacy writer or toggle OFF while accepting POST: that writer ignores keys and retries can create duplicates. First block POST/all writers, preserve transactions and receipts together, reconcile uncertain outcomes by existing key, and use an idempotency-capable fix. Keep GET/auth available where feasible.

A full restore can erase transactions accepted after the backup. Never restore only receipts or only transactions; assess binlog/PITR availability rather than assume it exists. Prefer restore to a separate server, verify integrity and post-backup changes, then approve a coordinated cutover. Any destructive production import/DROP/ALTER needs a new explicit approval and a fully reviewed incident plan. No restore was run in this phase.

## Android-compatible rollout — planning only

Current Android was not inspected or modified; it must be treated as NOT CERTIFIED for the required-header contract. Do not infer POST support or persistent-key behavior from earlier read-only GET integration.

1. With backend flag OFF, prepare and verify a separately approved Android release that stores one canonical UUID v4 per user/intended new MANUAL submission before sending; persists the frozen payload and key across retries, process death, restart, token refresh and supported device handoff; never mixes accounts or reuses a key for a new intent.
2. While flag remains OFF, avoid automatic POST retries: the legacy backend still ignores keys. Exclude already-created legacy/local records from automatic upload. Defining a client protocol capability/minimum supported version is a separate design/deployment task, not implemented here.
3. In isolated QA verify Android/server together: identical key/payload on uncertain outcome, 409 handling, 503/unknown-outcome reconciliation, refreshed JWT and unsupported/old clients. No automatic old-data synchronization.
4. After migration approval and successful postflight, maintain flag OFF until every writer path is certified. Under a coordinated POST pause, replace/drain every old backend instance and in-flight write, enforce the approved compatible-client policy, switch the approved flag consistently on all writers, then reopen POST. A mixed OFF/ON writer fleet breaks the guarantee.
5. ON requires the header with no silent fallback for legacy clients. Old clients need an explicit upgrade/read-only experience before switching. GET/login remain compatible. Monitor aggregate status/error counts, latency, deadlocks and receipt invariants without raw keys/JWT/payloads.
6. Any future production write canary is a separate explicit approval; postflight here is read-only. A rollback after accepting ON traffic must follow the write-pause procedure above.

## Sources

- Design: ../../design/transaction-idempotency.md; draft: ../drafts/transaction_idempotency.sql.draft.
- Passed QA schema: ../../../src/test/resources/qa/mariadb-schema.sql and transaction-idempotency.sql.
- [MariaDB constraints](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): integrity requirements and CHECK settings.
- [MariaDB implicit commits](https://mariadb.com/docs/server/reference/sql-statements/transactions/sql-statements-that-cause-an-implicit-commit): DDL cannot be undone with ROLLBACK.
- [MariaDB dump](https://mariadb.com/docs/server/clients-and-utilities/backup-restore-and-import-clients/mariadb-dump): consistent snapshot, backup options and client compatibility.

Current handoff: backup/restore success is USER-REPORTED as recorded above. Remaining independent migration acceptance is NOT VERIFIED and migration is DEFERRED. No real database write is authorized by this document; complete those gates only when production migration is separately requested. Continue independent backend work through the guarded disposable QA environment.
