# Phase 2C1 backup verification — manual handoff

Status updated by BACKEND-01: backup SHA-256, isolated restore, 14 InnoDB tables/21 FKs, baseline 2 users/19 categories and matching three core DDLs are USER-REPORTED successful. They were not reproduced by this agent. Remaining detailed acceptance is NOT VERIFIED; production idempotency migration is DEFERRED and flag remains OFF. See [current evidence and QA handoff](../../qa/backend-01-foundation.md).

The procedures and phase-specific execution statements below describe the earlier manual handoff; they must not be read as denying the later operator-reported restore success.

Streaming repair verified on 2026-11-22: tests/test-restore-streaming.ps1 passed 50/50 assertions on Windows PowerShell 5.1.26100.10068 and 50/50 on PowerShell 7.5.4; final combined runner exit 0. The suite parses the entry point and helper, verifies 2 MiB synthetic binary input, concurrent stdout/stderr floods, Windows argv quoting (both branches), unchanged console encoding, output hashing, early stdin failure, timeout, safe SQL diagnostics, executable resolution, and mocked isolation rejection cases. It requires JDK 17+ and never invokes Docker or the restore entry point. Native-client/ACL/Docker restore behavior remains subject to the operator's manual rehearsal; synthetic tests are not an end-to-end backup test. No real backup/restore or production connection was run for this repair.

Reviewed local script SHA-256 (not backup hashes):
- backup-moneylens.manual.ps1: 66EAAEAA780C070CF26CC12C53D641099D636BD6C3A6E2929A8E4C7005D07430
- restore-moneylens-isolated.manual.ps1 (streaming repair): 47DC1CE89AB0D4E3E03B204583A4CCB264D1E74AB414A31B68110345B329F360. The former 4823B4A6CC38577CD6A8A402A6791A4C3CD5629F53CAE586FDEBCD1DFB90DE96 hash is INVALIDATED.
- restore-streaming.transport.ps1: 9A2BACD96110A759859C2325E59B9F2849FA35352B8F7C61A04A6E2DD64B7017. Review this helper alongside the entry point before execution.
Any script change invalidates these recorded hashes and requires review again.

Safe transport tests (no Docker invocation, real SQL file or database connection):
```powershell
powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File 'D:/doan2/backend/docs/migrations/readiness/tests/test-restore-streaming.ps1'
pwsh.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File 'D:/doan2/backend/docs/migrations/readiness/tests/test-restore-streaming.ps1'
```
ExecutionPolicy Bypass above applies only to each test process; it does not change system policy.

## Evidence

User-reported successful XAMPP preflight in this phase: server 10.4.32-MariaDB, moneylens_db, database_gate/engine_gate/user_key_gate PASS, check_constraint_checks/foreign_key_checks/unique_checks ON, receipt table absent with expected ERROR 1146. Exact execution time and full SHOW CREATE TABLE/FK/SQL-mode output were not supplied; preserve that metadata privately and provide non-sensitive definitions for final review. The supplied summary does not independently establish every column, collation, composite index or FK action.

The production proposal's ONLY parent FK is user_id signed BIGINT -> users.user_id, ON DELETE CASCADE/UPDATE RESTRICT. The reported user_key_gate matches the expected signed BIGINT/not-null/primary-key attributes, and engine_gate matches InnoDB on users/transactions/categories. No new FK to transactions/categories is introduced. QA uses a minimal users fixture; full real users DDL and all current transaction/category FK actions/collations remain a review gate.

Targeted command (completed in this phase, no application startup):
```powershell
.\mvnw.cmd -o -B test "-Dtest=TransactionIdempotencyDdlMariaDb1032Test" "-Dmoneylens.mariadb.ddl.qa=true"
```
Result: **5 tests PASS, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS**, 2026-11-22 around 00:46–00:47 +07:00. Container log:
```text
00:46:58.806 Container is started (JDBC URL: jdbc:mariadb://localhost:58718/moneylens_ddl_e2d1c3629b8e4856ab2ee99777383f4b)
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```
Production DDL is extracted from the commented proposal and asserted equal to the passed QA DDL, ignoring only explicit source-schema qualification. It is rebound to a random moneylens_ddl_ schema. Test checks actual server version, running Testcontainers instance, metadata host/port/catalog, mapped port !=3306; it never loads application datasource properties or credentials.

Coverage: CREATE accepted; 12-column shape and unchanged parents; UNIQUE user/key and independent users; invalid user FK rejection; actual CHECK rejection of invalid completion/key length/version/JSON; valid Vietnamese/emoji JSON; claim rollback; account CASCADE and historical transaction ID without FK.

Development attempts first hit a test-helper compilation error, then an over-strict JDBC URL string check (driver adds URL options). Helper typing and the guard were corrected: host, mapped port and catalog/path are checked explicitly; no constraint expectation was relaxed. The final five tests all passed. The historical 72/72 backend QA remains a separate 10.4.34 run; this is not a claim that the full backend suite ran on 10.4.32.

## 1. Prepare the manual backup

Do not run any migration. Review backup-moneylens.manual.ps1 locally. The agent has not run it. Requirements:
- Pause ALL source writers, scheduled events/jobs, external imports and DDL for the entire dump/data-baseline/metadata-baseline window. An operator must confirm this; the switch is an attestation, not an automatic service stop.
- Account must see/export all tables/views, triggers, routines and events. Successful export with hidden/missing objects is not sufficient; compare inventory against the reviewed preflight.
- All source base tables must be InnoDB. The script refuses known non-InnoDB tables; use a separately reviewed plan if any exist. Three-table engine_gate alone does not establish every database table's engine.
- Use XAMPP mysql.exe and mysqldump.exe 10.4.32, enough storage for the full dump plus a second data-only baseline, and an absolute local NTFS destination outside every Git repository. Secure the disk (for example existing BitLocker policy); ACLs alone are not encryption or protection against administrators.
- Password is entered ONLY into the native hidden --password prompt. No password parameter, environment assignment, plaintext credential file or password logging is used by these scripts. Do not run under a terminal recorder that captures secret input.

Example manual invocation; choose your own private destination:
```powershell
& 'D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1' -BackupRoot 'E:/MoneyLens-private-backups' -DatabaseUser 'moneylens_app' -WritersAndDdlPaused
```
The script creates a timestamp+UUID directory, removes inherited ACLs and allows only the current SID and SYSTEM before sensitive bytes are written. It refuses repository and junction/symlink destinations. It uses --single-transaction --quick --routines --events --triggers --hex-blob and native --result-file, never PowerShell SQL redirection. The dump intentionally omits --databases and skips generated DROP TABLE so the restore can target a new QA schema. It contains application data, not server users/grants/configuration.

It also creates a deterministic data-only export with primary-key ordering. Both exports must be from the SAME paused-writer window; otherwise hashes/counts may legitimately differ and verification must stop. Protect every artifact:
- moneylens.sql, manifest.json and moneylens.sql.sha256.
- data-baseline.sql (also highly sensitive), with its hash in manifest.json.
- dump-errors.private.log and private metadata/count output. Never upload these dumps/logs to Git/chat.

A .partial file or missing manifest is failure, not a completed backup. Do not overwrite/reuse a prior run directory. Script syntax is checked separately; end-to-end real backup behavior awaits the user's manual run.

## 2. Verify bytes and baseline without revealing rows

Check native exit code, private error log, nonzero full dump size, manifest times/client version and ACLs locally. SHA-256 detects changed bytes; it does not prove recoverability. Recompute manually:
```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath 'E:/MoneyLens-private-backups/<run>/moneylens.sql'
Get-Acl -LiteralPath 'E:/MoneyLens-private-backups/<run>'
```
Compare the hash to the script's locally recorded value and manifest, not an untrusted replacement sidecar alone. Copy to a second independently secured location; recompute there and require equality.

Still with writers paused, run backup-verification.readonly.sql in moneylens_db using the user's existing authenticated terminal. It performs only metadata SELECT/SHOW, aggregate exact counts, session settings/prepared SELECT, and read-only transaction control. Save details privately outside Git. No SELECT * or financial row value is returned.

Capture every table's exact count, full column/index/FK/CHECK metadata, and routine/trigger/event inventory. Compare source/restore definitions locally, accounting ONLY for the expected schema-name change. SHOW CREATE definitions for stored objects, security modes and definers also require local review; do not post function/trigger bodies if sensitive. Inventory hidden by privilege must be resolved before accepting the backup.

## 3. Restore ONLY into fresh isolated QA

Review restore-moneylens-isolated.manual.ps1. Do not use phpMyAdmin/XAMPP import or a host mysql command. No source endpoint or target schema is accepted by that script. It verifies a local Docker context and creates:
- A NEW mariadb:10.4.32 container with random name/label, network=none, no published ports, no bind mounts.
- A NEW moneylens_restore_<nonce> schema. It never selects moneylens_db for import.
- tmpfs database and temporary working directories; SQL import and checksum export stream through pipes without temporary SQL files. Sufficient Docker RAM is required for restored rows/indexes. Events remain globally OFF.
- Empty root password ONLY in this inaccessible-network disposable container; production credential is never supplied to Docker.

```powershell
& 'D:/doan2/backend/docs/migrations/readiness/restore-moneylens-isolated.manual.ps1' -BackupDirectory 'E:/MoneyLens-private-backups/<run>' -ExpectedSha256 '<locally recorded 64-hex SHA256>' -RunIsolatedRestore
```
Hash/length must match before starting. The script rechecks container identity/isolation before writes, then locks and rehashes the backup handle and streams its unchanged bytes into docker exec -i mysql through StandardInput.BaseStream. There is no SQL text pipeline, docker cp, or source-file import. Both output pipes drain asynchronously. Failures report stage, exit/timeout/transport status and only parsed MariaDB code, SQLSTATE and line number. Every generated container remains on failure and success for private diagnosis; removal is manual. A timeout kills only the local Docker client: the server-side command may still be running or partly committed. Do not retry against that container.

A dump with CREATE/USE moneylens_db or source-qualified views/routines/triggers/events/FKs is not silently rewritten. The rehearsal fails if it creates the source schema or retains detected source references. Require reviewed schema mapping; never global-search-replace a dump containing financial strings. SQL modes, cross-schema dependencies and DEFINER accounts must be reviewed if import/behavior differs.

## 4. Acceptance after restore

The script exports restored data using the same data-only options and MariaDB version, and requires SHA-256 equality to the source data baseline. The Linux/Windows clients, table ordering or a table without a primary/unique key can affect byte determinism: any mismatch means STOP for private review, not permission to ignore the test or assert corruption/equality.

After import, use a separately reviewed metadata-only verification session in the exact generated container/schema to run backup-verification.readonly.sql. The former docker cp /tmp example is withdrawn because /tmp is tmpfs. Do not use a text pipeline for SQL. Review helper output privately before sharing aggregate PASS/FAIL results. This verification remains an operator action; it was not executed by the agent.
Required:
- Import has no errors; full dump hash and restored data-baseline hash match.
- Every base table count equals the paused source baseline, not an estimated TABLE_ROWS value.
- Columns/types/defaults/collations/indexes/FK actions/CHECK definitions match; all inventory objects are present. Confirm the integrity switches ON.
- Known four application orphan counts are zero in BOTH source and restore. For additional/composite FKs in full preflight, run corresponding aggregate anti-join checks too; this helper is not a substitute for reviewing the full FK inventory.
- No source-qualified dependencies, unexpected source schema, missing definers or active scheduled events.
- No actual POST is sent to the restored real financial data. Any future functional testing uses a separate synthetic schema.
- Record start/end times and restore duration/RPO/RTO acceptance privately. A hash/count-only success is not proof that every stored routine works correctly.

Keep the QA container until private verification is accepted, then manually remove ONLY its exact generated name (docker rm --force <generated-container>). Its tmpfs storage is disposable; there is no automatic --rm. Keep encrypted/ACL-protected backups according to the approved retention policy.

## Remaining approval gates / report back

Return only: backup exit PASS/FAIL, protected location outside Git (path may be redacted), SHA-256 match PASS/FAIL, ACL PASS/FAIL, isolated restore PASS/FAIL, data checksum PASS/FAIL, structure/inventory/count/FK comparison PASS/FAIL, and measured duration. Do NOT send dumps, passwords/JWT, row values, financial payloads or raw error logs.

Future production migration gates only (DEFERRED; not BACKEND-01 blockers):
1. Archive full preflight DDL/FK/SQL-mode and finish independent production-to-QA comparison.
2. Preserve the already USER-REPORTED successful backup/restore; verify the additional second-copy and detailed acceptance items without assuming they were completed.
3. Resolve stored-object/definer/cross-schema dependencies, backup privileges and server configuration/user recovery.
4. Approve the exact DDL artifact/hash, maintenance window, operator/rollback plan and effective flag OFF on every instance.
5. Obtain explicit production migration approval. Flag enablement/Android compatibility remains a separate later approval.

No migration, backup, production restore, Android change, flag enablement or VPS deployment was performed by the agent. Operator-reported backup/restore success is classified above; no repeat restore is required to begin independent BACKEND-02 work. Production migration and flag enablement remain DEFERRED.

Sources: [MariaDB dump](https://mariadb.com/docs/server/clients-and-utilities/backup-restore-and-import-clients/mariadb-dump) for full export options and single-transaction constraints. SHA-256 is a file-integrity check; actual restore and logical comparisons establish the additional recovery evidence.
