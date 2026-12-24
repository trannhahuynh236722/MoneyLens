# SS-06 — Smart Receipt V3 và hồi quy ảnh thật trên máy ảo

**Ngày 12/12/2026, giờ Việt Nam · D:\doan2 · MoneyLens_QA_Device / API 37**

Đọc ba báo cáo [replay máy ảo](SS-06-smart-receipt-avd-photo-replay.md), [Hardening V2](SS-06-smart-receipt-real-world-hardening-v2.md) và [Accuracy Fix](SS-06-smart-receipt-accuracy-fix-report.md). Phạm vi nghiệm thu là ba ảnh đính kèm đã dùng để phân tích lỗi, cùng bộ hồi quy có chọn lọc. Chưa nghiệm thu trên Vivo.

## Kết quả trên ảnh thật

| Ca | V2, mốc replay trước | V3 trên cùng PNG | Kết luận |
|---|---|---|---|
| 1. Bách Hóa Xanh, ảnh cắt mất cuối phiếu | 38 dòng, UNRECOGNIZED, 3.036 ms | 38 dòng, `INCOMPLETE`. Giữ merchant Bách Hóa Xanh và ba dòng 93.002 ₫, 234.630 ₫, 74.222 ₫, tổng chi tiết 401.854 ₫. Có 10 dòng cần xác minh. Tổng in, số tiền gợi ý và VAT để trống. 4.045 ms. | PASS một phần theo tiêu chí ảnh cắt |
| 2. Quả cạnh hóa đơn nhỏ | 13 dòng, UNRECOGNIZED, 2.361 ms | 13 dòng, `POSSIBLE`. Có hướng dẫn chụp gần hơn. Merchant, mặt hàng và tổng để trống. 2.590 ms. | PASS tiêu chí hướng dẫn chụp gần hơn |
| 3. Gấu bông | 0 dòng, UNRECOGNIZED, 102 ms | 0 dòng, `UNRECOGNIZED`, merchant, mặt hàng, tổng và VAT để trống. 112 ms. | PASS đối chứng phi hóa đơn |

Ground truth được giữ cố định. Ảnh 1 có hóa đơn nhưng không có tổng in trong phần nhìn thấy. Ảnh 2 là cảnh hỗn hợp có hóa đơn nhỏ và cần hướng dẫn chụp gần hơn nếu không đủ bằng chứng. Ảnh 3 không có hóa đơn. Hai ảnh đầu không phải ảnh trà sữa 27.000 ₫ hoặc đĩa ổi của ca lỗi ban đầu.

**SHA-256 của đầu vào**, được assertion trên thiết bị kiểm tra:

- Ảnh 1 `b5665dd27cd424d1309666bb9f8e4298124bdf276c746dfd302253849b85728a`
- Ảnh 2 `86e9bcf27ea06f8e6ceb503aea7cb35827fe4446b9dd644bc119df2140235c63`
- Ảnh 3 `80488d2120d43fd1917411830b613dacf7c5c3d3a7377fd1f12c394a19ba23e0`

## Nguyên nhân và thử nghiệm ROI

- **Ảnh 1:** ML Kit V2 đọc được tiêu đề phiếu và bảng giá. Bộ nhãn cũ thiếu `PHIẾU THANH TOÁN` và cần thêm tín hiệu tổng kết khi không nhận ra tiêu đề. Một số mảnh số lượng, đơn giá và thành tiền được OCR thành các box riêng. Replay đầu V3 còn bỏ toàn bộ món vì website ở đầu hóa đơn kích hoạt điều kiện kết thúc bảng. Bản cuối chỉ áp dụng điều kiện chân trang sau vùng đầu và sau khi có bằng chứng dòng hàng. Một chuỗi OCR giống khối lượng `7009` cũng được chặn khỏi giá khi ngay sau nó là dòng cột tiền. Quy tắc dòng V3 đọc được cụm số có đủ bằng chứng ở dòng kế tiếp tên món; các cụm không đủ chứng cứ vẫn cần kiểm tra.
- **Ảnh 2:** Bitmap gốc và bitmap OCR đều **387 × 516**. OCR V2 có 14 box ghép thành 13 dòng, tập trung quanh x=183–306. Box tiêu đề chỉ cao khoảng 11 px và mất ký tự. Cả vùng OCR và kích thước chữ là yếu tố cần xét; phép đo này không cho thấy mất độ phân giải vì resize. Tiêu đề bị biến dạng và các đoạn tiền rời không đủ xác thực trường tài chính. V3 dùng chúng như dấu hiệu để hướng dẫn chụp gần hơn.
- **Crop QA ảnh 2:** ROI chuẩn hóa `[0.46, 0.14, 0.86, 0.84]` được chọn từ vùng phiếu nhìn thấy và cụm box V2. Cắt lossless trên bản sao, giữ nguyên SHA-256 ảnh gốc. Crop **155 × 361**, vẫn 13 dòng; trạng thái `UNRECOGNIZED`, không có dữ liệu được tự điền, tổng thời gian 2.280 ms. Crop này không cải thiện nhận diện so với toàn khung. ROI này dùng trong phép thử QA. Luồng sản phẩm không dùng tọa độ cố định hoặc Product Detector để cắt hóa đơn.

Latency trong bảng là một lượt Quick Scan gồm tiền xử lý và ML Kit. Mốc V2 lịch sử và lượt V3 có mức tải máy ảo khác nhau. Lượt thu lại box V2 dùng để chẩn đoán bố cục; không dùng các số đo khác lượt để tuyên bố tăng hoặc giảm hiệu năng.

## Tệp và hành vi đã sửa

- `ReceiptScanParser.kt`: bốn trạng thái tài liệu, bổ sung nhãn phiếu, nhận nhiễu có giới hạn và yêu cầu tín hiệu độc lập trước khi điền trường.
- `SmartReceiptEngine.kt`: nhận cụm số lượng và hai cột giá ở dòng kế tên món, giữ dòng chưa xác minh riêng, không dùng tổng chi tiết làm tổng in khi ảnh thiếu cuối.
- `QuickScanEngine.kt`: truyền bằng chứng và hướng dẫn chụp gần hơn khi chỉ có khả năng là hóa đơn.
- `ReceiptReviewScreen.kt`, `BuddyStatusCard.kt`, `AiConfirmationScreen.kt`, `SmartBasketAndReceiptCards.kt`: trạng thái tài liệu và đối soát riêng, có cảnh báo thiếu thông tin và đường nhập tay/chụp lại. Không đổi mascot.
- `ReceiptPartialDocumentTest.kt`, `SmartReceiptPhotoReplayTest.kt`: kiểm tra nhận diện thiếu phần cuối, khóa SHA, đo kích thước và thời gian, lưu raw OCR/box cục bộ, thử ROI, assertion từng ảnh và tạo ảnh Review.

## Kiểm thử, ảnh Review và APK

- **JVM targeted:** 41 PASS, 0 FAIL, 0 SKIP. Gồm hồi quy 27.000 ₫, các lỗi cộng nhầm đã ghi nhận, nhiều món, cùng giá, VAT, giảm giá, Quick Scan và Snap Inbox.
- **Instrumentation:** 3 PASS, gồm replay có 3 assertion theo ảnh, UI đối soát và mở lại Snap Inbox. Kết quả từng ảnh lấy từ assertion về document class, tổng in, item và trường không được tự điền, không suy từ số lượt runner.
- **Screenshot:** [Review của ảnh 1](../../app/build/outputs/apk/qa/SS06-V3-review-photo-1.png). Ảnh chỉ chụp các thành phần Review về trạng thái và đối soát, không hiển thị hóa đơn gốc hoặc raw OCR.
- **Bằng chứng riêng:** raw OCR, bounding boxes, hash, kích thước ảnh, ROI, kết quả parser và latency lưu cục bộ trong `app/build/ss06-v3-private`, ngoài Git. Báo cáo không sao chép tên nhân viên, mã chứng từ hoặc địa chỉ.
- **APK QA:** [MoneyLens-SS06-SmartReceipt-V3-QA-d72d8890.apk](../../app/build/outputs/apk/qa/MoneyLens-SS06-SmartReceipt-V3-QA-d72d8890.apk). SHA-256 `d72d88909f3716dfb73c4d3c8c7f77fae5f1f9228ad9b9522ab36a1456e64acf`. Package `com.moneylens.app` 1.0, chữ ký APK v2 hợp lệ, endpoint `http://127.0.0.1:8082/`, CameraX 1.4.1. Chỉ đóng gói bản bàn giao sau khi tất cả kiểm tra mục tiêu đạt..

## Giới hạn

Không có ảnh holdout có ground truth mới. Kết quả ba ảnh không đại diện cho accuracy tổng quát. Dòng hàng thiếu số lượng hoặc OCR không khớp số học vẫn cần xác minh. Chưa kiểm tra camera Vivo hoặc HTTP 503; backend QA, production, model, CameraX, Billing và dữ liệu tài chính giữ nguyên. Không gọi Gemini trong các phép thử.

