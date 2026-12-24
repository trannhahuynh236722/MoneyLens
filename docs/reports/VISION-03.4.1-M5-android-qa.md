# VISION-03.4.1 M5 · Final Android QA & Closure

**Status: `VISION_03_4_1_READY_WITH_KNOWN_BACKLOG`** · 16/12/2026

## 1. Physical Device (`c2c7dab2` · vivo V2022 · Android 12 · SDK 31)

- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk` (SHA-256 `41998dbcadea208dfcd47fcde5bfbc5a7cf4a70ec5f4a98169d4d22948464ca8`).
- `VisionProductQaUiTest`: **14/15 PASS**, **1 FAIL** (`55.21s`) — failure in `systemPhotoPickerSelectsIsolatedQaAlbum` (`System Photo Picker did not expose Collections/Albums`).
- `VisionPhotosTabQaTest`: **0/1 PASS**, **1 FAIL** (`15.309s`) — failure in `photosTabDiscoversAndImportsExactFixtures` (`System Photo Picker Photos tab was not exposed`).
- **Root Cause (`ENVIRONMENT_LIMITATION / TEST_BUG`)**: On Android 12 (SDK 31), `PickVisualMedia` delegates to `DocumentsUI` / OEM picker instead of Android 13+ Google System Photo Picker (`Photos` / `Collections` / `Albums` tabs). On `emulator-5580` (Android 16 Photo Picker v17), `VisionPhotosTabQaTest` passed **1/1** (`21.495s`).
- Screenshot: [`physical-device-state.png`](file:///D:/doan2/qa/vision-03.4.1/screenshots/physical-device-state.png).
