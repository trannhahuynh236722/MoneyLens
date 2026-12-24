# MoneyLens V2 · VISION-03.5A Final Report

**`VISION_03_5A_PARTIAL`** · Dispatch: **`NOT_AUTHORIZED`** · 16/12/2026 · **Offline Only (`0` Gemini requests, `0` uploads)**

1. **Checkpoint & Dataset Audit (M1 — PASS)**:
   - Audited P.4A dataset: **147** decodable representations -> **78** distinct SHA-256 (`20` Vietnamese packshots with `rights=UNVERIFIED`, `18` camera/normalized hashes from `GroceryStoreDataset` originals, `17` thumbnails, `16` Real16 hashes, `6` synthetic QA images excluded, `1` contact sheet excluded).
   - Verified 8-field flat contract (`VisionProductContract.java`, `VisionProductLivePreparation.java`, `candidate-response-schema.json`) and `CloudPrivacySanitizer.java`.
2. **Real-World Benchmark Selection (M2 — PARTIAL: 14/20)**:
   - Selected **14/20** from existing P.4A assets: `FOOD` **4/4**, `BEVERAGE` **4/4**, `PERSONAL` **2/3**, `HOUSEHOLD` **1/3**, `ELECTRONICS` **0/2**, `CHALLENGE` **2/2**, `UNKNOWN` **1/2**.
   - **Missing 6 images**: `1 PERSONAL` (non-Clear), `2 HOUSEHOLD` (non-Sunlight), `2 ELECTRONICS`, `1 UNKNOWN` (clean non-product/unreadable scene without PII).
   - All 14 candidates remain `owner_approval_status=PENDING` for Gemini dispatch.
3. **Ground Truth & Local Evaluator (M3 — PASS)**:
   - Created [`benchmark-ground-truth.json`](file:///D:/doan2/qa/vision-03.5A/benchmark-ground-truth.json) (`price_evidence_present=false`, `expected_price=null`) and [`evaluate_benchmark.py`](file:///D:/doan2/qa/vision-03.5A/evaluate_benchmark.py) (`SELF_TEST_PASS`).
4. **Privacy & Offline Readiness (M4 — PASS)**:
   - Backend offline tests: **25/25 PASS** (`mvnw.cmd -o test`).
   - Sanitized all 14 images (`EXIF=0`, RGB JPEG `<=2048px` outside Git) and visually inspected [`benchmark-preview.png`](file:///D:/doan2/qa/vision-03.5A/benchmark-preview.png).
   - Guarded offline replay (`offline_benchmark_runner.py`): **PASS** (`14/14` offline replay, `0` Gemini requests, budget lock, SHA-256 allowlist, `max_retries=0`, `rate_pacing>=60s`, Billing OFF precheck).
5. **Owner Review & Proposed Batches (M5 — PASS)**:
   - Generated [`benchmark-owner-review.html`](file:///D:/doan2/qa/vision-03.5A/benchmark-owner-review.html), [`benchmark-lock-manifest.json`](file:///D:/doan2/qa/vision-03.5A/benchmark-lock-manifest.json), [`proposed-live-batches.json`](file:///D:/doan2/qa/vision-03.5A/proposed-live-batches.json) (Batch 1: `5` pilot images; Batch 2: up to `15` remaining after separate owner approval).
6. **Safety**: `0` Gemini requests · `0` cloud uploads · Billing `OFF` · Production `DISABLED` · `0` real transactions · `HEAD` `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` & staged diff `0fef0111...` unchanged.
