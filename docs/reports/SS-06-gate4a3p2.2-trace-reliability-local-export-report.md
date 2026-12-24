# SS-06 Gate 4A.3-P.2.2 · Trace reliability and local JSON export

**IMPLEMENTATION_COMPLETE_WITH_RUNTIME_LIMITATIONS.** Storage and parser regressions were exercised on the JVM. The Android lifecycle and Downloads path still need runtime verification.

## Findings

- **CONFIRMED_DEFECT.** The old Review callback discarded the Boolean from `ProductRecognitionTrace.save`, so a local save error could be invisible.
- **CONFIRMED_DEFECT.** The old UI consumed opt-in when the effect started and had no cancellation acknowledgement. A dependency change could cancel the coroutine after opt-in was consumed.
- **POSSIBLE_CAUSE.** ReceiptReview's effect depends on scan and history inputs. Cancellation before persistence could explain an empty directory. The historical Purité cause remains **INSUFFICIENT_EVIDENCE**. It is also unknown whether the trace-specific action ran or which configuration was installed at capture.

## Lifecycle and persistence

The debug Product button binds one UUID at request time. The effect consumes the request and uses that UUID for recognition and trace. It disables duplicate requests while processing, recording, saving or exporting. The visible state reports pending, recording, verified save, typed failure or cancellation/early stop. A stale attempt cannot report a newer attempt as saved. If cancellation happens while I/O is completing, the screen reports that it did not confirm the save. A previously persisted file can still exist locally in that race.

Persistence bounds UTF-8 bytes, writes a temporary file, renames and reads it back. It validates byte equality, root schema version and UUID, timestamp, stage count, each stage UUID/sequence/status and each stage JSON evidence digest. The whole-file SHA-256 is computed from read-back bytes. The v1 schema fields and hash meanings are unchanged. Missing stages, recorded stage errors, unavailable OCR and absent labeling input affect Partial status. A returned failure carries a bounded code and cannot set saved metadata in the UI.

The private directory remains `noBackupFilesDir/product-recognition-qa`, with five files and seven-day opportunistic cleanup. Runtime and storage paths use debug opt-in. Recognition and transaction results remain separate from trace results. No OCR exception content is emitted to logs.

## Local export

The debug Product UI exposes an explicit export button after a verified save. Android 10+ writes the selected trace to the primary local MediaStore Downloads volume under `MoneyLens QA`. The screen warns that JSON may contain text read from the image. It checks the private file's name, length and digest, creates a new pending Downloads entry and compares its read-back bytes before publishing. It deletes an incomplete export entry on failure and preserves the source. MediaStore controls collision handling for the requested name `MoneyLens-RecognitionTrace-<uuid>.json`. Release and Android below API 29 do not expose this export path. No share sheet, remote provider, automatic export or external storage permission was added.

## Verification and limits

Final Gradle offline verification returned **47 PASS, 0 FAIL, 0 SKIP**, with debug APK assemble and Release Kotlin compilation. The new persistence tests exercise real temporary filesystem writes, duplicate protection, typed directory failure, malformed JSON and UUID/sequence rejection, and byte-based size limits. Existing tests cover opt-in, release guard, attempt isolation, stable hashes, stale result gating, retention and preservation of other files. The verified Android API path comes from source inspection, not an instrumented MediaStore test. Compose cancellation, Android process death, actual write/rename faults and MediaStore compatibility require separately authorized verification. No devices were exercised.

Runtime files edited: `ProductRecognitionTrace.kt`, `ReceiptReviewScreen.kt`. New runtime file: `RecognitionTraceExport.kt`. New test: `TracePersistenceVerificationTest.kt`. See the [combined handoff](SS-06-gate4a3p2.2-p2.3-combined-owner-handoff.md) for the index discrepancy.
