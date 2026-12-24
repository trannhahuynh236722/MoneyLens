# VISION-06.2 Canonical Application Gemini Live Acceptance Report

**Status:** `VISION_06_2_BLOCKED`  
**Canonical Application ID:** `com.moneylens.app`  
**Physical Device:** Vivo V2022 (Android 12, ADB serial `c2c7dab2`)  
**Completed:** 2026-12-18

---

## 1. Preflight Verification (M1)

| Check | Result | Evidence |
| :--- | :--- | :--- |
| Installed APK SHA-256 | `PASS` | `f3234c7b5de6a9123009eee45798b9107c7468ccdf28797bb275193011536e56` (matches VISION-06.1) |
| Device Connectivity | `PASS` | `c2c7dab2` connected and unlocked (`isKeyguardShowing=false`) |
| QA DB & Account Isolation | `PASS` | QA `101`: `2` transactions (`50,000` VND); QA `202`: `0` transactions |
| Production & Billing State | `PASS` | Production `DISABLED`; Billing `OFF` |
| Outbound Payload Sanitization & Hash | `BLOCKED` | See Blocker 1 below |
| Canonical App Live Provider Gate | `BLOCKED` | See Blockers 2 & 3 below |

---

## 2. Preflight Blockers (0 Gemini Requests Dispatched)

1. **Payload Sanitization & SHA-256 Mismatch (`BLOCKER_1_PAYLOAD_SANITIZATION_MISMATCH`)**:
   - The approved [APP-LIVE-01-preview.jpg](file:///d:/doan2/qa/vision-06/APP-LIVE-01-preview.jpg) (`2,887,103` bytes, SHA-256 `7FAA80BFF506DEC6E47A391C0F2C6BECC217E79E0958EC33C53FFC8295F5D2ED`) is the raw uncropped `original.jpg`, which includes the laptop background and EXIF metadata and exceeds the 384 KB `VisionProductHttpLimits.REQUEST_BYTES` limit.
   - Inside MoneyLens, [CloudImageCropPreparer.prepareCroppedProductJpeg](file:///d:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/CloudImageCropPreparer.kt) crops the product ROI, strips metadata, and re-encodes the JPEG — changing the outbound bytes and SHA-256. Per M1 preflight rules, dispatch is blocked until the exact sanitized crop preview and SHA-256 are approved.
2. **Android UI `FAKE_QA`-Only Gate (`BLOCKER_2_ANDROID_UI_FAKE_QA_GATE`)**:
   - [ReceiptReviewScreen.kt:1376](file:///d:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L1376) hardcodes `st.status.providerType == "FAKE_QA"` for `cloudReady`, preventing the installed APK from enabling `Phân tích sâu` against a live `GEMINI` backend.
3. **QA Runner Mode (`BLOCKER_3_QA_RUNNER_MODE`)**:
   - [QaFinanceServerRunner.java:115](file:///d:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java#L115) only supports `provider-mode=DISABLED` or `FAKE_QA`.

---

## 3. Safety & Integrity Summary

- **Gemini Requests Dispatched:** `0`
- **Cloud Image Uploads:** `0`
- **Scope B Executed:** `false` (not authorized)
- **Production Transactions:** `0` (`DISABLED_AND_UNTOUCHED`)
- **Historical Ledgers & `B.8`:** Preserved (`B.8` remains `STOPPED`, live Gemini benchmark remains `2/5`).
