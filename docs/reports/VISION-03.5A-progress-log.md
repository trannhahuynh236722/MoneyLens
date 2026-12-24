# MoneyLens · VISION-03.5A Progress Log

## M1 — Checkpoint & Dataset Audit (PASS)
- **Checkpoint**: `VISION_03_4_2_PHOTO_PICKER_COMPATIBILITY_PASS`, `HEAD` `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`.
- **P.4A Inventory Audited**: **147** decodable representations -> **78** distinct SHA-256:
  - **20** `DOWNLOADER_REPORT_HASH_MATCH` (Vietnamese packshots across 12 product families; `rights=UNVERIFIED`, `owner_approval=PENDING`).
  - **16** `REAL16_MANIFEST_HASH_MATCH` (from `GroceryStoreDataset`, overlapping 16 of the 17 files in `docs/evaluation/real-images/originals/`).
  - **18** `OWNER_PHONE_CAMERA` (17 `originals/` + normalized lineages; `approvals=PENDING`, 16/17 contain hands/store shelves; 16/17 are `GroceryStoreDataset` hashes).
  - **17** `THUMBNAIL_PATH_ASSOCIATION`.
  - **6** `INTERNAL_SYNTHETIC_MANIFEST` (excluded).
  - **1** `REVIEW_PENDING` (`contact_sheet_real16.png`, excluded).
- **Contract**: 8-field flat schema (`candidate-response-schema.json`, `VisionProductContract.java`, `VisionProductLivePreparation.java`) + `CloudPrivacySanitizer.java` verified.

## M2 — Real-World Benchmark Selection (PARTIAL: 14/20)
- **Selected 14/20** from existing P.4A dataset (no synthetic data, no Internet downloads):
  - `FOOD`: **4/4** (`A0006` Hảo Hảo, `A0007` Omachi, `A0015` Oreo, `A0049`/`img_c0351c6b3863` Arla Yoghurt).
  - `BEVERAGE`: **4/4** (`A0001` Vinamilk, `A0004` TH true MILK, `A0012` Aquafina, `A0013` G7).
  - `PERSONAL`: **2/3** (`A0017` Clear Deep Cleanse, `A0018` Clear Men Cool Sport) — **missing 1**.
  - `HOUSEHOLD`: **1/3** (`A0019` Sunlight) — **missing 2**.
  - `ELECTRONICS`: **0/2** — **missing 2**.
  - `CHALLENGE`: **2/2** (`A0010` Coca-Cola condensation/partial wordmark, `A0020` Vikoda angled/partial product).
  - `UNKNOWN`: **1/2** (`A0048`/`img_d7062606844d` unreadable side-of-carton; contains hand/body, needs owner replacement/crop) — **missing 1**.
- **Gaps**: 6 images missing (`1 PERSONAL`, `2 HOUSEHOLD`, `2 ELECTRONICS`, `1 UNKNOWN`) + all 14 candidates have `owner_approval_status=PENDING` for Gemini dispatch.

## M3 — Ground Truth & Local Evaluator (PASS)
- Created [`benchmark-ground-truth.json`](file:///D:/doan2/qa/vision-03.5A/benchmark-ground-truth.json) for 14 selected images + 6 missing slots (`price_evidence_present=false`, `expected_price=null`).
- Created [`evaluate_benchmark.py`](file:///D:/doan2/qa/vision-03.5A/evaluate_benchmark.py) and passed `--self-test` (`SELF_TEST_PASS`: item recognition, category, title, brand, UNKNOWN, fabricated price/brand, 8-field JSON validity, mandatory user review, prompt isolation).

## M4 — Privacy & Offline Readiness (PASS)
- Backend offline tests (`mvnw.cmd -o test` across `CloudPrivacySanitizerTest`, `VisionProductContractConsolidationTest`, `VisionProductLivePreparationTest`, `VisionProductQaAccountsTest`, `VisionProductQaConfirmationMvcTest`, `VisionProductQaTest`): **25/25 PASS**.
- Sanitized all 14 images via [`prepare_sanitized_benchmark.py`](file:///D:/doan2/qa/vision-03.5A/prepare_sanitized_benchmark.py) (`EXIF=0`, RGB JPEG `<=2048px` stored outside Git in `D:\MoneyLens-Pilot-Private\vision-03.5A\sanitized\`) and generated [`benchmark-preview.png`](file:///D:/doan2/qa/vision-03.5A/benchmark-preview.png).
- Visually inspected `benchmark-preview.png`: all 14 products remain uncropped and legible; noted `RW-UNK-01` has a hand/wrist and a distant background shelf tag (`15:90`), already flagged `REQUIRES_OWNER_PRIVACY_REVIEW`.
- Executed [`offline_benchmark_runner.py`](file:///D:/doan2/qa/vision-03.5A/offline_benchmark_runner.py) (`OFFLINE_RUNNER_PASS`, `0` Gemini requests, `0` uploads, request budget lock, SHA-256 allowlist, stop-on-error, `max_retries=0`, `rate_pacing>=60s`, Billing OFF precheck).

## M5 — Owner Review & Final Handoff (PASS / `VISION_03_5A_PARTIAL`)
- Created [`benchmark-owner-review.html`](file:///D:/doan2/qa/vision-03.5A/benchmark-owner-review.html), [`benchmark-lock-manifest.json`](file:///D:/doan2/qa/vision-03.5A/benchmark-lock-manifest.json), [`proposed-live-batches.json`](file:///D:/doan2/qa/vision-03.5A/proposed-live-batches.json), and [`final-safety-audit.json`](file:///D:/doan2/qa/vision-03.5A/final-safety-audit.json).
- Final status: **`VISION_03_5A_PARTIAL`** (`14/20` images ready offline, `6/20` missing, `owner_approval_status=PENDING`). Dispatch: **`NOT_AUTHORIZED`**.
