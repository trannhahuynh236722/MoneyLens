# VISION-03.4.1 Progress Log

## M1 · Physical Device Preflight
- **Status**: **`BLOCKED_DEVICE_UNAVAILABLE`**
- **Việc đã làm**:
  - Đối chiếu checkpoint VISION-03.4: Git `HEAD` (`6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`), Staged diff SHA-256 (`0fef0111...`), Canonical schema SHA-256 (`dfaa8b82...`), và Debug APK SHA-256 (`41998dbc...`) đều khớp `100%`.
  - Chạy `adb devices -l`: chỉ có `emulator-5580` (`sdk_gphone16k_x86_64`), **không có điện thoại vật lý nào đang kết nối**.
  - Kiểm tra `app/build.gradle.kts#L21`: Debug APK dùng `applicationId = "com.moneylens.app"` (trùng package production, không có `applicationIdSuffix`).
- **File đã tạo/sửa**:
  - Created `qa/vision-03.4.1/m1-physical-device-preflight.json`
  - Created `docs/reports/VISION-03.4.1-progress-log.md`
- **Test đã chạy**: `adb devices -l` và baseline hash check (chưa cài APK, chưa chạy M2–M5).
- **PASS/FAIL**: **BLOCKED** (`BLOCKED_DEVICE_UNAVAILABLE`).
- **Điều kiện an toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production flags unchanged, Git HEAD/index unchanged, không cài đè APK.
- **Milestone tiếp theo**: Đang dừng tại M1 chờ owner kết nối điện thoại thật và xác nhận phương án cô lập package (`com.moneylens.app` vs debug suffix).

## M1 (Re-check after device connection) · Physical Device Preflight
- **Status**: **PASS**
- **Việc đã làm**: Xác minh điện thoại thật `c2c7dab2` (`vivo V2022`, Android `12`, SDK `31`, còn `39G` trống `/data`). Package đang cài `com.moneylens.app` có cờ `DEBUGGABLE` + `TEST_ONLY` (bản QA debug từ `2026-12-14`, không phải production).
- **File đã tạo/sửa**: `qa/vision-03.4.1/m1-physical-device-preflight.json`, `docs/reports/VISION-03.4.1-progress-log.md`.
- **Test đã chạy**: `adb devices -l`, `getprop`, `df -h`, `dumpsys package com.moneylens.app`.
- **PASS/FAIL**: **PASS**.
- **Điều kiện an toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production flags unchanged, không xóa dữ liệu trên máy.
- **Milestone tiếp theo**: M2 — Camera & Gallery Physical QA trên `c2c7dab2`.

## M2, M3, M4 & M5 · Physical Device Execution (`c2c7dab2`, vivo V2022, Android 12)
- **Status**: M3/M4 **PASS**, M2/M5 **PARTIAL** (`VISION_03_4_1_READY_WITH_KNOWN_BACKLOG`)
- **Việc đã làm**: Cài `app-debug.apk` (`41998dbc...`) và `app-debug-androidTest.apk` lên `c2c7dab2` bằng `install -r`; chạy `VisionProductQaUiTest` (**14/15 PASS, 1 FAIL**, `55.21s`) và `VisionPhotosTabQaTest` (**0/1 PASS, 1 FAIL**, `15.309s`); chụp màn hình `qa/vision-03.4.1/screenshots/physical-device-state.png`; xác minh lại Git baseline, 3 ledger lịch sử và production flags.
- **File đã tạo**: `qa/vision-03.4.1/m5-physical-device-results.json`, `qa/vision-03.4.1/final-acceptance-results.json`, `qa/vision-03.4.1/final-safety-audit.json`, `qa/vision-03.4.1/screenshots/physical-device-state.png`, `docs/reports/VISION-03.4.1-M5-android-qa.md`, `docs/reports/VISION-03.4.1-final-report.md`, `docs/reports/VISION-03.4.1-owner-handoff.md`.
- **Root cause lỗi Photo Picker**: Android 12 (SDK 31) không có Google System Photo Picker (`Photos`/`Collections`/`Albums` tabs), nên `PickVisualMedia` rơi về `DocumentsUI`/OEM picker (`ENVIRONMENT_LIMITATION / TEST_BUG`).
- **Điều kiện an toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production `DISABLED`, Git `HEAD` & staged diff unchanged.
