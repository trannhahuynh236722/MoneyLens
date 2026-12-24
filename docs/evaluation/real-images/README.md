# Hướng dẫn Tiếp nhận Ảnh Sản phẩm Thật — MoneyLens SS-03 V2.3 & SS-04

Thư mục này dùng để tiếp nhận và chuẩn hóa **ảnh chụp sản phẩm bán lẻ thật** phục vụ đánh giá **SS-03 V2.3** (chất lượng Hybrid AI & lựa chọn model) và chuẩn bị nền tảng dữ liệu **SS-04**.

---

## 1. Cấu trúc thư mục

- **`incoming/`**: Nơi chủ dự án chép trực tiếp ảnh gốc từ điện thoại vào (JPG/JPEG/PNG/WEBP). **Không cần đổi tên từng ảnh thủ công.**
- **`memory-reference/`**: **4 ảnh tham chiếu** dùng để khởi tạo *Product Memory* (tách riêng khỏi tập ảnh kiểm thử).
- **`known-test/`**: **4 ảnh chụp lại** (góc khác / ánh sáng khác) của 4 sản phẩm đã có trong `memory-reference/` để kiểm tra khả năng nhận diện lặp lại & tránh gọi Cloud.
- **`unseen-test/`**: **8 ảnh sản phẩm mới hoặc khó nhận diện** (khác thương hiệu, khác dung tích/hương vị cùng thương hiệu, góc nghiêng, barcode mờ/không đọc được, hoặc sản phẩm thiếu bằng chứng).

*(Thư mục `originals/`, `normalized/`, `thumbnails/` được công cụ tự động tạo khi chạy intake.)*

---

## 2. Quy tắc An toàn & Quyền riêng tư (Bắt buộc)

**Tuyệt đối KHÔNG đưa vào `incoming/`:**
- Hóa đơn tài chính, biên lai thanh toán, sao kê ngân hàng.
- Thẻ ngân hàng, CCCD/CMND, mã VietQR cá nhân, số điện thoại, địa chỉ nhà, biển số xe.
- Ảnh tải từ mạng không rõ quyền sử dụng hoặc ảnh dựng chữ/AI-generated.

Ảnh trong `incoming/` **không bao giờ tự động được gửi lên Google Gemini**. Chỉ những ảnh đã qua kiểm tra loại EXIF/GPS, xác minh nhãn và có SHA-256 nằm trong `approvedHashes` của `ss03-v2-3-ground-truth-manifest.json` mới được phép chạy benchmark.

---

## 3. Gợi ý 12+4 ảnh cần chuẩn bị (Tổng 16 ảnh hoặc tối thiểu 12 ảnh kiểm thử)

Ưu tiên sản phẩm bán lẻ Việt Nam: **Sữa Vinamilk, Sữa TH true MILK, Mì Hảo Hảo, Mì Omachi, Coca-Cola, Pepsi, Oreo, Oishi, Chin-su, sản phẩm gia dụng**.

Cần bao phủ đủ các tình huống:
1. Bao bì rõ nét.
2. Bao bì khó đọc / chữ nhỏ / phản sáng nhẹ.
3. Cùng thương hiệu khác dung tích (ví dụ: `180ml` vs `1L`, `80g` vs `117g`).
4. Cùng thương hiệu khác hương vị (ví dụ: `Ít đường` vs `Không đường`).
5. Góc chụp khác nhau (thẳng vs nghiêng/một phần).
6. Mã vạch rõ vs mã vạch không đọc được.
7. Sản phẩm có bằng chứng chưa đầy đủ (để kiểm tra *unknown rejection*).

---

## 4. Quy trình 3 bước cho Chủ dự án

1. **Chép ảnh từ điện thoại vào `docs/evaluation/real-images/incoming/`** (giữ nguyên tên gốc từ camera như `IMG_20261206_...jpg`).
2. **Chạy công cụ tiếp nhận tự động** (từ thư mục `D:\doan2`):
   ```powershell
   python ml/scripts/intake_real_images.py
   ```
   Công cụ sẽ tự động:
   - Đọc EXIF orientation, xoay ảnh đúng chiều, **xóa toàn bộ EXIF/GPS/metadata**.
   - Tạo ảnh chuẩn hóa (không đổi tên làm lộ đáp án), tính **SHA-256**, phát hiện ảnh trùng, tạo thumbnail review.
   - Sinh/cập nhật file nhãn nháp `docs/evaluation/real-images/labels-draft.csv` với trạng thái `NEEDS_LABEL_REVIEW`.
3. **Điền/xác nhận nhãn thực tế độc lập** trong `labels-draft.csv` (`product_name`, `brand`, `variant`, `package_size`, `package_unit`, `barcode`, `category`, `group`: `memory_reference` / `known_test` / `unseen_test`, `image_difficulty`, `privacy_approved`: `true`) rồi chạy lại với `--apply-labels` để cập nhật `ss03-v2-3-ground-truth-manifest.json` và phân chia vào đúng thư mục.
