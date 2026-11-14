# MoneyLens — Kế hoạch Nâng cấp & Sửa lỗi UI/UX Tiếp theo (Next Fix Plan)

**Ngày cập nhật**: 2026-11-07  
**Phạm vi**: Dựa trên kết quả Full UI Audit đối chiếu 42 danh mục giao diện từ Figma Education (`CmDmzWMP3cNRcMowllAMQH`).

---

## 🎯 Mục tiêu Kế hoạch

1. Triển khai **8 màn hình còn thiếu (`MISSING`)** thuộc 2 module chiến lược chính: **Mục tiêu tiết kiệm** và **Camera AI / Quét hóa đơn OCR**.
2. Hoàn thiện **4 màn hình `PARTIAL`** (Onboarding 03, Chi tiết giao dịch, Màn mừng thành công, Cài đặt thông báo).
3. Nâng cấp **1 màn hình `PLACEHOLDER`** (`CameraScreen.kt` - Camera viewfinder live stream).

---

## 📅 Lộ trình Triển khai Chi tiết

### Phase 1: Module Mục tiêu Tiết kiệm (Savings Goals — Ưu tiên hàng đầu)
- **Các màn hình liên quan**: `SCR-35` (`68:311`), `SCR-36` (`68:414`), `SCR-37` (`68:483`), `SCR-38` (`68:550`).
- **Nhiệm vụ**:
  1. Xây dựng data model `SavingsGoal` và `SavingsStore.kt` lưu cục bộ.
  2. Tạo màn hình Danh sách mục tiêu (`SavingsGoalsScreen.kt` - `68:311`) với vòng tiến độ dãn cách.
  3. Tạo form Tạo mục tiêu mới (`68:414`), Chi tiết mục tiêu (`68:483`) và Sheet nạp tiền (`68:550`).
  4. Kết nối route điều hướng từ Profile (`Tài khoản`).

### Phase 2: Camera AI & Quét Hóa đơn OCR (Camera AI Scanner — Ưu tiên cao)
- **Các màn hình liên quan**: `SCR-33` (`78:2354`), `SCR-40` (`78:2593`), `SCR-41` (`79:2694`), `SCR-42` (`79:3002`).
- **Nhiệm vụ**:
  1. Tích hợp **CameraX** `PreviewView` cho luồng camera live stream trên `CameraScreen.kt` (`SCR-33`).
  2. Xây dựng màn hình xem lại ảnh & cắt khung hóa đơn (`ReceiptReviewScreen.kt` - `78:2593`).
  3. Tích hợp **Google ML Kit Text Recognition** (On-device OCR) để bóc tách tự động: Số tiền, Ngày tháng, Danh mục dự đoán.
  4. Thiết kế dialog xác nhận kết quả AI (`AIConfirmationDialog.kt` - `79:2694`) tự động điền dữ liệu vào `TransactionFormScreen.kt`.
  5. Xây dựng màn hình Hộp thư hóa đơn (`SnapInboxScreen.kt` - `79:3002`) để lưu danh sách hóa đơn chờ xác nhận.

### Phase 3: Bảo mật & Khóa Ứng dụng (Security & App Lock — HIGH)
- **Các màn hình liên quan**: `SCR-39` (`70:812`).
- **Nhiệm vụ**:
  1. Xây dựng `SecuritySettingsScreen.kt` (`70:812`).
  2. Tích hợp Android **BiometricPrompt API** hỗ trợ mở khóa bằng Vân tay / Khuôn mặt / Mã PIN.

### Phase 4: Cài đặt Thông báo & Nhắc nhở Hàng ngày (MEDIUM)
- **Các màn hình liên quan**: `SCR-34` (`76:1617`).
- **Nhiệm vụ**:
  1. Xây dựng sheet chọn giờ nhắc nhở ghi chép chi tiêu hàng ngày (`76:1617`).
  2. Tích hợp Android **WorkManager** / `AlarmManager` để kích hoạt Notification định kỳ.

### Phase 5: Tích hợp Backend Xác thực Thực tế (MEDIUM)
- **Các màn hình liên quan**: `SCR-05` (`4:81`), `SCR-06` (`49:15`), `SCR-07` (`49:51`).
- **Nhiệm vụ**:
  1. Thay thế `UnconfiguredAuthRepository` bằng Spring Boot REST API client (`Retrofit` / `Ktor`).
  2. Cấu hình SDK Google Sign-In & Facebook Login thực tế.

### Phase 6: Tinh chỉnh UI/UX & Asset Re-export (LOW)
- **Các màn hình liên quan**: `SCR-04` (`48:565`), `SCR-18` (`79:2825`).
- **Nhiệm vụ**:
  1. Re-export file SVG minh họa Cafe (`48:581`) bị rỗng từ Figma.
  2. Thêm dialog ăn mừng thành công (`79:2825`) khi người dùng lưu giao dịch thành công.
