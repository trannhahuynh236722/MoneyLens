# MoneyLens V2 · VISION-03.4.2 Final Report

**`VISION_03_4_2_PHOTO_PICKER_COMPATIBILITY_PASS`** · 16/12/2026

1. **Root Cause (M1)**:
   - On `c2c7dab2` (`vivo V2022`, Android `12`, SDK `31`, locale `vi-VN`), `PickVisualMedia` / `PICK_IMAGES` resolves to **Google System Photo Picker** via Mainline `com.google.android.providers.media.module` (`PhotoPickerActivity`), **not** `DocumentsUI`.
   - Classification: **`TEST_BUG`** (no `APP_BUG` in `CameraScreen.kt`). Existing QA tests hardcoded `com.google.android.photopicker` and English labels (`Photos`, `Collections`, `Albums`, `Photo taken`, `Done`, `Add (1)`), failing on `vi-VN` (`Ảnh`, `Album`, `Ảnh được chụp vào...`) and on `emulator-5580` (`com.google.android.photopicker` v17, where `Vision02-Isolated` is not surfaced at top-level `Collections`).
2. **Compatibility Fixes (M2)**:
   - Updated [`VisionPhotosTabQaTest.kt`](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/VisionPhotosTabQaTest.kt) and [`VisionProductQaUiTest.kt`](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/VisionProductQaUiTest.kt) to detect picker packages dynamically (`com.google.android.providers.media.module`, `com.google.android.photopicker`, `documentsui`), support bilingual labels (`Ảnh`/`Photos`, `Album`/`Albums`/`Collections`, `Xong`/`Done`, `Thêm`/`Add`), and fall back to exact pixel-matched QA fixture selection on `Photos`/`Ảnh` when an album is not surfaced under `Collections`. All SHA-256 and byte-for-byte assertions remain intact.
3. **Physical Device Verification (`c2c7dab2`, M3)**:
   - `VisionPhotosTabQaTest#photosTabDiscoversAndImportsExactFixtures` (`visionPhotosSelect=true`): **1/1 PASS** (`8.156s`) — verified `QA01` (`28213` B, `412721c2...`), `QA02` (`17772` B, `0c3ed989...`), `content://media` URI import, and cancel-and-reopen preservation.
   - `VisionProductQaUiTest` (Photo Picker & URI import): **3/3 PASS** (`17.897s`).
   - `VisionProductQaUiTest` (Offline review screen): **2/2 PASS** (`9.485s`).
   - Sanitized screenshots saved in [`qa/vision-03.4.2/screenshots/`](file:///D:/doan2/qa/vision-03.4.2/screenshots/).
4. **Emulator & Regression (`emulator-5580`, Android 17, SDK 37, M4)**:
   - `VisionPhotosTabQaTest#photosTabDiscoversAndImportsExactFixtures` (`visionPhotosSelect=true`): **1/1 PASS** (`14.429s`).
   - `VisionProductQaUiTest` (Photo Picker & URI import): **3/3 PASS** (`21.567s`).
   - Gradle offline (`--offline`): `:app:testDebugUnitTest` **558/558 PASS**, `:app:assembleDebug` **PASS** (`32463055...`), `:app:compileReleaseSources` **PASS**.
5. **Safety Audit (M5)**:
   - `0` Gemini requests · `0` cloud uploads · Billing `OFF` · Production `DISABLED` · `0` real transactions.
   - `HEAD` (`6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`) & staged diff (`0fef0111707b9958c76df3784e49358a01f8cfd097e3cc0b656c7ae32110468a`) unchanged.
   - Stopped after `VISION-03.4.2`.
