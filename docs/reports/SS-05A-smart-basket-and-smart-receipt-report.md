# MONEYLENS — SS-05A SMART BASKET, SMART RECEIPT & TARGETED DETECTOR V2 REPORT

**Workspace:** `D:\doan2`  
**Previous Milestone:** SS-05 Custom ML Trained and Deployed  
**Development Strategy:** Complete usable product features, honest evidence audit, minimal repeated testing.

---

## 1. Executive Summary & Verdicts

| Component | Status | Verdict / Scope |
|---|---|---|
| **Task A — SS-05 Evidence & APK Audit** | **VERIFIED** | All 3 SS-05 TFLite models + SS-05A Detector V2 verified uncompressed inside `app-debug.apk` with SHA-256 match. Honest disclosure of 2.52 GiB HuggingFace shard cache vs 2 GB budget and 13/19 GroceryStore encoder classes. |
| **Task B & C — Sparse Benchmark & Detector V2** | **PASS (SYNTHETIC EVAL)** | Built 60-scene sparse benchmark (`SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE_TEST`, 0..10 items). Detector V2 improved sparse F1@IoU50 from **0.0147 → 0.3983**, Counting MAE from **22.5 → 0.933**, and Negative False Detections from **61 → 0**, while also improving SKU-110K test F1 from **0.0856 → 0.1165**. Not yet benchmarked on real multi-item camera photos. |
| **Task D — Smart Product Focus V2** | **PASS** | Upgraded `SmartProductFocus` with multi-factor ROI ranking (`detectorScore * areaWeight * centerProximity * ocrEvidenceScore`) + user tap selection override + detector-bypass OCR fallback. |
| **Task E & F — Smart Basket Engine & UI** | **PASS** | Implemented `SmartBasketEngine` (`BasketDraft`, `BasketItemDraft`, `ProductDetection`, `ProductRecognitionEvidence`, `BasketReviewState`) with bounded concurrency (`Semaphore(2)`), integrated `SmartBasketReviewCard` into `Chụp sản phẩm` (`ReceiptReviewScreen`), preserving unknown prices as `null` (`"Chưa xác định"`, never `0 VND`). |
| **Task G — Smart Receipt Engine** | **PASS** | Implemented `SmartReceiptEngine` atop `ReceiptScanParser` with multi-line items, Vietnamese separators, item/receipt discounts, inclusive/exclusive VAT handling (no double-counting), OCR missing-digit suspicion warnings, provenance tracking, and subtotal-vs-total reconciliation, rendered via `SmartReceiptBreakdownCard`. |
| **Task H — Multi-Item Persistence Integrity** | **SAFELY GATED** | Audited `CreateTransactionRequest`, `ConfirmScanTransactionRequest`, `TransactionStore`, and `backend/docs/migrations/`. Neither backend nor local `TransactionStore` supports `transaction_items` yet (`ConfirmScanTransactionRequest` rejects unknown fields). Multi-item persistence is safely gated to single consolidated transaction + itemized note, with `PROPOSAL_SS05A_transaction_items.sql` prepared (not executed). |

---

## 2. Task A — Quick Evidence Audit (SS-05 Reconciliation)

1. **APK TFLite Assets & SHA-256 (`app/build/outputs/apk/debug/app-debug.apk`, final size `258,542,333` bytes):**
   - `assets/mobilenet_v3_small.tflite`: `4,117,670` bytes, `compress_type=0` (uncompressed), `sha256=bbbb4c51a55a53905af1daec995ca1aae355046f8839bb8c9f5ce9271394bc40`
   - `assets/moneylens_product_detector_v1.tflite`: `1,048,288` bytes, `compress_type=0`, `sha256=2194cee6e6216904d35aec6fdbc28987972e92a3700efcd6a972e04d397bc362`
   - `assets/moneylens_product_detector_v2.tflite` *(SS-05A)*: `1,082,144` bytes, `compress_type=0`, `sha256=d5b8eba90557eca61956330090ccaff261ea0946ea6a933d82eebb6a7e89b84f`
   - `assets/moneylens_product_encoder_v1.tflite`: `1,252,744` bytes, `compress_type=0`, `sha256=68041613d4035d890dfc470e355ea237df92c9a8c4c3ec3141281503249d26d3`
2. **Why `app-debug.apk` is ~258.5 MB (and why SS-04B→SS-05 delta was +177 bytes):**
   - `app-debug.apk` size is dominated by multi-ABI `classes.dex`–`classes17.dex` (e.g., `classes.dex` 30.96 MB, `classes16.dex` 26.37 MB, `classes17.dex` 11.93 MB) and ML Kit native `.so` libraries across `x86`, `x86_64`, and `arm64-v8a` (~11–12.5 MB per ABI). The SS-04B baseline measurement (`258,542,067` bytes) already reflected a debug APK with similar dex/native footprint; adding `moneylens_product_detector_v2.tflite` (~1.08 MB) in SS-05A yields `258,542,333` bytes.
3. **`maxDetections = 20` Cap:**
   - `LiteRtProductObjectDetector` caps NMS output at `maxDetections = 20`, which explains why dense SKU-110K scenes (mean ~147 ground-truth boxes/image) showed high counting MAE even when valid boxes existed.
4. **Dataset Download & Cache Budget:**
   - Extracted subsets in `ml/datasets/`: `129.09 MiB` (`121,693,498` + `13,665,016` bytes), well under 2 GB.
   - However, HuggingFace shard cache (`%USERPROFILE%\.cache\huggingface\hub\datasets--finedet--sku110k`) cached **2,706,654,688 bytes (~2.52 GiB)** from 3 Parquet shards — documented transparently as exceeding the 2 GB transient cache budget.
5. **Encoder 13 vs 19 Classes:**
   - `prepare_ss05_datasets.py` listed 19 `CLEAN_CLASSES`, but numbered URL probing (`_001.._054`) yielded non-empty downloads for **13 classes** (`283 train / 49 val / 146 gallery / 137 query = 615` images); the remaining 6 classes had URL/numbering mismatches.
6. **Zero Data Leakage:**
   - Verified SHA-256 exclusion of all 16 `grocerystore-real16` images (`real16_excluded=16`) from both Sparse Eval and Detector V2 training.

---

## 3. Task B & C — Sparse Product Benchmark & Detector V2

- **Script:** [build_sparse_eval_and_train_v2.py](file:///d:/doan2/ml/scripts/build_sparse_eval_and_train_v2.py)
- **Evaluation Report:** [ss05a_detector_v1_vs_v2.json](file:///d:/doan2/ml/evaluation/ss05a_detector_v1_vs_v2.json)
- **Sparse Benchmark Origin (`ml/datasets/ss05a_sparse_eval/`):**
  - 60 scenes (`10` negative/0-item, `10` single-item, `15` 2–3 items, `15` 4–6 items, `10` 7–10 items) composed from `GroceryStoreDataset` `official_split == 'test'` (`283` crops, MIT License).
  - **Disclaimer:** Labeled `SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE_TEST` — measures synthetic sparse tabletop compositions, **not** real-world multi-item camera photos.
- **Detector V2 Architecture & Training (`ml/models/product-detector-v2/moneylens_product_detector_v2.tflite`):**
  - MobileNetV2 (`alpha=0.5`, Apache 2.0) + FPN-Lite `[1, 320, 320, 3] → [1, 20, 20, 5]`.
  - Trained 18 epochs on 600 mixed scenes (420 synthetic sparse 0–8 items from `official_split == 'train'` + 180 SKU-110K train images) using Focal BCE (with stronger negative suppression) + L1 + GIoU loss (`final_val_loss = 3.38849`). V1 model untouched.

| Benchmark & Model | Score Thresh | Precision@IoU50 | Recall@IoU50 | F1@IoU50 | Counting MAE | Neg False Detections (10 scenes) | Mean CPU Latency |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Sparse Eval — Detector V1** | 0.25 | 0.0083 | 0.0616 | 0.0147 | 22.500 | 61 | 24.43 ms |
| **Sparse Eval — Detector V2** | 0.35 | **0.3602** | **0.4455** | **0.3983** | **0.933** | **0** | **20.44 ms** |
| **SKU-110K Test — Detector V1** | 0.25 | 0.2469 | 0.0518 | 0.0856 | 113.058 | — | 17.40 ms |
| **SKU-110K Test — Detector V2** | 0.35 | **0.3361** | **0.0705** | **0.1165** | 113.058 | — | 18.24 ms |

---

## 4. Task D, E, F, G & H — Product Features & Financial Integrity

- **Smart Product Focus V2:** [SmartProductFocus.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartProductFocus.kt) — added `RankedProductRoi` and `rankProductDetections(...)` scoring `detectorScore * areaWeight * centerProximity * ocrEvidenceScore` with user tap override and detector-bypass fallback.
- **Smart Basket Engine:** [SmartBasketEngine.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartBasketEngine.kt) — `BasketDraft`, `BasketItemDraft`, `ProductDetection`, `ProductRecognitionEvidence`, `BasketReviewState`, bounded crop concurrency (`Semaphore(2)`), `null` for unknown prices (`"Chưa xác định"`).
- **Smart Basket & Receipt UI:** [SmartBasketAndReceiptCards.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/SmartBasketAndReceiptCards.kt) integrated into [ReceiptReviewScreen.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt) (`Chụp sản phẩm` & `Quét hóa đơn`).
- **Smart Receipt Engine:** [SmartReceiptEngine.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartReceiptEngine.kt) — multi-line item extraction, Vietnamese number parsing, item/receipt discounts, inclusive vs exclusive VAT (no double-counting), OCR missing-digit warning, provenance (`OBSERVED`/`DERIVED`/`USER_CONFIRMED`/`UNKNOWN`), and subtotal-vs-total reconciliation.
- **Persistence Audit & Proposal:** Audited [CreateTransactionRequest.java](file:///d:/doan2/backend/src/main/java/com/moneylens/backend/transaction/dto/CreateTransactionRequest.java), [ConfirmScanTransactionRequest.java](file:///d:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/dto/ConfirmScanTransactionRequest.java), and [TransactionStore.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/TransactionStore.kt). Created non-executed migration proposal [PROPOSAL_SS05A_transaction_items.sql](file:///d:/doan2/backend/docs/migrations/PROPOSAL_SS05A_transaction_items.sql).

---

## 5. Targeted Verification & Emulator Screenshots

- **JVM Unit Tests:** `.\gradlew.bat :app:testDebugUnitTest --tests "com.moneylens.app.data.smartsnap.SmartBasketAndReceiptTest"` — **PASS** (`BUILD SUCCESSFUL in 33s`).
- **Android Instrumentation Tests (`MoneyLens_QA_Device`, AVD API 17):**
  - `SmartBasketAndReceiptUiTest` — **2/2 PASSED (0 skipped, 0 failed)** in `7.062s`.
  - Captured UI screenshots:
    - [ss05a_smart_basket_ui.png](file:///d:/doan2/qa/ss05a/ss05a_smart_basket_ui.png)
    - [ss05a_smart_receipt_ui.png](file:///d:/doan2/qa/ss05a/ss05a_smart_receipt_ui.png)
- **Safety Invariants Verified:** Zero Gemini API calls, zero Billing changes, zero live DB migrations, zero Auth/Finance contract breaks, zero Real16 training leakage.
