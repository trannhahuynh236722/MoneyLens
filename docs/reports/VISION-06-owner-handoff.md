# VISION-06 Owner Handoff

**Status:** `VISION_06_READY_FOR_CONSOLIDATED_ACCEPTANCE`  
**Consolidated Debug APK:** `D:\doan2\app\build\outputs\apk\debug\app-debug.apk`  
**SHA-256:** `F3234C7B5DE6A9123009EEE45798B9107C7468CCDF28797BB275193011536E56`

---

## Summary of Changes Ready for Physical Acceptance

1. **Product Title Persistence Fixed:** User-edited product titles (including Vietnamese Unicode such as `Nước tẩy trang Cocoon`) are now passed via the navigation route and synced reliably across `ReceiptReviewScreen` → `MoneyLensNavHost` → `AiConfirmationScreen` → backend persistence.
2. **Failure Handling & Buddy States Completed:** Added `IMAGE_SELECTED`, `CLOUD_AI_UNAVAILABLE`, `LOCAL_FALLBACK`, and `MANUAL_ENTRY` Buddy states plus `HybridRecognitionState.CLOUD_UNAVAILABLE` so cloud unavailability is never misclassified as a confirmed `UNKNOWN` product and never auto-retried.
3. **Offline Regression Passed:** 96 Android SmartSnap unit tests passed, 95 backend unit/controller tests passed, Release Kotlin compilation passed, and 1 consolidated Debug APK built.
4. **Zero Live Calls:** `0` Gemini requests, `0` cloud uploads, `0` production transactions.

---

## Next Step (M7 — Consolidated Physical Device Session)

When you are ready for the single consolidated physical acceptance on **Vivo V2022** (`c2c7dab2`):
1. Ensure the phone is **connected via USB** and **unlocked**.
2. Confirm so I can install the consolidated APK (preserving existing app data) and verify the updated product title persistence + failure states in one session.
3. Separately, review [proposed-live-acceptance.json](file:///d:/doan2/qa/vision-06/proposed-live-acceptance.json) if/when you wish to authorize the 4-request Free Tier live Gemini acceptance batch.
