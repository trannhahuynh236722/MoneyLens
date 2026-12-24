# VISION-07 — SmartSnap UX Simplification Report

**Status**: `VISION_07_READY_FOR_LIVE_ACCEPTANCE`  
**Canonical App**: `com.moneylens.app`  
**Gemini Requests Dispatched**: `0`  
**Billing**: `OFF` · **Production**: `DISABLED`

## 1. Changes Implemented

- **`app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapAutoCloudHelper.kt`**
  - Added `SmartSnapAutoCrop.resolveProductRoi` and `SmartSnapAutoCrop.buildProductFocus` so product scans automatically receive a deterministic centered ROI (`0.08f, 0.08f, 0.92f, 0.92f`) when no manual ROI is selected, while keeping `Chọn vùng sản phẩm` available as an optional manual override.
  - Added `ImmutableCropCacheKey` and `ImmutableCropCache` to prepare and cache the sanitized JPEG (`PreparedCroppedUpload`) and `CroppedPrivacyInspection` once per `(draftUuid, originalImagePath, roi, rotationDegrees, loginId)`. Consent preview, `cropSha256`, and backend dispatch reference the exact same immutable byte payload without re-cropping or hash drift.
  - Added `SmartSnapCloudConsentState` and `SmartSnapCloudConsentStore` (`SharedPreferences` scoped per `accountKey` + `PRIVACY_NOTICE_VERSION`) so explicit user consent is persisted across scans instead of repeating the consent sheet on every product scan.
  - Added `shouldAutoAnalyzeProduct` / `shouldAutoAnalyzeProductCore` to gate automatic cloud analysis on backend authorization, network availability, eligibility, text & cropped-image privacy sanitization, persisted consent, and single-attempt payload tracking (`autoAnalyzedPayloads`, preventing automatic retries on error).
- **`app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt`**
  - Wired `SmartSnapAutoCrop.buildProductFocus` into the integrated product scan flow.
  - Refactored `prepareCropPreview()` to return cached `CachedImmutableCrop` without re-cropping or resetting persisted consent.
  - Extracted `executeCloudProductAnalysis(...)` shared by automatic analysis and the one-time consent sheet, preserving `visiblePriceEvidence = null` (price remains blank & editable without evidence) and auto-filling supported product title & category via `SmartResultFusion.fuseWithGemini` + `syncVisibleFieldsFromDraft`.
  - Added automatic preparation & analysis `LaunchedEffect` when eligible and consent permits; opens the one-time consent sheet automatically only if consent is not yet granted and has not been dismissed for the current draft.
  - Removed QA environment wording from the normal user consent checkbox.
- **`app/src/test/java/com/moneylens/app/smartsnap/Vision07AutoCropAndCacheTest.kt`**
  - Added 4 targeted JVM unit tests covering deterministic auto-crop + manual ROI override, immutable crop cache key stability/invalidation, consent & privacy auto-analysis gating (including no-retry guard), and Gemini title/category fusion with blank price when unsupported.

## 2. Verification Results

- **Android Targeted Tests**: `.\gradlew.bat testDebugUnitTest --tests "com.moneylens.app.smartsnap.*" --offline`
  - `Vision07AutoCropAndCacheTest`: **4/4 passed** (0 failures, 0 skipped)
  - Total `com.moneylens.app.smartsnap.*` suite: **102/102 passed** (0 failures, 0 skipped)
- **Compilation & Build**: `.\gradlew.bat compileReleaseKotlin assembleDebug --offline`
  - `compileReleaseKotlin`: **PASSED**
  - `assembleDebug`: **PASSED**
  - Debug APK (`app/build/outputs/apk/debug/app-debug.apk`) SHA-256: `64B9733BDB9563E1F19372F9D2BDF210C98F9D44521B7049381E048F08827502`
- **Backend**: No backend source files were modified (`QaOneShotLedgerGuard`, 1-shot budget, QA hash guard, and historical ledgers remain untouched; `mvn` is not on the PowerShell `PATH` in this shell).

## 3. Sanitized Preview & Hash

- Preserved sanitized preview: `qa/vision-06.3/APP-LIVE-02-sanitized-preview.jpg` (`480x1024`, `64,808` bytes)
- Verified SHA-256: `f8bb7b25f09bef41d1536e3855a2af4e5ca6b3d8fc777bf71d6ced2b51e9a67b`

## 4. Remaining Blockers for Live Acceptance

1. **Physical APK Install**: The newly built Debug APK (`64B9733BDB9563E1F19372F9D2BDF210C98F9D44521B7049381E048F08827502`) has not yet been installed onto Vivo V2022 (`c2c7dab2`).
2. **Exact-Payload Live Authorization**: Owner authorization is required before installing the updated APK, capturing/previewing the exact immutable payload on-device, and dispatching 1 live Gemini request (Billing OFF, Production DISABLED).
