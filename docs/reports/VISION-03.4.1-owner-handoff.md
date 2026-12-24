# VISION-03.4.1 · Bàn giao Owner

**`VISION_03_4_1_READY_WITH_KNOWN_BACKLOG`** · 16/12/2026

- **Thiết bị thật đã kiểm tra**: `c2c7dab2` (`vivo V2022`, Android `12`, SDK `31`), cài `app-debug.apk` (`41998dbc...`) bằng `install -r` không xóa dữ liệu máy.
- **Kết quả trên máy thật**: `VisionProductQaUiTest` đạt **14/15** (`55.21s`) — toàn bộ luồng Camera, Expense Draft, chỉnh sửa tên/danh mục/số tiền, xoay màn hình, xử lý lỗi offline/timeout/hủy và xác nhận lưu cô lập đều **PASS**.
- **Nguyên nhân 1 ca lỗi Photo Picker trên máy thật & `VisionPhotosTabQaTest`**: `c2c7dab2` chạy **Android 12 (SDK 31)** nên `PickVisualMedia` mở `DocumentsUI` / trình chọn OEM thay vì Google System Photo Picker (chỉ có từ Android 13+ với tab `Photos` / `Collections`). Trên `emulator-5580` (Android 16), `VisionPhotosTabQaTest` đạt **1/1 PASS**.
- **An toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production `DISABLED`, V1/V2/P3/Git index & 3 ledger lịch sử giữ nguyên.

> Đã dừng tại VISION-03.4.1; chưa chuyển sang VISION-03.5 hoặc VISION-04.
