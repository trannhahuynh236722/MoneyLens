# SS-06 — Smart Receipt Real-World Hardening V2

**Ngày 12/12/2026, giờ Việt Nam · D:\doan2 · main / 6fa0c67**

**Kết quả:** hồi quy parser và UI trên QA. **Chưa nghiệm thu OCR ảnh thật.** ADB trước khi sửa không thấy Vivo. Sau đó chỉ dùng AVD QA tạm. Không đọc dữ liệu riêng tư trên điện thoại. APK V1 trong workspace có SHA-256 `0648f2f343e96757fdc7f6c7fde82d2771695487af7880756f498419b0e8f2f4`, khớp tên artifact. Chưa xác minh được APK thực sự đã cài trên Vivo.

## Bằng chứng trước/sau

| Ca | Trước, do chủ dự án quan sát | Sau, fixture dựng lại |
|---|---|---|
| Hóa đơn trà sữa hồi quy V1 | 112.810 ₫ tổng chi tiết từ 6 dòng, số tiền in 27.000 ₫ | Một món 27.000 ₫, tổng chi tiết và tổng in đều 27.000 ₫. Mã, giờ và thanh toán không là item. |
| Lần phân tích 1 | Merchant CHIN HOUSE. Tổng chi tiết 127.000 ₫ | Fixture dòng thanh toán bị nhiễu tạo điều kiện lọt 100.000 ₫ qua luật cũ. V2 giữ tổng in 27.000 ₫ và chi tiết 27.000 ₫, loại dòng thanh toán. Chưa biết dòng nào trong ảnh thật gây ra 127.000 ₫. |
| Lần phân tích 2 | Tổng chi tiết 31.507 ₫. Giờ 1.807 ₫ và dòng nhiễu 2.700 ₫ bị tính là giá | Biến thể nhãn giờ bị chặn khỏi cả tổng món lẫn dòng tiền chờ xác minh. Dòng nhiễu 2.700 ₫ tách vào **Cần xác minh**, chi tiết tin cậy 27.000 ₫ và tổng in 27.000 ₫. |
| Buddy | Báo nhận diện thành công ngay cả khi tổng chi tiết khác tổng in | Fixture lệch 300 ₫ hiển thị **Tổng tiền không khớp**, dù tổng in vẫn được giữ. Chỉ đọc được tổng hiển thị trạng thái riêng. |
| Ảnh phi hóa đơn | Chủ dự án đánh dấu FAIL | Text fixture trái cây, bao bì, nhãn giá, bảng giá và nội dung bàn làm việc không tự điền trường hóa đơn. Chưa chạy lại các ảnh thật. |
| Xác nhận HTTP 503 | Ghi nhận từ điện thoại | Ngoài parser. Đường xử lý 503 của app có giữ bản nháp, backend cũng có nhiều nguồn trả 503. Host không có listener QA 8082 khi kiểm tra. Chưa có response body hoặc server log để xác định nguồn của 503 đã quan sát. |

Các dòng fixture là giả lập theo triệu chứng và dùng để hồi quy, không phải raw OCR của hai lần phân tích trên điện thoại.

## Nguyên nhân trong mã và phần sửa

- **Phân tích tài liệu.** Luật V1 dựa vào nhãn chính xác, sau đó cho nhiều dòng có chữ cùng số cuối dòng đi vào danh sách món. V2 chuẩn hóa dấu/ký tự OCR **ở nhãn**, giữ token tiền nguyên gốc, phân biệt vùng đầu, bảng món và tổng kết. Dòng tổng/thanh toán, giờ và mã không tham gia tạo item. Ánh xạ ký tự có giới hạn và chỉ áp dụng cho nhãn đã biết. Receipt header hoặc các tín hiệu cấu trúc độc lập phải hỗ trợ kết luận tài liệu. Nhãn giá và bao bì không đủ để điền merchant, item, tổng hoặc VAT. Đường nhập tay và chụp sản phẩm hiện có được giữ.
- **Bố cục và đối soát.** Quick Scan giữ thứ tự và ghép mảnh OCR có bounding box cùng hàng. Parser dùng thứ tự, tiêu đề cột và cụm số lượng/đơn giá/thành tiền có hình dạng rõ. Dòng không có tên, không đủ chứng cứ cột hoặc số học không khớp đi vào danh sách chờ xác minh. Tổng chi tiết tin cậy, tiền của dòng chưa xác minh, tổng in, giảm giá, VAT và tiền người dùng xác nhận được giữ riêng. Sai lệch dù nhỏ vẫn hiện mức chênh lệch. Review cho sửa hoặc bỏ từng dòng; không điều chỉnh giá tự động, không gộp món cùng giá, không ép tổng.
- **Confidence và bản nháp.** Trạng thái từng tài liệu thay cho việc suy thành công từ một tổng in. Buddy và Review hiển thị được tổng đã đọc, nhận diện một phần, chi tiết cần kiểm tra, không khớp, chưa nhận diện hoặc đã đối soát khớp. Snapshot giữ kết quả và dòng người dùng sửa. Khi người dùng chạy lại Quick Scan, phần sửa được giữ riêng khỏi lần đọc lại tổng. Dòng chưa xác minh không vào danh sách item giao dịch cho tới khi người dùng nhập và chấp nhận dòng.
- **Chất lượng ảnh.** Đã đọc `ImagePreprocessor.kt` và điểm gọi. Pipeline đang đánh giá blur/phơi sáng trước OCR, hiệu chỉnh EXIF, xoay và xử lý tương phản trên bản sao. Không có ảnh gốc để đo ROI, crop, deskew hay tương phản trước/sau, nên giữ tiền xử lý và ảnh gốc. Không thêm model hoặc đổi CameraX.

## Tệp thay đổi

- `ReceiptScanParser.kt`, `SmartReceiptEngine.kt`, `QuickScanEngine.kt`
- `HybridRecognitionEngine.kt`, `PriceIntelligenceEngine.kt`
- `ReceiptReviewScreen.kt`, `SmartBasketAndReceiptCards.kt`, `BuddyStatusCard.kt`, `AiConfirmationScreen.kt`
- `ReceiptRealWorldHardeningTest.kt`, `SmartReceiptReviewHardeningUiTest.kt`

`SmartSnapModels.kt` được audit. Kết quả bổ sung nằm trong `SmartReceiptResult` đã được nhúng trong draft; trường mới cho phép đọc draft trước V2.

## Kiểm thử và APK

- **JVM:** 37 PASS, 0 FAIL, 0 SKIP. Chạy có chọn lọc Smart Receipt V2, Accuracy V1, Smart Basket & Receipt, Quick Scan và Snap Inbox. Bao phủ số tiền 112.810 / 127.000 / 31.507, OCR nhiễu, mã/giờ, một và nhiều món, hai món cùng giá, giảm giá/VAT, ảnh thường, sai lệch, mở lại và merge chỉnh sửa.
- **Instrumentation:** 3 PASS, 0 FAIL. AVD QA API 37, snapshot chỉ đọc. Dùng fixture để kiểm tra Buddy, bỏ dòng cần xác minh, thẻ đối soát và khôi phục bản nháp. Không có phép đo ML Kit trên ảnh gốc.
- **APK:** [MoneyLens-SS06-SmartReceipt-V2-QA-15389437.apk](../../app/build/outputs/apk/qa/MoneyLens-SS06-SmartReceipt-V2-QA-15389437.apk). SHA-256 `153894374aef242c11294def13a4f17cd13c324cd9b3781052016506a0afe1e2`. Package `com.moneylens.app`, signature APK v2 Android Debug hợp lệ, endpoint `http://127.0.0.1:8082/`, CameraX **1.4.1**.

## Giới hạn và ca tiếp theo

Chưa có ảnh gốc hoặc hai bản raw OCR đúng draft QA, nên không kết luận nguyên nhân OCR vật lý chính xác, độ cải thiện khi crop, hay trạng thái các ảnh thật sau sửa. Luật bố cục vẫn phụ thuộc vào chất lượng tọa độ và bằng chứng cấu trúc. Hóa đơn mất toàn bộ nhãn hoặc bảng không đủ bằng chứng có thể phải nhập tay, còn văn bản phi hóa đơn mô phỏng đúng cấu trúc có thể cần kiểm tra thêm. Bản nháp cũ giữ dữ liệu đã lưu; có thể chủ động **Chạy lại Quick Scan** để lấy kết quả V2. Cần replay đúng ảnh trà sữa và ảnh phi hóa đơn trên Vivo với APK được xác minh, đối chiếu OCR thô, số dòng, tổng in, tổng chi tiết và trạng thái Buddy. Điều tra 503 riêng trên QA bằng HTTP response và server log có mã lỗi.

Không cài trên thiết bị thật, không gọi Gemini, không bật Billing/Smart Snap production, không ghi giao dịch hoặc ví, không sửa/xóa dữ liệu người dùng, không chạy migration hay thao tác Git phá hủy.

