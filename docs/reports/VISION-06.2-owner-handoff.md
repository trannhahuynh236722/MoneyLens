# VISION-06.2 Owner Handoff

**Status:** `VISION_06_2_BLOCKED`  
**Gemini Requests Dispatched:** `0`

---

## Why Scope A Was Blocked at Preflight (No Live Request Sent)

1. **Sanitized Outbound Image Required:** The approved `APP-LIVE-01-preview.jpg` (`2.88 MB`, SHA-256 `7FAA80BFF506DEC6E47A391C0F2C6BECC217E79E0958EC33C53FFC8295F5D2ED`) is the raw uncropped photo (containing laptop background and exceeding the 384 KB limit). MoneyLens's `CloudImageCropPreparer` crops and strips metadata before upload, which changes the outbound bytes and SHA-256.
2. **Android UI Gate Hardcodes `FAKE_QA`:** [ReceiptReviewScreen.kt:1376](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L1376) currently requires `providerType == "FAKE_QA"`, so the installed APK cannot dispatch to a live `GEMINI` provider without a targeted fix and rebuild.
3. **QA Runner Mode:** [QaFinanceServerRunner.java:115](file:///d:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java#L115) only supports `DISABLED` or `FAKE_QA`.

---

## Recommended Next Steps to Unblock Scope A

1. Update `ReceiptReviewScreen.kt` (allow `GEMINI` when QA/authorized) and `QaFinanceServerRunner.java` (1-request `GEMINI` isolated QA mode with DPAPI secret via `with-qa-gemini-secret.ps1`).
2. Generate the exact cropped, metadata-stripped `APP-LIVE-01` JPEG via `CloudImageCropPreparer`, record its new SHA-256, and present it for your explicit approval before dispatching the 1 request.
