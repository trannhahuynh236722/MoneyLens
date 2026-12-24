# VISION-06.1 Consolidated Physical Acceptance & Live Readiness Report

**Checkpoint:** `VISION_06_1_PHYSICAL_PASS_AWAITING_LIVE_AUTHORIZATION`  
**Canonical Application ID:** `com.moneylens.app`  
**Physical Device:** Vivo V2022 (Android 12, ADB serial `c2c7dab2`)  
**Completed:** 2026-12-18

---

## 1. Consolidated APK Installation (M1)

- **Installed via Update (`adb -s c2c7dab2 install -r`)**: `Success` (existing app data preserved, no uninstall/clear).
- **Local & Device APK SHA-256 (exact match):**  
  `F3234C7B5DE6A9123009EEE45798B9107C7468CCDF28797BB275193011536E56`
- **ADB Reverse Tunnel:** `tcp:8081 -> tcp:8082` & `tcp:8082 -> tcp:8082` active to isolated `QaFinanceServerRunner` (PID `20620`) and disposable MariaDB (`31a7e2ba6902`, port `65251`, schema `moneylens_qa_80cbe4de81d6481db2ea9a5b04a38c9d`).

---

## 2. Physical Product Title Persistence & Database Evidence (M2)

- **QA Account `101` Baseline (preserved from VISION-05):** `1` transaction (`#1`, `Sản phẩm quét nhanh`, `25000.0`).
- **New Owner-Confirmed QA Transaction (`#2`):**
  - `transactionId`: `2`
  - `title`: `nước tẩy trang Cocon` (Vietnamese Unicode `ướ`, `ẩ` preserved end-to-end across `ReceiptReviewScreen` → `MoneyLensNavHost` → `AiConfirmationScreen` → API request → MariaDB → API response → Transaction History → Transaction Detail → Home)
  - `amount`: `25000.0` (`25.000 đ`)
  - `transactionType`: `EXPENSE`
  - `categoryId`: `11` (`QA own expense`)
  - `wallet`: `QA A` (`walletId=1001`)
  - `sourceType`: `PRODUCT_SCAN`
  - `transactionDate`: `2026-12-18T16:24:27`
- **Account Isolation:** QA account `202` has `0` transactions.
- **Dashboard & History Consistency:**
  - **Giao dịch** (`09-transaction-list.png`): `2 ảnh đã chụp • 2 giao dịch`, `Tổng chi tiêu: 50.000đ`.
  - **Chi tiết** (`08-transaction-detail.png`): `#2`, `-25.000 đ`, `nước tẩy trang Cocon`, product image preserved.
  - **Home** (`10-home-dashboard-50k.png`): `50.000đ` (`+25.000đ` increase from `25.000đ` baseline), `2 lần chụp • 2 giao dịch`.

---

## 3. MariaDB Integration & Failure-State Verification (M2–M3)

- **Isolated MariaDB Integration Tests (`./mvnw.cmd test "-Dmoneylens.mariadb.qa=true" "-Dtest=SmartSnap*MariaDb*,TransactionIdempotencyMariaDbTest" -o`)**:  
  **45 passed, 0 failed, 0 skipped** on ephemeral Testcontainers `mariadb:10.4.32`.
- **Android Failure-State & URI Encoding Tests (`ProductTitleAndFailureHandlingTest`)**:  
  **7 passed, 0 failed** (covers all 8 `BuddyState` values, `CLOUD_AI_UNAVAILABLE` vs `LOCAL_FALLBACK` vs `PRODUCT_NOT_IDENTIFIED`, stale-attempt rejection, `CancellationException` propagation, zero auto-retry, and Vietnamese Unicode + reserved URI character encoding/decoding).

---

## 4. Revised Live Acceptance Plan: Scope A & Scope B (M4)

Live requests remain **DISABLED** (`0` Gemini requests dispatched). See [proposed-live-acceptance.json](file:///d:/doan2/qa/vision-06/proposed-live-acceptance.json).

- **Scope A (Priority 1 — Canonical App Live Acceptance, Budget: 1 request):**
  - `APP-LIVE-01` preview: [APP-LIVE-01-preview.jpg](file:///d:/doan2/qa/vision-06/APP-LIVE-01-preview.jpg) (`2,887,103` bytes)
  - Outbound SHA-256: `7FAA80BFF506DEC6E47A391C0F2C6BECC217E79E0958EC33C53FFC8295F5D2ED`
  - Awaits explicit owner approval before dispatch.
- **Scope B (Priority 2 — Remaining Historical Benchmark, Budget: 3 requests):**
  - `RW-ELEC-02` (`a9b5030a18e56b4609a0c02e31c460aabd000312db516309fb71bf3c564ae07e`)
  - `RW-HOU-03` (`ca702dcedaf2d94b1052dd666d1a3907d764040ec628acc572c1e9e7652f9201`)
  - `RW-UNK-01` (`b840ad20bbbe22a43e49a907d7ffbe1f9f1f4e280fb73efcb67f794d0be80c83`)
  - Excludes `RW-ELEC-01` (`PASS_INFERENCE`) and `RW-PER-03` (`PASSED`).
- **Shared Guardrails:** Project `moneylens-smartsnap` (`102020567596`), model `gemini-3.5-flash-lite`, Free Tier, Billing OFF, 0 retries, ≥60s spacing, stop on error, independent immutable ledgers, no production changes.

---

## 5. Outstanding Limitations

1. Live Gemini acceptance (Scope A & Scope B) has not yet been authorized or executed.
2. Production deployment and billing remain disabled.
3. Main transaction flow uses fixed VND formatting and device-local dates; installed APK is debug-signed.
