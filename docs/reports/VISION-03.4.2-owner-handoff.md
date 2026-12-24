# VISION-03.4.2 · Bàn giao Owner

**`VISION_03_4_2_PHOTO_PICKER_COMPATIBILITY_PASS`** · 16/12/2026

- **Nguyên nhân đã xác minh (`TEST_BUG`)**: Trên máy thật `c2c7dab2` (`vivo V2022`, Android 12, SDK 31, `vi-VN`), `PickVisualMedia` mở **Google System Photo Picker** qua `com.google.android.providers.media.module` (`PhotoPickerActivity`) với nhãn tiếng Việt **`Ảnh`** / **`Album`** (không phải `DocumentsUI`). Các bài test cũ hardcode `com.google.android.photopicker` và nhãn tiếng Anh (`Photos` / `Collections` / `Albums`), đồng thời không có fallback so khớp pixel khi `Collections` trên Photo Picker v17 không hiện `Vision02-Isolated`.
- **Kết quả kiểm chứng trên máy thật `c2c7dab2`**:
  - `VisionPhotosTabQaTest`: **1/1 PASS** (`8.156s`) — chọn đúng `QA01` & `QA02`, nhận `content://media` URI, đọc đúng byte/SHA-256, hủy chọn và mở lại Gallery an toàn.
  - `VisionProductQaUiTest` (Photo Picker + URI + Review offline): **5/5 PASS** (`3/3` Picker/URI trong `17.897s` + `2/2` Review offline trong `9.485s`).
- **Kết quả trên `emulator-5580` (Android 17, SDK 37) & Regression**:
  - `VisionPhotosTabQaTest`: **1/1 PASS** (`14.429s`); `VisionProductQaUiTest` (Picker/URI): **3/3 PASS** (`21.567s`).
  - `:app:testDebugUnitTest`: **558/558 PASS**; `:app:assembleDebug` & `:app:compileReleaseSources` (`--offline`): **PASS**.
- **An toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production `DISABLED`, `0` giao dịch thật, không xóa dữ liệu/ảnh trên `c2c7dab2`, Git `HEAD` & staged diff giữ nguyên.

> Đã dừng tại VISION-03.4.2; chưa triển khai VISION-03.5 hoặc VISION-04.
