# SS-06 Gate 4A.3-P.4A.1 · Bàn giao duyệt ảnh cho owner

**OWNER_DATASET_REVIEW_READY**

Đã tìm thấy 17 ảnh gốc đại diện cho 17 mã capture cũ. Mỗi ảnh được đối chiếu với SHA-256 của hồ sơ intake và chọn từ thư mục originals. Các bản normalized, thumbnail và bản sao cùng byte chỉ dùng để đối chiếu lineage. 17/17 capture vẫn cần owner xác nhận lineage và lịch sử sử dụng trước khi xét holdout. Tám ảnh có thêm cờ rà soát nhóm sản phẩm hoặc góc chụp liên quan từ quan sát trực quan.

- **Nhãn đề xuất.** 15 ảnh có brand và tên tạm phù hợp để owner rà trong development. Một ảnh Pepsi đọc được nhãn nhưng có hình thức packshot trên nền trắng nên cần xác minh lại nguồn camera. Một ảnh chỉ lộ mặt bên hộp và chưa đủ căn cứ ghi brand hoặc tên. SKU, biến thể, dung lượng và barcode chưa đọc chắc được giữ ở trạng thái UNKNOWN hoặc REVIEW_REQUIRED.
- **Quyền riêng tư.** 16 ảnh có bàn tay hoặc bối cảnh cửa hàng, trong đó một ảnh cũng lộ một phần cơ thể. Chưa đánh dấu ảnh nào vi phạm hoặc đã được duyệt. Cả 17 ảnh đều cần owner xác nhận quyền sử dụng và privacy.
- **Mẫu smoke.** Đề cử theo thứ tự Tropicana Pressed Apple 1 L (img_9b10fcb04146), Alpro Soya Original (img_e414129c8ac5) và Arla Yoghurt Naturell 1000 g (img_c0351c6b3863). Tropicana có nhãn rõ, gần chính diện và nổi bật hơn các nhãn nền. Alpro và Arla là lựa chọn dự phòng. Cả ba đều cần duyệt ảnh có bàn tay và kệ hàng trong khung.
- **Mở bộ duyệt.** D:/MoneyLens-Pilot-Private/gate4a3p4a/owner-review/index.html. Bấm ảnh thu nhỏ để xem bản gốc. Xác nhận quyền QA cục bộ, privacy, nhãn, exposure, lineage, phân loại, pipeline và điều kiện độc lập. Xuất owner-dataset-review.json để giữ kết quả dưới dạng bản review riêng. Tệp xuất có mã lần xuất và SHA-256 hiển thị nếu trình duyệt hỗ trợ Web Crypto cục bộ.
- **Tính khoảng thiếu.** Công cụ cập nhật số mẫu còn thiếu từ mục tiêu 32 Quick Scan, 6 Basket và 4 negative khi owner thay đổi quyết định. Số hiện tại là 0 ảnh đủ điều kiện. Mẫu dành cho smoke hoặc đã chạy smoke bị loại khỏi holdout của đợt này. Chưa cần tìm hoặc chụp thêm ảnh trước khi duyệt bộ hiện có.
- **Kiểm chứng.** Kiểm tra Node cục bộ đã xác minh 17 hash ảnh gốc, thumbnail, các trạng thái mặc định, xuất và nhập JSON, phép tính khoảng thiếu và loại mẫu smoke. Kiểm tra dùng mô phỏng DOM, chưa chạy giao diện bằng trình duyệt. Thuật toán V1/V2/P3, runtime source, snapshot P.4A, dữ liệu khóa trước đó và HEAD/index khớp bước đối chiếu.
- **Phạm vi.** Chưa có phê duyệt mẫu hay holdout. Không chạy parser, OCR, thiết bị hoặc Gradle. Không gọi provider, truy cập dữ liệu giao dịch, thay đổi ảnh gốc hay Git index.
