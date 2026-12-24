# VISION-03.5A · Bàn giao Owner

**`VISION_03_5A_PARTIAL`** · Dispatch: **`NOT_AUTHORIZED`** · 16/12/2026

- **Tổng kết chuẩn bị offline**: Đã kiểm kê **147** ảnh (`78` SHA-256) từ P.4A, tuyển chọn **14/20** ảnh thực tế (`FOOD 4/4`, `BEVERAGE 4/4`, `PERSONAL 2/3`, `HOUSEHOLD 1/3`, `ELECTRONICS 0/2`, `CHALLENGE 2/2`, `UNKNOWN 1/2`), tạo ground truth độc lập, sanitize sạch EXIF (`0` tag) và kiểm tra offline backend (**25/25 PASS**).
- **Phần còn thiếu để đạt 20/20**:
  1. Bổ sung **6 ảnh thật** do owner tự chụp: `1 PERSONAL` (khác Clear), `2 HOUSEHOLD` (khác Sunlight), `2 ELECTRONICS`, `1 UNKNOWN` (vật thể không phải sản phẩm chi tiêu, không dính PII/QR/giấy tờ).
  2. Owner mở [`benchmark-owner-review.html`](file:///D:/doan2/qa/vision-03.5A/benchmark-owner-review.html) (và [`benchmark-preview.png`](file:///D:/doan2/qa/vision-03.5A/benchmark-preview.png)) để duyệt quyền sử dụng & privacy (đặc biệt lưu ý `RW-FOOD-04` và `RW-UNK-01` có bàn tay/kệ hàng từ `GroceryStoreDataset`).
- **Đề xuất VISION-03.5B (chưa kích hoạt)**: Batch 1 gồm **5** ảnh pilot (`RW-FOOD-01`, `RW-BEV-01`, `RW-PER-01`, `RW-HOU-01`, `RW-CHL-01`), Batch 2 tối đa **15** ảnh còn lại chỉ chạy sau khi owner duyệt riêng.
- **An toàn**: `0` Gemini requests, `0` cloud uploads, Billing OFF, Production `DISABLED`, `0` giao dịch thật, Git `HEAD` & staged diff giữ nguyên.

> Đã dừng tại VISION-03.5A; chưa triển khai VISION-03.5B hoặc VISION-04.
