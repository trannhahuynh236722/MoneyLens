# SS-06 Gate 4A.3-P.3 · Semantic product understanding

## 1. Executive summary

**SHADOW_CANDIDATE_READY_WITH_LIMITATIONS.** The candidate met the locked synthetic identity and grouping targets. All candidate and baseline evaluator tests passed. One hybrid regression assertion failed in the broader suite. The shadow hook is off by default and available through a debug QA caller with an opted-in trace.

## 2. Initial Git state

D:/doan2 on main at 6fa0c673a9c8b080896b7be52f37f2c0741c8f4b, application com.moneylens.app. There were 19 existing staged entries. The initial staged patch hash was b147b53f22a5fa57848d5571b3c508cd5a126caf. The historical empty staged JSON entries were preserved. The IDE was running. Read-only checks found no configured custom hook path, active repository hook or IDE auto-staging match in the files checked. No concurrent staging was observed at the checkpoints. The origin of the historical staging remains unknown.

## 3. Baseline reproduction

The working-tree hashes matched the P.2.3 input lock for the 36 synthetic and two screenshot records. The existing offline Kotlin test executed V1 for 38 inputs and V2 for 36 eligible spatial inputs, with two geometry-unavailable records. Decoded JSON matched the archived records for both parsers. Their serialized file hashes differ. Reproduced outputs and working-tree lock are included in QA.

## 4. Architecture decisions

P3 is a pure Kotlin candidate. It reuses V2's existing text role, package and variant evidence and makes separate grouping and brand decisions. The candidate only proposes identities for review. Quick Scan supplies existing ROI OCR. Basket was not wired to the candidate because no equivalent production ROI contract was established for this gate.

## 5. Immutable OCR evidence

The source includes the original string and box for every supplied line, enumeration ID, supplied reading order, dimensions, coordinate frame and optional attempt ID and raw OCR. Per-line confidence stays absent when unavailable. Every role and group links to source line IDs.

## 6. Spatial normalization

Comparison uses NFC, normalized whitespace and case folding using the root locale. Display text retains accents. Geometry checks require ROI-pixel coordinates, positive dimensions and in-bounds positive boxes, and reject duplicate IDs. Screenshot records remain geometry-unavailable. No spelling or OCR substitutions are applied.

## 7. Multi-line grouping

Pairs use gap relative to line height, horizontal overlap, left or center alignment and height ratio, with intervening lines blocking a merge. Three-line alternatives reuse adjacent links. Group traversal sorts by position and ID, bounds the input at 128 lines and the group output at 64 alternatives. Candidate groups retain independent role decisions.

## 8. Semantic role classification

The candidate keeps descriptive copy out of proposed names by combining baseline lexical roles with additional descriptor cues. It keeps metadata, size, barcode and price cues out of brand groups. The role taxonomy lists supported roles and states. Fine-grained product line and slogan classification are outside this implementation.

## 9. No-package brand recognition

Explicit labels, panel corroboration and visually distinct aligned mastheads can support a brand without size. Over all challenge fixtures with a locked brand and no size, P3 recovered 25/27, versus V1 at 0/27 and V2 at 4/27. The dedicated no-package cohort was 8/8 for P3 and 0/8 for both baselines.

## 10. Unknown brand handling

Supported wordmarks need no new dictionary entry. Weak wordmarks remain candidates. Existing exact dictionary evidence is reused when there is product context, and catalog or SKU verification is never inferred from OCR.

## 11. Ambiguity and abstention

Multiple product anchors or conflicting brand groups suppress brand proposals. Unknown text remains linked to its original source. P3 abstained on the brand for N08, where the three-line layout did not produce the expected group, and N27, where a displaced same-height wordmark competed with the main panel.

## 12. Shadow Mode implementation

Quick Scan exposes a default-false semanticShadowRequested QA parameter. Execution also requires BuildConfig.DEBUG, a matching opted-in Product Recognition trace and existing spatial boxes. Candidate failure produces a trace-only status. Structured cancellation checks surround computation. There is no UI toggle for this QA parameter.

## 13. Production isolation

The optional branch feeds the local trace only. The code path does not pass shadow fields to SnapDraft, confirmation, category assignment, Product Memory, transactions or remote APIs. V1 remains the production parser and V2 remains the comparison baseline. Both parser source hashes matched preflight at handoff. Isolation and stale-attempt handling were inspected at source level. Android behavior remains unverified.

## 14. Dataset provenance

R comprises 36 existing synthetic development fixtures. N comprises 48 new synthetic development fixtures in seven primary groups. S comprises two screenshot-derived text records and supplies no spatial evidence. E has zero eligible executed approved real spatial records. The 20 downloaded development packshots were unused.

## 15. Ground truth lock

N field expectations, expected line membership and targets were locked before candidate source was written. Three rows in the first snapshot had malformed geometry from PowerShell array unwrapping. The invalid input and lock were preserved. Version 2 restores the intended input types with identical ground truth and denominators. No completed candidate evaluation preceded the revision.

## 16. V1/V2/P3 comparison

| Cohort and metric | V1 | V2 | P3 |
| --- | ---: | ---: | ---: |
| R brand exact recall | 4/19 | 14/19 | 19/19 |
| R brand precision | 4/5 | 14/16 | 19/19 |
| R product name recall | 9/26 | 26/26 | 26/26 |
| R variant recall | 0/4 | 4/4 | 4/4 |
| R size recall | 24/24 | 24/24 | 24/24 |
| R correct name abstention | 2/10 | 9/10 | 10/10 |
| R exact multi-line brand | 0/5 | 0/5 | 5/5 |
| N brand exact recall | 0/31 | 8/31 | 29/31 |
| N brand precision | 0/1 | 8/8 | 29/29 |
| N product name recall | 12/27 | 27/27 | 27/27 |
| N variant recall | 0/2 | 2/2 | 2/2 |
| N size recall | 4/4 | 4/4 | 4/4 |
| N correct name abstention | 6/21 | 21/21 | 21/21 |

The R brand recall gain was 15/19 over V1 and 5/19 over V2. The N gain was 29/31 over V1 and 21/31 over V2. The comparison ran the actual Kotlin implementations. V1 took text and V2 and P3 took spatial inputs. Results carry canonical and representation-specific hashes. S ran on V1 only. V1 selected the Purité descriptor as its name. V2 and P3 reported geometry unavailable on both S records.

## 17. Grouping metrics

P3 recovered exact source-line membership and assigned the correct brand role to 5/5 R groups and 9/10 N groups. Three proposals remained unresolved in each spatial cohort, including nested alternatives. No merge appeared in the R cross-column control or the six N competing-panel controls. Baseline intermediate grouping is unsupported. The source membership for R was derived from adjacent locked OCR strings matching the locked multi-line brand.

## 18. Semantic metrics

P3 selected descriptors as names in 0/7 R and 0/8 N cases, matching V2 and improving on V1 at 7/7 and 2/8. Source-line retention is asserted for each executed spatial record. Dedicated slogan and product-line role confusion metrics are unsupported. The fixture-level role evidence is available for inspection.

## 19. Safety metrics

P3 emitted zero incorrect brands in R and N. V2 emitted two incorrect R brands and zero incorrect N brands. P3 accepted no identity in the 3 R and 6 N explicit negatives or assigned a brand in the five deliberately ambiguous N competing-panel negatives. Zero unsupported variants or sizes were emitted by P3 in the spatial cohorts. The candidate price output is unsupported. Text tagged PRICE remains evidence only. Transaction, Memory and Cloud isolation are source-level findings. No real service or database was used.

## 20. Failure taxonomy

The two P3 field misses were conservative brand abstentions on N08 and N27. N08 also missed exact group membership. No fixture-specific correction was added. The CSV records per-parser mismatches, including false assignment and abstention.

## 21. Performance

Parser latency was not measured.

## 22. Regression results

106 passed, 1 failed, 0 skipped in the SmartSnap JVM package run. The existing HybridEvaluationRunnerTest expected 14 pending-provider cases and observed 16. Its zero-dispatch assertion had already passed. The failing test exercises the hybrid evaluation runner independently of the new Quick Scan shadow hook. The gate did not establish a clean pre-change run of that suite.

## 23. Build results

Offline Debug assemble and Release Kotlin compile passed. The final build excluded adbReverseBackend. An earlier build entered the existing ADB helper task before the evaluator compiled. No forwarding was reported in the captured output. No APK was installed or launched.

## 24. Trace compatibility

The optional OCR evidence member is versioned as semanticShadowV1. The sequence, evidence hash algorithm and original-image hash are preserved. Existing JVM trace persistence tests passed. The implementation did not change retention, MediaStore export, persistence or reader code. P.2.2 Compose, cancellation acknowledgement, MediaStore and physical-runtime acceptance remain pending.

## 25. Git preservation

The staged patch and entry fingerprints matched at preflight, after fixture lock, after implementation, after tests and before handoff. The recorded hashes for protected SmartSnap sources and all P.2.3 artifacts matched at handoff. No staging, commits or history operations were performed.

## 26. Files changed

QuickScanEngine.kt adds the debug opt-in hook. SemanticProductCandidate.kt contains the candidate. SemanticProductEvaluationTest.kt executes the three parsers and checks source preservation, geometry and scale invariance. QA artifacts are in qa/ss06-gate4a3p3. This report and the owner handoff are in docs/reports.

## 27. Remaining limitations

Benchmark findings apply to development synthetic evidence. Screenshot examples do not supply spatial evidence. Android runtime shadow cancellation, stale-attempt rejection, user-edit preservation, trace export and device timing remain unverified. The hybrid regression needs investigation before an all-green gate.

## 28. Proposed P.4 scope

Collect owner-approved spatial OCR with provenance and ground truth from independent real products, including multilingual unknown brands, descriptor-only packs, missing sizes and competing panels. Lock separate Quick Scan and Basket cohorts. Validate the debug opt-in and trace lifecycle on Android, including cancellation and export, and resolve the hybrid JVM discrepancy. Keep V1 as production default while evidence is collected.
