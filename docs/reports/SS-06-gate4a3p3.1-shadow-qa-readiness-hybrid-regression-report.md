# SS-06 Gate 4A.3-P.3.1 · Shadow QA readiness and Hybrid regression

## 1. Executive summary

**SHADOW_QA_READY_FOR_OFFLINE_OWNER_REVIEW.** The Hybrid test now verifies per-fixture local routing. Debug Product Review can compare the three actual parsers on one scan and export that attempt's verified trace. The SmartSnap JVM suite passed 109 tests.

## 2. Initial Git state

The workspace was D:/doan2 on main at 6fa0c673a9c8b080896b7be52f37f2c0741c8f4b with application ID com.moneylens.app. The initial index entry fingerprint was 0396bf3995b8e3cbaaa63d797e73c71659b50bb0 and the staged patch fingerprint was b147b53f22a5fa57848d5571b3c508cd5a126caf. Existing staged entries, including empty JSON blobs, were retained. The QA folder contains the before and after checkpoints and the baseline source inventory.

## 3. Gradle task graph safety

The existing app build script registers an ADB task that enumerates devices and forwards a backend port on each connected device. Each Gradle test and build command was preceded by a dry run with the same task selection and offline flags. The graph excluded :app:adbReverseBackend and contained no install, connected test, device launch or backend task.

## 4. Hybrid regression reproduction

HybridEvaluationRunnerTest reproduced the assertion in an isolated offline run. The test expected 14 pending cases and received 16 at the original assertion on line 157. Its prior zero-dispatch assertion passed. The test used the 24-case ss03-v2-1-product-eval-manifest and the offline pending adapter.

## 5. Pending-provider fixture membership

The historical expectation omitted unseen_highlands_235ml_clear and unseen_omo_2000g_matic. The observed ordered lists for both model identifiers contain all 16 unseen fixtures once. The eight seeded Memory fixtures are absent and there are no removals from the historical pending list. The QA CSV gives membership for all 24 inputs.

## 6. Root cause

The expectation treated clear product text and visible price as sufficient to identify Highlands and OMO locally. Both fixtures have empty barcode arrays and lack a seeded Memory match. Their local assessments stay incomplete under the existing routing policy and enter the offline pending adapter. The evaluator calls analyzeSignals directly, outside the explicit shadow request path. The historical onset of the stale expectation remains undetermined.

## 7. Resolution and justification

The test records the fixture IDs passed to the real offline adapter without changing its behavior. It asserts ordered membership, uniqueness, count consistency and zero dispatch for both model identifiers. An isolated rerun and the combined run passed. The correction is confined to the test and needs no production Hybrid approval.

## 8. Shadow QA control

Open Product Review in a Debug build. In Semantic Shadow QA, enable So sánh V1 / V2 / P3, then select Quét và so sánh 3 Parser. The toggle starts off and only arms the button. Quét lại và lưu trace QA cục bộ remains available for a trace-only attempt.

## 9. Request and attempt lifecycle

One UUID identifies both the explicit request and its opted-in trace. The UI consumes the request before processing, disarms the toggle and guards against repeated clicks. QA request context includes the image-scoped UI state, rotation and ROI. Cancellation propagates through Quick Scan. The review checks the recording UUID and coroutine state before presenting a comparison or publishing saved metadata. Compose lifecycle behavior remains pending on Android.

## 10. Same-evidence comparison

Quick Scan captures its existing filtered text, raw OCR, spatial boxes, ROI dimensions, source-line IDs and available image and trace digests. V1 is captured before price policy and Hybrid enrichment. V2 receives the same ROI boxes and dimensions. P3 receives those same boxes with provenance. The representations each have a separate hash and the canonical snapshot has its own hash. Comparison adds zero OCR invocations.

## 11. V1, V2 and P3 result model

Each record contains parser ID, status, input fingerprint, supported identity fields and available evidence. Missing geometry leaves V2 and P3 without predictions. An individual comparison parser exception leaves the other result available and marks the attempt partial. Unsupported fields are distinguished from unknown values. Cancellation propagates.

## 12. Debug comparison UI

Read-only summaries show brand, name, variant, size, descriptor and review state for each parser. Expandable details expose UUID, evidence fingerprint, parser input hashes, source lines and available parser evidence. The output is scoped to QA and contains no action to apply parser proposals.

## 13. Production isolation

The QA branch returns after trace persistence, before Hybrid, official draft mapping, cache updates and edit reconciliation. This keeps existing user edits, price, category, confirmation and official V1 output intact. Source inspection verified the boundaries. JVM tests exercised the evaluator and existing SmartSnap behavior. Basket runtime is outside this implementation.

## 14. Trace integration

The PARSER stage optionally carries threeWayComparisonV1. The existing recorder hashes final evidence when writing the stage. A JVM test verified the stored attempt UUID, all three parser entries and whole-file SHA-256. Saving and comparison have distinct statuses. A successful comparison-only trace may be flagged partial by the existing trace completeness rule because the production HYBRID and UI_MAPPING stages are deliberately absent.

## 15. Local export compatibility

The existing export action uses the selected verified trace metadata and writes the raw JSON to Downloads/MoneyLens QA. The comparison is already present in those saved bytes. Export code and retention were preserved. Android MediaStore behavior and byte-level export on Android remain pending.

## 16. Algorithm preservation

Working-tree SHA-256 matched before and after for ProductScanParser.kt, ProductLayoutParser.kt and SemanticProductCandidate.kt. No P.3 tuning was performed.

## 17. Locked dataset preservation

The existing evaluator checked both dataset locks. All decoded records for each parser matched all 86 archived R, N and S records, including the geometry-unavailable status where applicable. No result fields were ignored. The P.3 benchmark results and known N08 and N27 abstentions are preserved.

## 18. Regression tests

The combined SmartSnap run passed 109, failed 0 and skipped 0. The isolated Hybrid rerun passed both tests. New JVM coverage exercised real parser execution, persisted comparison evidence, missing geometry, independent parser failure and cancellation propagation. The regression matrix distinguishes executed checks and source checks from Android runtime work.

## 19. Build results

Offline Debug APK assemble and Release Kotlin compilation passed. The build artifact SHA-256 and task graph audit are in QA. The APK was assembled locally for owner review.

## 20. Git verification

The staged patch and index-entry fingerprints matched the preflight at the final checkpoint. The work stayed in the working tree.

## 21. Safety audit

No device commands, backend startup, database access, external provider calls or uploading were used in this gate. The local export remains explicit and debug only. No private OCR or photos are present in the QA artifacts.

## 22. Remaining Android runtime limitations

Compose interaction, request cancellation and stale-state behavior on Android, actual camera or gallery OCR, and MediaStore export require an authorized runtime check. The JVM digest and persistence evidence applies to the trace bytes generated locally by the test.

## 23. Proposed P.4 and P.5 scope

P.4 should start with separately locked Quick Scan and Basket samples with approved real OCR geometry, annotated brand spans and enough multi-line, competing-wordmark, descriptor and missing-size cases to measure ambiguity. P.5 can use that evidence to define independent holdout thresholds and an Android rollout decision after trace/export acceptance.
