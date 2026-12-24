# VISION-06.4 Canonical Application Live Acceptance Report

**Status:** `VISION_06_4_BLOCKED`  
**Canonical Application ID:** `com.moneylens.app`  
**Physical Device:** Vivo V2022 (Android 12, ADB serial `c2c7dab2`)  
**Completed:** 2026-12-19

---

## 1. Installed APK & Hash Change Reason (M1)

- **Installed APK SHA-256:** `B48EC007CAEACEDEC65791C64B9F19481640DD0A52E43088FB00976904D80F2A`
- **Reason for Change from VISION-06.3 (`760C0B19...2404`):** During M2 real-path dry-run testing on the device, three `diagnosticQa`-gated UI paths in [ReceiptReviewScreen.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt) (`Chọn vùng sản phẩm` visibility, `requestedProductRoi -> productFocus` propagation, and `ModalBottomSheet` visibility) plus `locallyComplete` eligibility were fixed so the canonical flow could reach `Phân tích sâu`.

---

## 2. M2 Dry-Run & M3 Live Preflight Hash Guard

- **M2 `FAKE_QA` Real-Path Dry-Run (`PASS`, `0` Gemini requests):**
  - Android `crop_sha256`: `d675232922c3e66c205deb32e94c0bdbf384a7d566627ea36ddecb4b4b41a82c`
  - Backend `sanitized_image_sha256`: `34e8a92c7f8cb859ab46ccfa386a6f46232f44356ad2cf4c4ef1400e9f02cc74` (`47,133` bytes)
- **M3 Live `GEMINI` Attempt (`BLOCKED` at backend hash guard, `0` Gemini requests dispatched):**
  - `QaFinanceServerRunner` was started in 1-shot `GEMINI` mode (`gemini-3.5-flash-lite`, `moneylens-smartsnap`, `projectRpdRemaining: 1` for QA `101`, `0` for QA `202`, `approved-qa-crop-sha256 = 34e8a92c...`).
  - Re-dragging the interactive ROI box on `Chọn vùng sản phẩm` on Vivo V2022 produced a `358x833px` (`~40 KB`) crop whose SHA-256 differed by touch coordinates from `34e8a92c...`.
  - `HybridAnalysisOrchestrator` **enforced fail-closed hash binding** and returned `403 CROP_NOT_APPROVED_FOR_REAL_PROVIDER` (`"Real Gemini is limited to separately approved QA image hashes without text hints"`) **before** creating the 1-shot ledger or calling Gemini (`dispatches = 0`).
  - MoneyLens preserved the selected image and local OCR fallback (`Nuớc tấy trang`) on `Xem lại sản phẩm`.

---

## 3. Safety Closure & Ledger Integrity (M5)

- **Isolated 1-Shot `GEMINI` Backend:** Stopped (`task-890` cancelled); provider restored to `DISABLED`.
- **Gemini Requests Dispatched:** `0`
- **Cloud Image Uploads:** `0`
- **Scope B Executed:** `false`
- **Production Configuration:** `DISABLED_AND_UNTOUCHED` (Billing OFF, `0` production transactions)
- **Historical Ledgers & `B.8`:** Preserved (`B.8` remains `STOPPED`, live Gemini benchmark remains `2/5`).
