# SS-06 Gate 4A.3-P.1.1 · Git index forensic audit

**INDEX_CHANGE_PARTIALLY_EXPLAINED.** The staged patch change is fully accounted for by the addition of one empty test file. The available evidence does not identify the process or exact time that staged it.

## Repository identity and initial evidence

- Root `D:/doan2`, branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. These match the Gate P.1 snapshots.
- The [Gate P.1 Git snapshots](../../qa/ss06-gate4a3p1/git-state-before-after.txt) contain no entry for the test in the BEFORE porcelain output. The AFTER output lists it as `AM`.
- Inspection used `GIT_OPTIONAL_LOCKS=0`. The preflight ran rev-parse, branch, porcelain status, cached stat and name-status, working-tree name-status, index and untracked ls-files queries, and staged/working-tree blob inspection.

## Current Git state

Before creating this report, porcelain reported 983 paths, including 903 untracked paths. There are 16 staged additions and 78 tracked or index-to-working-tree modifications. Fourteen of the staged paths also have unstaged edits. The cached stat reports 710 inserted lines across 16 files. Comparing current porcelain with Gate P.1 BEFORE yields seven additional entries and zero removed or changed status entries for paths already listed.

```text
AM app/src/test/java/com/moneylens/app/smartsnap/RecognitionProvenanceTest.kt
?? app/src/main/java/com/moneylens/app/data/smartsnap/ProductRecognitionTrace.kt
?? app/src/main/java/com/moneylens/app/data/smartsnap/RecognitionUiProvenance.kt
?? docs/reports/SS-06-gate4a3p1-recognition-provenance-parser-hardening-report.md
?? qa/ss06-gate4a3p1/git-state-before-after.txt
?? qa/ss06-gate4a3p1/parser-regression-matrix.csv
?? qa/ss06-gate4a3p1/recognition-trace.schema.json
```

## Staged paths comparison

These 15 paths were already staged in the initial snapshot. The first column is the recorded two-character porcelain code. The current staged status for each is `A`.

```text
AM app/src/androidTest/java/com/moneylens/app/RemoteTransactionsReadOnlyTest.kt
A  app/src/debug/AndroidManifest.xml
AM app/src/debug/res/xml/debug_network_security_config.xml
AM app/src/main/java/com/moneylens/app/data/RemoteTransactionRepository.kt
AM app/src/main/java/com/moneylens/app/data/auth/AuthSessionStore.kt
AM app/src/main/java/com/moneylens/app/data/auth/RetrofitAuthRepository.kt
AM app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt
AM app/src/main/java/com/moneylens/app/data/remote/auth/AuthApi.kt
A  app/src/main/java/com/moneylens/app/data/remote/auth/GoogleLoginRequestDto.kt
AM app/src/main/java/com/moneylens/app/data/remote/auth/LoginRequestDto.kt
AM app/src/main/java/com/moneylens/app/data/remote/auth/LoginResponseDto.kt
AM app/src/main/java/com/moneylens/app/data/remote/transaction/TransactionApi.kt
AM app/src/main/java/com/moneylens/app/data/remote/transaction/TransactionDto.kt
AM app/src/test/java/com/moneylens/app/AuthGoogleSignInTest.kt
AM app/src/test/java/com/moneylens/app/RemoteTransactionRepositoryTest.kt
```

The only newly staged path is `app/src/test/java/com/moneylens/app/smartsnap/RecognitionProvenanceTest.kt`. The historical patch reconstruction below found no staged-content delta affecting the other 15 paths under the same Git diff representation. This does not compare their unstaged bytes or raw index metadata such as stat-cache fields.

## RecognitionProvenanceTest staged and working-tree comparison

| Evidence | Result |
|---|---|
| Index entry | Mode `100644`, stage `0`, blob `e69de29bb2d1d6434b8b29ae775ad8c2e48c5391` |
| Staged version | 0 bytes, confirmed by `git show :<path>` and `git cat-file -s :<path>` |
| Git-normalized working-tree blob | `8dc5dd272c9e80a408f245b96b94877d42411746` |
| Unfiltered on-disk blob | `e69896b92740963394e1ec9706f6981232a3b24a` |
| Index-to-working-tree diff | 141 inserted lines and zero deleted lines |
| Untracked path query | No result for this path because it is in the index |

All Kotlin test content is unstaged. The 141 lines include eight JUnit test methods covering brand role assignment, dictionary evidence and package size, pixel hashing, trace opt-in, OCR/UI provenance and stale attempts, attempt isolation, storage failure and retention. The tests were inspected for this audit.

## Hash comparison

| Snapshot or patch | Method | Digest |
|---|---|---|
| Gate P.1 BEFORE staged patch | Git blob ID of historical CMD diff stream | `1e7ce1cc6e8fe02c5a2bcea75eb12e7067f2ebaf` |
| Gate P.1 AFTER and current staged patch | Same CMD method | `8677c8c0665dde380443d5b0d77be46d384e3430` |
| Current staged patch excluding just the test via pathspec | Same CMD method | `1e7ce1cc6e8fe02c5a2bcea75eb12e7067f2ebaf` |
| Current full staged patch | SHA-256 of UTF-8 lines with LF and final LF, binary diff enabled | `4f1e59abbcf8f8ae93b4eb5a1c533362a3c53f202029ea7766c97d7a062ee2fd` |
| Current full porcelain status before report | SHA-256 of UTF-8 lines with LF and final LF | `9d2dfea6f67b1287087942d538422acd94c0b2df9eaf41815fd7468e52c1b539` |

Historical comparison used `git diff --cached --binary | git hash-object --stdin`. The reconstruction added the pathspec `. ":(exclude)app/src/test/java/com/moneylens/app/smartsnap/RecognitionProvenanceTest.kt"` to that diff. The exact match substantiates that the one empty staged entry accounts for the staged patch delta. No historical full patch or per-path index snapshot was available to inspect directly.

## Confirmed and unresolved findings

- An empty staged file and a populated working-tree file explain `AM`. The index change is bounded by the two Gate P.1 snapshots. The available evidence does not establish a command, an IDE action, an actor, or a precise timestamp.
- No new staged path outside Gate P.1 was found. The other 15 staged paths predate this gate.
- No source, index or history changes were made during this audit. This report is the only file created. No builds, devices, external AI, Cloud or database operations were run.

## Risk and recommended next action

Committing the current index as-is would include an empty regression test and the 15 pre-existing additions. Owner review should resolve whether the empty staged entry belongs in the intended staging set before any separately authorized index operation. Review the populated working-tree test alongside its runtime dependencies when preparing a future commit.
