# VISION-03.5A.1 — final report
Date: 2026-12-16. Status: VISION_03_5A_1_OFFLINE_19_OF_20_PASS. Scope: resume VISION_03_5A_PARTIAL; offline preparation only.
Final verification: PASS, eight payload hashes/metadata checked, five exact wire payloads checked. Final pacing gaps: 60101, 60100, 60100, 60102 ms. VISION-03.5B NOT_AUTHORIZED.

## M1 — Recovery
Read VISION-03.5A dataset audit, final report, handoff, progress log and safety audit. AGENTS.md absent by indexed search and direct D:/doan2/AGENTS.md read; no instructions invented.
Corrected private directory verified with Test-Path=True and Get-ChildItem: 5 JPEG + 3 WebP, eight files. All eight visually inspected by content, not filename. Owner explicitly confirms WebP files are camera photos with format/name changes only.
HEAD: 6fa0c673a9c8b080896b7be52f37f2c0741c8f4b. Existing index SHA-256: 307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf.
Existing staged changes (19 files, 765 insertions) and Anti working changes preserved. Historical ledgers retain the recovery hash baselines. Previous V1/V2/P3/P.4B gates not rerun or edited.

## M2 — Dataset consolidation
19/20 selected candidate slots: FOOD 4/4, BEVERAGE 4/4, PERSONAL 3/3, HOUSEHOLD 3/3, ELECTRONICS 2/2, CHALLENGE 2/2, UNKNOWN 1/2.
Sea Makeup: PERSONAL RW-PER-03; LUNA: PERSONAL reserve; mouse: ELECTRONICS RW-ELEC-01; vivo charger: ELECTRONICS RW-ELEC-02; mirror: HOUSEHOLD RW-HOU-02; bottle: HOUSEHOLD RW-HOU-03; wall: UNKNOWN RW-UNK-01; spiral hair tie: RESERVE.
The wall replaces old RW-UNK-01 only in the new manifest. Old artifacts are untouched. RW-UNK-02 remains missing; no fabricated images added. Prior 13 retained items inherit historical approval and provenance caveats, including unverified packshot rights; 19 slots does not mean 19 owner camera photos or live-approved images.

## M3 — Privacy and contract
JPEG/PNG read by ImageIO; WebP decoded locally using Android Studio libwebp JNI. Actual owner set has no PNG; PNG support checked with a tiny format probe excluded from benchmark.
Crops/redactions are explicit normalized coordinates in input-spec.json. Charger QR is masked; laptop screens cropped out. Mirror phone/reflected fingers are redacted, retaining its rim and blank wall reflection; hands without identifiers may remain. No generative edits.
All eight local crops pass the unchanged backend Java CloudPrivacySanitizer; original SHA-256, crop SHA-256 and final payload SHA-256 are recorded. Sanitizer strips JPEG metadata; final payload marker/hash checks recorded in verification-result.json.
Canonical wire fields: captureType, name, type, category, brand, description, priceEvidencePresent, visiblePriceText. Unknown string values on wire are empty strings; domain brand maps to null. Amount remains null, needsUserReview=true. Ground truth is a separate file and is never included in the prompt. Bottle/mouse/mirror brand=null; no price evidence in supplied photos.
Ground truth for wall is UNKNOWN with no product/category/brand. No prices inferred.

## M4 — Controlled offline pilot
Order: mouse, Sea Makeup, vivo charger, bottle, wall. Integrated VisionProductLivePreparation builds actual request bodies with CloudPrivacySanitizer; injected in-process fake transport receives them. No Python runner, HTTP client dispatch, server, DB transaction, credentials, or cloud upload.
Properties, draft ownership/approval and budget storage are Mockito fakes isolated to the harness. Production configuration is not enabled; a mocked provider-configured flag exists only to exercise preparation.
Budget=5 per batch, no retry, stop on error, real elapsed pacing checked against >=60000 ms. First verification batch had 59999 ms gaps and is retained as pilot-first-run-pacing-failed.json. Corrected while-loop adds 100 ms margin and rechecks time. Total verification activity: two batches / ten in-process fake calls, zero Gemini calls. See final pilot-result.json, pilot-offline-ledger.json and verification-result.json for observed outcome.
Constant fake UNKNOWN responses validate wiring/contract only, not recognition quality. Exact 5 embedded payload bytes are checked against JPEG files and shown in pilot-preview.html. Live request budget remains 5 and is NOT_AUTHORIZED.

## M5 — Owner handoff and limitations
Artifacts under qa/vision-03.5A.1/: benchmark-lock-manifest.json, benchmark-ground-truth.json, privacy-audit.json, owner-provenance.json, pilot-plan.json, pilot-offline-ledger.json, pilot-result.json, verification-result.json, pilot-preview.html, payloads/, requests/, source harness and reproduction argument files.
Missing: second independent UNKNOWN scene. No supplied image is replaced with outside imagery. Exact payloads and retained historical privacy/rights caveats still need owner live approval.
Safety: Gemini requests 0, cloud uploads 0, real transactions 0; no billing changes. Billing OFF is carried from checkpoint, not independently queried through cloud. Local hybrid.enabled=false/provider-mode=DISABLED and billing/quota verification flags=false. No production process was started.
Final HEAD/index/ledger comparisons are in final-safety-audit.json. No git add/commit/push/reset/clean/stash. No 558-test Android suite or phone tests. Only local Java harness compilation and offline checks run.
Stop before VISION-03.5B. Owner approval is required for any separate live phase.
