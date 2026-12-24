# MoneyLens · SS-06 Gate 3D · Preflight benchmark Gemini

Ngày 13/12/2026 · Asia/Saigon

**Phase A đã rà soát sáu crop. Phase B BLOCKED.** Cả sáu ảnh đang chờ chủ dự án phê duyệt. Project ID gắn với key, Billing, Free Tier và quota dự án chưa được xác minh. Số ảnh gửi và số lệnh `generateContent` đều bằng **0**. Có một GET metadata chỉ đọc, không chứa ảnh hoặc prompt.

## Ảnh chờ duyệt

- [Contact sheet đánh số](../../qa/ss06-gate3d/contact-sheet.png) hiển thị pixel đã giải mã của JPEG gốc, mỗi crop 640 × 560, không resample.
- [Mở từng JPEG gốc](../../qa/ss06-gate3d/review.html) và [bảng kiểm ảnh, SHA-256, ground truth và đề xuất quyền gửi](../../qa/ss06-gate3d/image-review.csv).
- [Manifest gốc](../evaluation/gate3c-qa-products/manifest.json) giữ nguyên, SHA-256 `5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712`.

Kiểm tra SHA-256 trên bytes JPEG cho kết quả **6/6 khớp manifest**. Đây là toàn bộ bytes dự kiến gửi nếu từng hash được duyệt. Mọi thao tác crop hoặc mã hóa lại đều yêu cầu kiểm tra hash mới. JPEG đều là RGB, chỉ có marker APP0/JFIF và không phát hiện EXIF, GPS, ICC, XMP hoặc comment. Rà soát trực quan từng crop xác nhận mỗi ảnh có một nhãn sản phẩm tổng hợp, không có người, thông tin cá nhân, hóa đơn, dữ liệu tài khoản hoặc giá bán. Manifest ghi nguồn là đồ họa tổng hợp gốc cho MoneyLens. Đề xuất cả sáu làm ứng viên đánh giá, giữ `PENDING_OWNER_APPROVAL`.

| ID | Tên | Hãng | Biến thể | Quy cách in | Quy cách quy đổi |
|---|---|---|---|---|---|
| QA01 | Trà sen | Vườn Mẫu | Ít đường | 330 ml | 330 mL |
| QA02 | Trà sen | Vườn Mẫu | Không đường | 330 ml | 330 mL |
| QA03 | Nước mơ | Bếp Mẫu | Vị gừng | 25 cl | 250 mL |
| QA04 | Sữa đậu nành | Hạt Mẫu | Nguyên vị | 2.5 dl | 250 mL |
| QA05 | Cà phê rang | Đồi Mẫu | Rang đậm | 0.25 kg | 250 g |
| QA06 | Bánh gạo | Gạo Mẫu | Vị mè | 90 g | 90 g |

Ground truth giá quan sát là `null` cho cả sáu. Category “Ăn uống” là tham chiếu QA từ loại sản phẩm, không phải văn bản trên nhãn. Confidence không có ground truth. Bộ này có chữ tổng hợp tiếng Việt và biến thể gần nhau, không đại diện cho ảnh bao bì chụp tại cửa hàng. QA01 mới là ứng viên reference, chưa có gallery độc lập hợp lệ để chấm pipeline Product Memory. Cả sáu crop đều thiếu mẫu in trực tiếp đơn vị L.

## Kiểm tra Gemini hiện hành

| Hạng mục | Bằng chứng |
|---|---|
| Key DPAPI hiện có | Tệp có mặt và giải mã được dưới tài khoản Windows hiện tại. Không ghi hoặc hiển thị plaintext. |
| Model | Một GET có xác thực trả HTTP 200 cho `models/gemini-3.5-flash-lite`. Metadata khai báo `generateContent` và thinking. GET này xác minh truy cập metadata, không xác minh quyền inference hoặc quota. |
| Project ID | Chưa xác minh được dự án gắn với key. gcloud không có credential đang hoạt động. Phiên computer-use không khởi tạo được để đọc màn hình AI Studio. |
| Billing disabled và Free Tier | Chưa xác minh trên đúng dự án. **BLOCKED**. |
| RPM / TPM / RPD và số lượt còn lại | Chưa xác minh trên đúng dự án. Không lấy giá trị lịch sử SS-03 làm bằng chứng. |

Tài liệu công khai liệt kê Flash-Lite với Standard Free Tier cho input/output. Hạn mức đang hoạt động phụ thuộc dự án và cần đọc ở AI Studio. Điều khoản Unpaid Services cho phép Google sử dụng nội dung và có thể có người xem xét, đồng thời yêu cầu tránh gửi dữ liệu nhạy cảm, bí mật hoặc cá nhân. Phê duyệt crop của chủ dự án không thay thế các điều khoản này. [Metadata Models](https://ai.google.dev/api/models) · [Flash-Lite](https://aistudio.google.com/docs/models/gemini-3.5-flash-lite) · [Giá](https://ai.google.dev/gemini-api/docs/pricing#gemini-3.5-flash-lite) · [Quota](https://ai.google.dev/gemini-api/docs/rate-limits) · [Điều khoản](https://ai.google.dev/gemini-api/terms)

## Mock AVD

**3/3 PASS** trong `Gate3dHybridPreflightTest` trên `emulator-5554`. Mock Retrofit chủ động chặn phản hồi khi dispatch đang chờ.

- Hủy coroutine khi POST mock đang chờ, giữ đúng 1 lần gọi đã bắt đầu.
- Đổi tài khoản trong lúc POST mock đang chờ, nhận `SessionChanged` và giữ đúng 1 lần gọi.
- Dùng hai ROI được mã hóa trên AVD. Khi request crop cũ đang chờ, hash consent cũ bị từ chối cho crop mới tại thiết bị. Không có POST mock lần hai.

Đây là instrumentation ở lớp repository và chuẩn bị crop, không phải thao tác tay trên modal Review. Không khởi động backend hoặc MariaDB cho bộ mock này.

## Rà soát runner trước Phase B

Runner kế thừa Gateway, consent hash, credit, quota guard và validator. Bản hiện tại vẫn mang hợp đồng phê duyệt Gate 3C, giới hạn tối đa 8 và lặp trên danh sách hash đã duyệt. Gate 3D yêu cầu lựa chọn theo Smart Router, giới hạn 6 với bộ đếm ghi bền trước dispatch và dừng ngay khi 429/503/timeout hoặc điều kiện Billing/quota không còn xác minh. Ngoài ra, runner cũ có chỗ ghi output vào đường dẫn Real16 sau truy vấn SQL. Cần tách đường dẫn Gate 3D và ghi phản hồi gốc trước hậu kiểm SQL. Các điểm này chưa được nghiệm thu để chạy Phase B. Runner thật không được khởi động trong Phase A.

Dừng tại cổng duyệt ảnh. Điều kiện mở Phase B gồm duyệt đúng từng hash và trần request, xác minh đúng Project ID/Billing/Free Tier/RPM/TPM/RPD, và xác minh cơ chế chặn gửi lại qua lần chạy/container. Chưa có báo cáo benchmark, comparison score, token inference hoặc kết quả Gemini.
