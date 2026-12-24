# VISION-05 Final Integration Report

**Status:** `VISION_05_INTEGRATED_APP_READY_FOR_LIVE_ACCEPTANCE`  
**Canonical Application ID:** `com.moneylens.app`  
**Physical Device:** Vivo V2022 (Android 12, ADB serial `c2c7dab2`)  
**Completed:** 2026-12-18

---

## 1. Milestone Classification

| Milestone | Classification | Summary |
| :--- | :--- | :--- |
| M1 — Checkpoint Recovery | `PASS_EVIDENCE_VERIFIED` | Recovered `consolidation-audit.json`, APK artifacts, Git HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`, and running QA backend/MariaDB. |
| M2 — Environment Verification | `PASS_EVIDENCE_VERIFIED` | Verified `QaFinanceServerRunner` on `127.0.0.1:8082` (`DISABLED` provider), MariaDB `mariadb:10.4.32` (`31a7e2ba6902`, port `65251`, schema `moneylens_qa_80cbe4de81d6481db2ea9a5b04a38c9d`), `adb reverse tcp:8082 tcp:8082`, exact APK SHA-256 match on device, and restored QA account `101` session. |
| M3 — Owner-Assisted Camera Acceptance | `PASS_EVIDENCE_VERIFIED` | Owner captured Cocoon makeup remover bottle on `Chụp sản phẩm`; verified `LOCAL_OCR_P3` local fallback (`Chưa xác định được sản phẩm`), preserved image, collapsed optional fields, hidden legacy parser diagnostics, and no invented price. |
| M4 — Gallery & Transaction Acceptance | `PASS_EVIDENCE_VERIFIED` | Owner selected authorized Cocoon bottle image via Android `PhotoPickerActivity`; ML Kit OCR/P3 returned `Nhận diện một phần` (`Nuóc tấy tran8`). Entered `25.000 đ` via numeric keyboard, verified formatting & keyboard dismissal, selected `QA own expense` (`#11`) & wallet `QA A` (`#1001`), and after explicit owner confirmation saved transaction `#1` to isolated QA DB. |
| M5 — Regression Closure | `PASS_EVIDENCE_VERIFIED` | Verified transaction history (`Giao dịch`), Home dashboard `+25.000đ` update (`1 lần chụp • 1 giao dịch`), QA account `202` isolation (`0` transactions), and release diagnostic gating (`diagnosticQa && BuildConfig.DEBUG`). |
| M6 — Final Report & Handoff | `PASS_EVIDENCE_VERIFIED` | Generated final reports, acceptance JSON, safety audit JSON, and left MoneyLens open on the verified Home screen. |

---

## 2. Build & Artifact Verification

- **Debug APK Path:** `D:\doan2\app\build\outputs\apk\debug\app-debug.apk`
- **Debug APK SHA-256:** `FD8AE14B362A44ED2A867020600E5FC9CD43D64BD757E1CC6249B9A6155552D5`
- **Installed Device APK SHA-256:** `fd8ae14b362a44ed2a867020600e5fc9cd43d64bd757e1cc6249b9a6155552d5` (exact match, no reinstall required)
- **AndroidTest APK Path:** `D:\doan2\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk`
- **AndroidTest APK SHA-256:** `7AC4F4B9E565A00DE34FF774B9E7DED0CD7D68E79687A46C0000C49A7CB7B5D6`

---

## 3. Test & Verification Counts

### Verified Historical Test Counts (Codex Checkpoint Prior to Resume)
- Targeted Android JVM tests: **35 passed**
- Backend tests: **25 passed**
- Physical instrumentation tests: **7 passed**
- Release Kotlin compilation: **PASSED**

### Newly Executed Checks (This Resume Session)
1. Device APK SHA-256 verification against `app-debug.apk`: **PASSED**
2. Isolated backend (`127.0.0.1:8082`, `DISABLED` provider) & MariaDB (`65251`) verification: **PASSED**
3. QA account `101` session restore and baseline check (`0` transactions, wallet `QA A`, active expense categories `#10`, `#11`): **PASSED**
4. Owner-assisted live camera capture of Cocoon makeup remover bottle (`LOCAL_OCR_P3` fallback, preserved image, hidden legacy diagnostics): **PASSED**
5. Owner-selected gallery import (`PhotoPickerActivity`), partial OCR/P3 recognition (`Nuóc tấy tran8`, no invented price): **PASSED**
6. Numeric keyboard `25.000 đ` entry, formatting, and keyboard dismissal: **PASSED**
7. Owner-confirmed remote transaction save (`#1`, `25000.0`, `EXPENSE`, `categoryId=11`, `wallet=QA A`, `sourceType=PRODUCT_SCAN`): **PASSED**
8. QA account `202` isolation check (`0` transactions): **PASSED**
9. Transaction history (`Giao dịch`) and Home dashboard (`+25.000đ`, `1 lần chụp • 1 giao dịch`) UI verification: **PASSED**
10. Release diagnostic gating check (`ReceiptReviewScreen.kt:751`): **PASSED**

---

## 4. Known Limitations

1. The main MoneyLens transaction flow uses fixed VND formatting and device-local recording dates; prior QA harness USD/timezone profiles are not yet integrated into the main application.
2. Live Gemini recognition remains disabled (`DISABLED`); historical real-world Gemini benchmark remains `2/5`.
3. The verified build (`app-debug.apk`) is debug-signed, not a production release APK.

---

## 5. Safety, Production & Git Integrity

- **Production Configuration State:** `DISABLED_AND_UNTOUCHED`
- **Gemini Requests:** `0`
- **Other External AI Requests:** `0`
- **Cloud Image Uploads:** `0`
- **Production Transactions:** `0`
- **Git HEAD:** `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` (preserved; no reset, clean, commit, or push)
- **Frozen V1/V2/P3 & Ledgers:** Preserved; `B.8` remains `STOPPED`; live Gemini benchmark remains `2/5`.
