# Restore comparison repair — investigation and usage

## Final development recovery handoff (2026-12-02)

The operator explicitly accepted a temporary LOCAL-DEVELOPMENT-ONLY exception
for the same-physical-SSD copy and unavailable exact RPO/RTO measurements.
This is not production disaster recovery acceptance.

A new second copy was made outside Git at:
C:/Users/Tran Huynh Chi/MoneyLens-private-recovery-copy-4cc0d9893afc406c8804e5a1b7b236a5
Its ACL is separately protected with inheritance disabled, allowing only the
current SID and SYSTEM. All six original-artifact hashes match the accepted
evidence, including the full SQL and data baseline. EFS encryption was attempted
but unavailable; encryption is not claimed. C: and D: share one physical SSD,
so this does not protect against physical disk failure.

The exact runbook says “Copy to a second independently secured location;
recompute there and require equality.” It does not explicitly demand a separate
physical device. The same-SSD limitation is nevertheless explicitly acknowledged
in the receipt, without waiving any technical verification.

Existing Docker inspection gave creation 2026-12-02T12:11:34.808559001Z and
start 2026-12-02T12:11:34.92340792Z. The saved first QA capture was last written
2026-12-02T12:28:10.8990376Z. The observed interval is 996.0904786 seconds,
using UTC on both sides. It is NOT an import-duration or measured RTO value.
Actual restore start/end/duration, RPO and RTO remain null/unavailable.
The operator accepted this lack of measurements for local development only.
No restore was repeated to measure it.

restore-verification.receipt.json was CREATED in the current 24-table backup
directory. It records the accepted technical evidence, matching second-copy
hashes, the timing limitations and the explicit development-only exception.
The existing Resolve-VerifiedBackupReceipt function validated the actual receipt.
The private recovery-finalization.private.json preserves supporting details.
Only newly generated timing documentation was corrected after detecting a UTC
conversion error; the original SQL, manifest and captured metadata were untouched.

The operator's next command runs recover-local-from-verified-backup.manual.ps1
with this receipt. That wrapper runs the existing password recovery helper,
then verify-db-auth.ps1, then start-local.ps1 -SkipCompile, stopping at any
failure. All password entry stays in existing hidden prompts. The wrapper passed
PowerShell syntax validation and was NOT executed by the agent. No passwords
were changed, and backend readiness on 8081 is not yet claimed.
The QA container was preserved. No technical checks, backup or restore were repeated.

The previous blocked-state notes below are historical and superseded by this
explicit development-only acceptance and newly verified second copy.


## Latest completion (2026-12-02)

Technical metadata and FK comparison: PASS. Final restore acceptance: BLOCKED.
No receipt was issued and no password was changed.

The existing container was inspected using the operator's exact Docker executable
and desktop-linux context. Identity, nonce label, MariaDB 10.4.32 linux/amd64 image,
local named-pipe endpoint, network=none, no published ports, no persistent mounts,
tmpfs database/tmp storage, and running state passed.

Both live databases returned explicit aggregate counts of zero for routines,
triggers, events and views. Fresh metadata captures use an unambiguous
marker/section_name/object_count result followed by MONEYLENS_EMPTY, the
section name and zero, at the exact section position. The verifier accepts only
zero evidence for StoredRoutines, Triggers and Events; nonzero, missing, malformed,
truncated, duplicate or contradictory evidence fails. Historical missing headers
are still rejected. No original output was edited or silently completed.

The original QA SQL mode difference remains documented below. Only the new QA
verification connection executed SET SESSION sql_mode with the exact source mode.
The same connection's SQL variables result confirmed the effective mode before
comparison. Subsequent connections confirmed that QA global/default modes were
unchanged. No SET GLOBAL or source configuration change occurred. Session
alignment is not evidence that application runtime settings are identical.

All 13 sections now MATCH: 24 tables, 249 columns, 141 index rows, 102 key rows,
36 FK rules, 43 CHECKs, zero stored objects, 24 exact counts totalling 23 rows,
and four zero known-orphan counts. A separate ordered full-FK mapping comparison
included referenced schemas and ordinal positions. All 36 declared FK anti-joins
returned zero on both databases, including seven composite FKs. Composite checks
exclude rows with any NULL FK component and use NOT EXISTS for the complete
ordered column relationship. There are no cross-schema FK references,
unexpected QA schemas or source schema in QA. With zero views/stored objects,
there are no stored-object definers/security modes/dependencies to review.
Event scheduler is OFF on both servers.

Every historically present source metadata/count section matched the fresh source
capture. No observable schema/count drift was found. This cannot rule out
equal-count application-row changes and does not fabricate historical object
headers or historical row-content evidence. The previously operator-confirmed
successful import and restored data checksum were reused without repeating them.

Backup SHA-256, manifest length/hash, sidecar and data-baseline hash passed.
The baseline hash was B9306C41FF8360859721556CA3B56196908D504C81D9C9E2A4484CF60B9AA480.
Backup ACL inheritance is disabled and access is restricted to the current SID
and SYSTEM. Original backup, manifest, sidecar, baseline and source/QA captures
were hashed before/after and are unchanged. Original backup/restore script and
verification SQL hashes remain those listed below.

Detailed evidence is private, outside Git, in the current backup directory under:
acceptance-evidence-20261202T130916889Z-f2fc4affc0ae448f8c02d77a4e644b3d.
Earlier interrupted evidence directories contain only partial read-only
inspection results and are not acceptance evidence. No SQL records were printed.

### Recovery helper and validation

Only the stale embedded Java datadir prefix changed from xampp-new to xampp-new2.
The actual datadir was verified live. No other stale XAMPP paths remain in the
helper. Credential prompts, JDBC prepared statements, grants checks and receipt
validation are unchanged. PowerShell syntax passed and the embedded Java compiled
without executing the helper or accessing passwords. Nonsecret compilation
artifacts are under ignored backend/target; the initial compiler attempt also
left a nonsecret temporary directory after cleanup was denied.

The original 38 fixture tests pass on PowerShell 5.1 after the parser extension.
Eight new explicit-empty tests pass on both PowerShell 5.1 and 7.5.4.
No Android/Maven suite, backup, restore, migration or password mutation was run.

The recovery helper requires a receipt with restoreVerified=true,
schemaAndCountsMatch=true, sourceDatabase=moneylens_db, ddlMismatches=0,
tablesMatched>0, backupDirectory, sqlFile, and sqlSha256. It checks the referenced
SQL exists, is nonempty and hashes correctly, then checks live table cardinality
against the receipt. For this backup tablesMatched must be 24. Its implicit
latest-receipt search is avoided by the explicit current-backup path below.

### Mandatory outstanding evidence

backup-verification.md requires a second independently secured copy and a
matching recomputed hash (section 2), and historical restore timing/operator
RPO/RTO acceptance (section 4). Neither is evidenced here. The operator reports
no second physical storage device. Another partition is not a physically
independent copy; no such claim or copy was made. These existing requirements
were not waived, and restore-verification.receipt.json was NOT created.

Once those requirements are genuinely satisfied and a valid receipt has been
issued for this exact 24-table backup, the single interactive recovery command is:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "D:\doan2\backend\reset-moneylens-app-password.ps1" -ReceiptPath "D:\MoneyLens-private-backups\moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d\restore-verification.receipt.json"
```

This command is prepared, not executed. The current receipt is absent, so recovery
remains blocked. At the hidden NEW/confirmation prompts the operator may privately
enter the original desired application password. Never put it in arguments,
chat or logs. The backend has not been started; port 8081 recovery is not claimed.

Files changed in this completion:
- backend/reset-moneylens-app-password.ps1
- backend/docs/migrations/readiness/verify-moneylens-restore.manual.ps1
- backend/docs/migrations/readiness/verify-moneylens-restore.notes.md

Files created:
- backend/docs/migrations/readiness/complete-moneylens-acceptance.readonly.ps1
- backend/docs/migrations/readiness/tests/test-acceptance-empty-evidence.ps1
- backend/docs/migrations/readiness/tests/test-recovery-helper-compile.ps1

## Earlier investigation (preserved historical findings)


This is a tooling investigation, not a restore acceptance receipt. No backup,
restore, database connection, migration, password change or container mutation
was performed.

## Causes

The previous interactive comparison is not saved in this workspace: searches for
its success/error strings and metadata filenames found no existing comparator.
The supplied error sequence and a local PowerShell reproduction establish:

- An ordered dictionary entry named `Keys` shadows its adapted `.Keys`
  member. Reproduction with Server/Keys/Events entries returned the key-header
  value from `$dictionary.Keys`, while `GetEnumerator()` returned the three
  actual entries. The loop therefore searched for a header as a section name.
  The new script iterates an explicit array of Name/Header descriptors.
- PowerShell arrays do not expose the reported instance `.Contains()` method.
  The new code uses ordinal comparisons, dictionary ContainsKey and typed
  HashSet.Contains; no array Contains call.
- An `else` submitted as a separate statement cannot attach to an earlier
  completed `if`. The file keeps complete conditional blocks together.
- The old unconditional success diagnostic was reachable after a failed loop.
  The new code returns a failed result on exceptions, requires all 13 sections,
  and prints PASS only after integrity checks and every comparison succeed.
  Failure exits 1; success exits 0.
- Both saved outputs are literal tab-delimited batch output. Empty fields and
  single-row sections must survive PowerShell enumeration. The parser retains
  field bytes, validates width, and comparisons explicitly materialize arrays.
- Neither saved file contains routine, trigger or event headers. MariaDB batch
  clients can omit empty result sets. Missing headers cannot distinguish empty
  inventories from incomplete capture, so these sections fail closed. Do not
  insert headers into the private originals to manufacture evidence.

## Files created

- `verify-moneylens-restore.manual.ps1`: complete standalone verifier and pure
  comparison functions, with no database or Docker commands.
- `tests/test-verify-moneylens-restore.ps1`: synthetic fixture runner and CLI
  failure-exit check.
- `tests/fixtures/restore-metadata.synthetic.json`: public synthetic inputs only.
- This investigation/usage note.

Existing backup/restore scripts and verification SQL were not edited. Existing
unrelated workspace changes were left untouched. Private metadata was not copied
into the repository.

## Comparison contract

Run with PowerShell 5.1 or 7. Provide existing files and the backup directory:

```powershell
$backup = '<existing private backup directory>'
& 'D:/doan2/backend/docs/migrations/readiness/verify-moneylens-restore.manual.ps1' -BackupDirectory $backup -SourceMetadata "$backup/source-metadata/source-verification.out.txt" -QaMetadata "$backup/source-metadata/qa-verification.out.txt"
```

Defaults select source moneylens_db and the supplied QA schema
moneylens_restore_a00de6fb476b41da81ea448f14f95ada. Parameters permit explicit
schema names for other comparisons. No file is generated by the verifier.

Input is header-bearing MariaDB batch TSV, not pretty tables, vertical output,
or output produced with --skip-column-names. Headers must match the unchanged
SQL exactly and appear once, in SQL order. Empty inventories must have explicit
headers. Unknown/malformed rows, missing headers, invalid counts, absent
integrity variables, disabled integrity switches and nonzero known orphan
counts fail. Every base table must have exactly one exact count.

Only these value normalizations are allowed:
1. The selected schema_name field must match each side's supplied schema, then
   maps to a common placeholder. Schema references elsewhere remain literal.
2. A MariaDB package suffix of the form epoch:upstream+maria~distribution may
   be removed only if its embedded upstream version equals the server version.
   Unknown suffixes are not rewritten.
3. SQL modes are sorted ordinally, preserving every token and duplicate.

Rows are compared as ordinal multisets: order is irrelevant, duplicates remain
significant. No values are trimmed, folded, unescaped or ignored. Column
definitions, index definitions, key relationships, FK actions and CHECK clauses
are compared literally. This SQL's routine/trigger/event projections describe
inventories, not full stored-object bodies.

## Automated results (2026-12-02)

38/38 tests passed on Windows PowerShell 5.1.26100.10068 and PowerShell 7.5.4,
each with exit 0. Coverage includes all requested fixtures, every section
missing from both sides, explicit empty inventories, singleton rows, empty
fields, malformed rows/parser exceptions, duplicate headers, case differences,
added/removed/duplicate SQL modes, differing versions, invalid packaging,
missing table counts and nonzero orphan counts. The CLI without required
inputs returns nonzero without PASS.

```powershell
powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File backend/docs/migrations/readiness/tests/test-verify-moneylens-restore.ps1
pwsh.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File backend/docs/migrations/readiness/tests/test-verify-moneylens-restore.ps1
```

## Actual saved-output comparison (2026-12-02)

Overall FAIL, exit 1. This is not evidence of restore corruption.

| Section | Source / QA rows | Result |
| --- | --- | --- |
| Server identity | 1 / 1 | MATCH after permitted schema/version normalization |
| SQL variables | 4 / 4 | FAIL: SQL mode membership differs |
| Table inventory | 24 / 24 | MATCH |
| Column definitions | 249 / 249 | MATCH |
| Indexes | 141 / 141 | MATCH |
| Key relationships | 102 / 102 | MATCH |
| Foreign key rules | 36 / 36 | MATCH |
| CHECK constraints | 43 / 43 | MATCH |
| Stored routines | Unknown / unknown | FAIL: both headers missing |
| Triggers | Unknown / unknown | FAIL: both headers missing |
| Events | Unknown / unknown | FAIL: both headers missing |
| Exact per-table counts | 24 / 24 | MATCH |
| Known orphan relationships | 4 / 4 | MATCH, all zero |

Source-only modes: NO_ZERO_IN_DATE, NO_ZERO_DATE.
QA-only modes: STRICT_TRANS_TABLES, ERROR_FOR_DIVISION_BY_ZERO,
NO_AUTO_CREATE_USER. Sorting cannot resolve this difference, and ignoring
these modes would violate the comparison contract. No settings were changed.

## Integrity and remaining limits

The backup matched its expected SHA-256, manifest SHA-256, sidecar SHA-256 and
manifest byte length. The verification SQL matched its pinned SHA-256.
Original scripts were hashed before and after the work; all remained unchanged:

| Artifact | SHA-256 |
| --- | --- |
| moneylens.sql | E1F1BAB8181498BBE9A7924B760F938FC7F133BE248396DA717865D97054CB91 |
| backup-verification.readonly.sql | 908C1D86BA7829D95F79CD1279CBC14BABFFEAE3EE688CF818F777698A748010 |
| backup-moneylens.manual.ps1 | 66EAAEAA780C070CF26CC12C53D641099D636BD6C3A6E2929A8E4C7005D07430 |
| restore-moneylens-isolated.manual.ps1 | 47DC1CE89AB0D4E3E03B204583A4CCB264D1E74AB414A31B68110345B329F360 |
| restore-streaming.transport.ps1 | 9A2BACD96110A759859C2325E59B9F2849FA35352B8F7C61A04A6E2DD64B7017 |

Remaining acceptance requires explicit evidence for the three missing object
inventories and resolution of the SQL mode mismatch. Any additional capture
must preserve these originals, use read-only metadata access, and document
empty result sets explicitly; no backup/restore repeat is needed. This repair
does not claim a new full-data checksum, stored-object-body review, or any
other acceptance check not represented by the saved metadata.

The supplied QA container was not changed. A read-only status attempt using
docker on PATH could not execute because Docker was not on the IDE shell PATH;
its current running status was not established by that attempt.
No restore verification receipt was generated.
