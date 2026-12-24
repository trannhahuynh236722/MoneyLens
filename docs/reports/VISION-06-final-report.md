# VISION-06 Final Integration & Live Readiness Report

**Status:** `VISION_06_READY_FOR_CONSOLIDATED_ACCEPTANCE`  
**Canonical Application ID:** `com.moneylens.app`  
**Target Device:** Vivo V2022 (Android 12, ADB serial `c2c7dab2`)  
**Completed:** 2026-12-18

---

## 1. Root Cause & Fix for Product Title Discrepancy (M2)

### Observed Discrepancy
During VISION-05 physical acceptance, the owner-entered product title (`Nuoc tay trang Cocoon`) was not shown on `AiConfirmationScreen` during the second (remote `101`) run; instead, `Sản phẩm quét nhanh` was displayed and persisted as transaction `#1`.

### Root Cause
1. [MoneyLensNavHost.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/navigation/MoneyLensNavHost.kt#L706-L716) passed `merchant = snapshot.merchantName.orEmpty()` to `ai_confirmation`, but **did not pass `title`** (`snapshot.extractedTitle` / `snapshot.productName`) in the navigation route.
2. [AiConfirmationScreen.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt#L151-L158) relied exclusively on `SmartSnapSessionDraftCache.get(accountKey, resolvedDraftUuid)` for the product title, and its async `LaunchedEffect(cachedDraft)` (lines 191–205) synced `amount`, `categoryId`, and `remoteWalletId` **without syncing `title`**. Whenever `cachedDraft` was unavailable synchronously or `extractedTitle` was null, it fell back to `"Sản phẩm quét nhanh"`.
3. [ReceiptReviewScreen.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L479-L482) populated `editedTitle` only from `merged.extractedTitle`, ignoring `merged.productName` if `extractedTitle` was null.

### Data-Layer Fixes
- Added `title` navigation argument in `MoneyLensNavHost.kt` populated from `snapshot.extractedTitle ?: snapshot.productName`.
- Added `initialTitle: String? = null` to `AiConfirmationScreen` and updated `LaunchedEffect(cachedDraft)` to sync `title` from `extractedTitle ?: productName ?: merchantName` when `!userEditedTitle`.
- Updated `ReceiptReviewScreen.kt` to fall back to `merged.productName` when `merged.extractedTitle` is blank.
- Verified `SmartSnapConfirmRepository` and backend `SmartSnapScanTransactionService` preserve UTF-8 Vietnamese titles (`Nước tẩy trang Cocoon`) verbatim.

---

## 2. Recognition Failure Handling & Pipeline Audit (M3–M4)

- Added distinct `BuddyState` entries in [SmartSnapModels.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapModels.kt): `IMAGE_SELECTED`, `CLOUD_AI_UNAVAILABLE`, `LOCAL_FALLBACK`, and `MANUAL_ENTRY` (alongside `ANALYZING`, `RECOGNIZED_SUCCESS`, `NEEDS_USER_REVIEW`, `PRODUCT_NOT_IDENTIFIED`, `PRICE_NOT_IDENTIFIED`, `IMAGE_NOT_CLEAR`, `SAVED_SUCCESS`).
- Added `HybridRecognitionState.CLOUD_UNAVAILABLE` in [HybridModels.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridModels.kt) and updated [ProductRecognitionCoordinator.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductRecognitionCoordinator.kt) and [HybridRecognitionEngine.kt](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridRecognitionEngine.kt) so provider unavailability (network error, timeout, HTTP 429, HTTP 503, invalid response) is **never** classified as a confirmed `UNKNOWN` product and **never** auto-retried.
- Verified `ProductProviderPolicy` remains fail-closed (`deploymentAuthorized = false`), no API keys exist in Android, and frozen V1/V2/P3 parsers are untouched.

---

## 3. Test & Build Verification (M5)

### Newly Executed Offline Tests (VISION-06)
- **Android SmartSnap Unit Tests (`./gradlew.bat testDebugUnitTest --tests "com.moneylens.app.smartsnap.*" --offline`)**: **96 passed, 0 failed** (includes 6 new tests in [ProductTitleAndFailureHandlingTest.kt](file:///d:/doan2/app/src/test/java/com/moneylens/app/smartsnap/ProductTitleAndFailureHandlingTest.kt)).
- **Backend Unit & Controller Tests (`./mvnw.cmd test -Dtest="SmartSnap*,Transaction*Test" -o`)**: **95 passed, 0 failures** (`171` total, `76` MariaDB integration tests skipped offline).
- **Release Kotlin Compilation (`compileReleaseKotlin`)**: **PASSED**.
- **Consolidated Debug APK (`assembleDebug`)**:
  - Path: `D:\doan2\app\build\outputs\apk\debug\app-debug.apk`
  - SHA-256: `F3234C7B5DE6A9123009EEE45798B9107C7468CCDF28797BB275193011536E56`

### Historical Checkpoint Counts (Preserved from VISION-05)
- Targeted Android JVM tests: 35 passed
- Backend tests: 25 passed
- Physical instrumentation tests: 7 passed

---

## 4. Controlled Live Readiness Proposal (M6)

- **Gemini Requests Dispatched in VISION-06:** `0`
- **Historical Benchmark Preserved:** `2/5` (`RW-ELEC-01` mouse, `RW-PER-03` Sea Makeup setting spray passed; `B.8` remains `STOPPED` after `RW-ELEC-02` HTTP 503).
- **Proposal:** [proposed-live-acceptance.json](file:///d:/doan2/qa/vision-06/proposed-live-acceptance.json) — `4` total requests (`3` remaining benchmark cases `RW-ELEC-02`, `RW-HOU-03`, `RW-UNK-01` + `1` canonical app live test `APP-LIVE-01`) on `moneylens-smartsnap` / `gemini-3.5-flash-lite`, Free Tier, Billing OFF, 0 retries, ≥60s spacing, stop on error. **Awaiting explicit owner authorization.**

---

## 5. Remaining Limitations

1. Consolidated physical acceptance on Vivo V2022 (`c2c7dab2`) with the newly built APK (`F3234C...`) has not yet been executed.
2. Live Gemini acceptance and production deployment remain disabled and unexecuted.
3. Main transaction flow still uses fixed VND formatting and device-local dates; verified APK is debug-signed.
