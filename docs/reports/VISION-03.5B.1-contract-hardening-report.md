# VISION-03.5B.1 — Semantic Category Normalization & Contract Hardening
**VISION_03_5B_1_CONTRACT_HARDENING_PASS** · 2026-12-16 · Offline only.
Gemini requests 0 · cloud uploads 0 · real transactions 0. Historical live result remains FAILED; ledger remains STOPPED at 1/5.

## M1 — Root cause and regression
Read the historical live report/handoff, response-diagnosis.json and unchanged actual RW-ELEC-01 response. Re-read externally updated preflight/ledger; ledger state and hashes match the stopped checkpoint.
Actual category “Điện tử” was a display label. VisionProductLivePreparation passed only categories.keySet() to VisionProductContract, losing current labels. Strict allowlist validation correctly rejected the label rather than silently inventing an ID.
The regression reads original raw bytes and checks SHA-256 766c5b609f0564b80fd98fea1fe9b7c233e33e71cc0ce46c5c9dfe6bfe172cbd. Sending that candidate directly into the unchanged strict validator still reproduces the original failure.
Production category identity is a long categoryId from CategoryService/Repository, scoped to the caller. Semantic electronics/drinks/qa-* keys belong to QA mapping. No example semantic ID or QA numeric ID is assumed to be a production constant.

## M2 — Safe deterministic normalization
New VisionProductCategoryNormalizer consumes the current, already owner-filtered active ID→display-label map.
Exact canonical IDs are preserved. Noncanonical text uses Unicode NFKC, Locale.ROOT case handling and collapsed Unicode whitespace. Accents remain significant; no fuzzy matching, nearest label, accent removal, ground truth, model-derived category inference or new category creation.
Only exact normalized labels/IDs and small existing taxonomy label alias groups qualify. Examples: Điện tử ↔ Thiết bị điện tử; Đồ gia dụng ↔ Đồ dùng gia đình. Food/drink/personal labels resolve to whatever unique current ID actually exists. Two matches produce AMBIGUOUS; no match produces UNAVAILABLE.
Ambiguous, unavailable and foreign/inactive categories produce empty wire category → null draft category → user/manual category selection. Normalizer never assigns or clears nonempty UNKNOWN category data to make it pass: strict UNKNOWN rules remain enforced.
Existing validateCandidate remains unchanged and runs after normalization. Duplicate/missing/extra fields, invalid types, unsupported enums, price claims and malformed envelopes remain rejected. New map path requires canonical eight fields; legacy Set-based historical five/eight-field replay remains unchanged.
The normalizer itself does not query ownership/active state: callers must supply the visible active map. Current image adapter gets that map from account-aware category service fixtures; regression checks exclude inactive, archived, income and other-account rows.

## M3 — Prompt and editable draft safety
Flat eight-field schema retained; no larger enum graph or complex schema introduced.
Generic prompt now explicitly requires category to be the allowlist JSON key/canonical ID, never its display-label value, and empty when unavailable. It includes current allowlist only, without per-image expected item/title/brand, raw fixture name or ground truth. Fake-transport regression inspects that request.
New inference mapper prefers a short generic item type as editable title. Unverified detailed name and brand remain explicitly marked AI observations; draft brand stays null until review. Technical/connectivity/model-like type attributes trigger a neutral editable fallback title. It does not certify every AI-reported attribute as true.
For the real mouse response, type “Chuột máy tính” becomes safe title; “không dây” remains in the unchanged raw response and explicitly unverified observation, not draft title. Amount always null, needsUserReview=true. No date/merchant/currency inferred.
This conservative mapper applies to the new map-based inference path. Legacy Set-based replay keeps historical behavior, verified by existing contract tests.
QA account response now also includes identity entries for its own active numeric category IDs, so the existing UI categoryFor lookup can resolve canonical numeric adapter output. Existing semantic mappings remain. No Android source change or production ID hardcoding.

## M4 — Exact real-response offline replay and tests
Direct replay source: original byte-for-byte historical file, not a repaired copy.
Pipeline: existing envelope validator (thoughtSignature accepted/stripped) → category normalizer → unchanged strict validator → safe mapper → account-aware category mapping.
Observed result:
- Category electronics using historical semantic allowlist.
- Title “Chuột máy tính”.
- Brand null; amount null; needsUserReview true.
- QA owner1 resolves electronics to its visible active expense category214 through existing profile mappings.
- Direct current-account numeric allowlist also resolves the same label to214; owner2 has no electronics category and gets no mapping.
- No draft/transaction persisted; preview only.

Targeted offline command:
`mvnw.cmd -o "-Dtest=VisionProductCategoryHardeningTest,VisionProductContractConsolidationTest,VisionProductLivePreparationTest,VisionProductQaAccountsTest" test`
Final result: **26 tests, 0 failures/errors/skips**. Thirteen new regressions cover all twelve requested areas, plus malformed-field strictness. Existing suites cover legacy replay, adapter guards, prompt/schema request construction and account mapping. First attempt had a test-only missing throws compile error; corrected before the final passing run.
Standalone replay artifact generator also completed with exit0 and emitted the runtime preview/results. No live runner or credentials wrapper invoked.

## M5 — Acceptance and safety
Required six artifacts exported under qa/vision-03.5B.1/: root-cause-analysis.json, category-normalization-results.json, offline-replay-results.json, recovered-expense-draft-preview.json, regression-test-results.json, final-safety-audit.json.
Final checks:
- Historical raw SHA-256 unchanged.
- VISION-03.5B ledger SHA-256 da1c5542b354b10ea8712f0ee43054d42c2482ed8e6f4c6aa84d8d4d5a9297dc unchanged; STOPPED1/5.
- Historical preflight SHA-256 72704ac93b0caa076c6dc3634caeb9d7576ef4b84c547a9db52de8964294e18e unchanged.
- HEAD 6fa0c673a9c8b080896b7be52f37f2c0741c8f4b and index SHA-256 307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf unchanged; three earlier ledgers unchanged.
- Production config remains hybrid.enabled=false/provider-mode=DISABLED. Billing OFF is preserved from the previous read-only audit; no new cloud query or billing operation in this offline-only gate.
- V1/V2/P3/P.4B paths/artifacts not edited. Changes are limited to normalization/inference/QA category lookup, targeted tests and new gate artifacts. Legacy strict validator/replay path retained.
- No Android suite, device test, real transaction, git add/commit/push/reset/clean/stash, live retry or resume.

Offline repair success does not turn the previous live FAIL into PASS, establish new live inference accuracy or verify Android end-to-end behavior. All new drafts remain editable proposals requiring review; conservative title filtering is not general factual verification. Stop before any new live verification or VISION-04. No Gemini dispatch authorized by this gate.
