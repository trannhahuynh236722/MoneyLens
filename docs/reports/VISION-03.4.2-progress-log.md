# MoneyLens · VISION-03.4.2 Progress Log

## M1 — Root Cause Analysis (PASS)
- **Physical device**: `c2c7dab2` (`vivo V2022`, Android 12, SDK 31, locale `vi-VN`).
- **Actual Photo Picker on `c2c7dab2`**:
  - `android.provider.action.PICK_IMAGES` resolves to `com.google.android.providers.media.module/com.android.providers.media.photopicker.PhotoPickerActivity` (`MediaProviderGoogle@373041980`), **not** `DocumentsUI`.
  - `android.intent.action.GET_CONTENT` (`image/*`) resolves to `com.google.android.providers.media.module/com.android.providers.media.photopicker.PhotoPickerGetContentActivity`.
  - Actual UI hierarchy (`vi-VN`): tabs `Ảnh` (selected) and `Album` inside `com.google.android.providers.media.module:id/tab_layout`; grid `picker_tab_recyclerview` with `icon_thumbnail` nodes and `content-desc="Ảnh được chụp vào ..."`.
- **Emulator**: `emulator-5580` (`MoneyLens_QA_Device`, Android 17, SDK 37, `en-US`) uses `com.google.android.photopicker` (`versionName=17`, `PhotopickerGoogle`) with `Photos` / `Collections` tabs.
- **Root Cause Classification**: `TEST_BUG` (no `APP_BUG` in `CameraScreen.kt`).
  - `VisionPhotosTabQaTest` hardcoded `pickerPackage = "com.google.android.photopicker"` and English labels (`Photos`, `Collections`, `Photo taken`, `Done`, `Add (1)`).
  - `VisionProductQaUiTest.systemPhotoPickerSelectsIsolatedQaAlbum` hardcoded `Collections`/`Albums` and `com.google.android.photopicker`, failing on `vi-VN` (`Album`, `com.google.android.providers.media.module`) and on `emulator-5580` where Photo Picker v17 does not surface `Vision02-Isolated` at top-level `Collections`.

## M2 — Photo Picker Compatibility (PASS)
- Updated [`VisionPhotosTabQaTest.kt`](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/VisionPhotosTabQaTest.kt) and [`VisionProductQaUiTest.kt`](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/VisionProductQaUiTest.kt) to support dynamic picker package detection (`com.google.android.providers.media.module`, `com.google.android.photopicker`, `documentsui`), bilingual labels (`Ảnh`/`Photos`, `Album`/`Albums`/`Collections`, `Xong`/`Done`, `Thêm`/`Add`), and exact pixel-matched tile fallback on `Photos`/`Ảnh` when `Collections` does not surface `Vision02-Isolated` at top level.
- Built `assembleDebugAndroidTest --offline` (`BUILD SUCCESSFUL`).

## M3 — Targeted Physical Device Verification on `c2c7dab2` (PASS)
- `VisionPhotosTabQaTest#photosTabDiscoversAndImportsExactFixtures` (`visionPhotosSelect=true`): **1/1 PASS** (`8.156s`).
  - Verified `QA01` (`28213` bytes, SHA-256 `412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378`) & `QA02` (`17772` bytes, SHA-256 `0c3ed989cd626ff40a1bef2797b7bf8445b48100ad19f913650a18f9b0c316bf`) via `content://media/...`, plus cancel-and-reopen preservation (`cancelPreservedSha256` match).
- `VisionProductQaUiTest` (Photo Picker & URI import): **3/3 PASS** (`17.897s`) — `existingCameraEntryOpensSystemPickerAndCancelsWithoutDraft`, `systemPhotoPickerSelectsIsolatedQaAlbum`, `galleryFixtureContentUriImportsExactBytesIntoPrivateDraft`.
- `VisionProductQaUiTest` (Offline review screen): **2/2 PASS** (`9.485s`) — `cancellationAndManualFallbackKeepTheImage`, `reviewRetainsEditsAndCurrencyThroughRecreation`.
- Sanitized screenshots saved in `qa/vision-03.4.2/screenshots/`.

## M4 — Emulator & Regression (PASS)
- `emulator-5580` (`MoneyLens_QA_Device`, Android 17, SDK 37, `en-US`):
  - `VisionPhotosTabQaTest#photosTabDiscoversAndImportsExactFixtures` (`visionPhotosSelect=true`): **1/1 PASS** (`14.429s`).
  - `VisionProductQaUiTest` (Photo Picker & URI import): **3/3 PASS** (`21.567s`) — `existingCameraEntryOpensSystemPickerAndCancelsWithoutDraft`, `systemPhotoPickerSelectsIsolatedQaAlbum`, `galleryFixtureContentUriImportsExactBytesIntoPrivateDraft`.
- Gradle offline regression (`--offline`):
  - `:app:testDebugUnitTest`: **558/558 PASS** (`0` failures, `0` errors, `0` skipped).
  - `:app:assembleDebug`: **PASS** (SHA-256 `32463055b8fc7654fca2269a212f45d2cfe638146b7fcb6db0c1b8a983da4030`).
  - `:app:compileReleaseSources`: **PASS**.

## M5 — Final Acceptance & Safety Audit (PASS)
- Status: **`VISION_03_4_2_PHOTO_PICKER_COMPATIBILITY_PASS`**.
- `gemini_requests: 0`, `cloud_uploads: 0`, `billing: OFF`, `production: DISABLED`, `real_transactions: 0`.
- `HEAD` (`6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`) and staged diff (`0fef0111707b9958c76df3784e49358a01f8cfd097e3cc0b656c7ae32110468a`) unchanged.
- App data and personal photos on `c2c7dab2` untouched.
