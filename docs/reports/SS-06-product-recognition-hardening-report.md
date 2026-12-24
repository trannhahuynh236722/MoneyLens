# SS-06 — Product Recognition Hardening

**Ngày 12/12/2026, giờ Việt Nam · D:\doan2 · AVD MoneyLens_QA_Device**

## Nguyên nhân và luồng trước/sau

| Phần | Trước | Sau |
|---|---|---|
| Product Focus | Luồng Review không chạy Detector V2 để chọn vùng chính. OCR đo ưu thế dòng chữ, và vùng chọn không có chữ có thể rơi về OCR toàn khung. Barcode và nhãn ảnh vẫn đọc toàn khung. | Detector V2 đề xuất vùng khi chỉ có một box. Có nhiều box hoặc không có box thì yêu cầu chọn một vùng/chụp gần. OCR, barcode, nhãn ảnh và embedding đọc cùng một crop. Hai mã khác nhau hoặc cụm tín hiệu hóa đơn dẫn tới yêu cầu chọn lại vùng; tín hiệu đó không đi vào Product Identity/Price. |
| Định danh và giá | Chữ nền hoặc giá có thể đi vào parser khác nguồn với vùng người dùng xem. Các từ gần giống trong memory có thể được nâng thành exact match. | Runtime lọc dấu hiệu hóa đơn và chỉ nhận giá quan sát có nhãn/đơn vị tiền rõ, gắn với tên hoặc mã. Lịch sử mua cần khớp tên hoặc barcode; kết quả gần giống trong Product Memory là ứng viên cần xác nhận, đủ quy cách hoặc barcode mới đi theo đường khớp chính xác. Nhãn chung vẫn ở trường riêng. Thiếu giá giữ null. |
| ROI và chỉnh sửa | Chưa có thao tác chọn vùng cho Product Review. | Có hộp kéo khung chọn sản phẩm. Quét lại thay bằng chứng theo vùng mới, giữ trường người dùng đã sửa, và lưu ROI cùng góc xoay trong bản nháp. Ảnh gốc được giữ. |
| Confidence | OCR có tên và giá đủ để Quick Scan báo thành công. | Quick Scan báo mức chưa biết/một phần/nhiều ứng viên/ảnh chưa đủ rõ theo bằng chứng. Hybrid yêu cầu thêm tên gắn với barcode hoặc kết quả Memory phù hợp để báo đủ bằng chứng. Cosine biểu thị độ gần của vector và chỉ cung cấp ứng viên. Gemini không được đề xuất ở luồng Product Focus này. |
| Basket | Header và nút cùng hàng, khiến nhãn nút bị ép hẹp. Nhánh thiếu box có thể tự đọc OCR toàn khung để thêm món. | Nút ở hàng riêng, rộng theo card. Bằng chứng từng món đọc ở crop tương ứng. Full-frame OCR chỉ dùng để xếp hạng box, không dùng làm tên/giá. Thiếu box không tự tạo món, và giá lịch sử không được điền làm đơn giá giỏ. |

Các thay đổi nằm ở `QuickScanEngine.kt`, `ProductRoiEvidence.kt`, `SmartProductFocus.kt`, `SmartSnapModels.kt`, `ProductScanParser.kt`, `HybridRecognitionEngine.kt`, `HybridModels.kt`, `PriceIntelligenceEngine.kt`, `ProductMemoryRepository.kt`, `ProductVisualMemory.kt`, `SmartBasketEngine.kt`, `ReceiptReviewScreen.kt`, `AiConfirmationScreen.kt`, `SnapInboxScreen.kt` và `SmartBasketAndReceiptCards.kt`. Detector V2 được tái sử dụng với cấu hình hiện có. Không thay đổi parser hoặc đối soát Receipt V3.

## Model thực tế và benchmark

Review gọi `QuickScanEngine.runQuickScan`. Trên các lượt AVD có vùng, hàm này báo `moneylens-product-detector-v2-grid20-sparse-v1` và vector `litert-mobilenet_v3_small-float32-v1`, **1.024 chiều**. Basket Review và AI Confirmation cũng khởi tạo mặc định `LiteRtProductImageEmbedder(context)`, tức `mobilenet_v3_small.tflite`. Chỉ lượt benchmark khởi tạo riêng `moneylens_product_encoder_v1.tflite`. Nhánh học vector sau xác nhận dùng ảnh đã chuẩn hóa và ROI, không tự học từ scan.

Hai encoder đã chạy tensor **FLOAT32 [1,224,224,3]**, RGB 0–1, resize bilinear và L2 normalize embedding. Vector so sánh phải khớp account, modelVersion, preprocessingVersion và chiều. Không đổi hoặc xóa vectors đã lưu.

| Real16, 4 gallery / 4 truy vấn cùng SKU / 8 SKU ngoài gallery | MobileNet mặc định | Custom Encoder V1 |
|---|---:|---:|
| Đầu ra FLOAT32 | [1, 1024] | [1, 256] |
| Top-1 | 1/4 | 2/4 |
| Top-3 | 2/4 | 4/4 |
| SKU ngoài gallery có láng giềng nếu luôn ép xếp hạng | 8/8 | 8/8 |
| SKU ngoài gallery bị tự nhận ứng viên là kết quả xác nhận | 0/8 | 0/8 |

Cùng chính sách vùng cho cả hai encoder. Khi detector trả một box, dùng box đó; benchmark vector dùng toàn ảnh nếu thiếu vùng duy nhất. Luồng UI thì yêu cầu chọn vùng trước khi lấy bằng chứng. Với mốc cosine 0,78 từng có ở Basket, không ảnh ngoài gallery nào vượt mốc trong lượt này ở cả hai model. Không dùng Real16 để chọn hoặc đổi ngưỡng. Bốn truy vấn là mẫu nhỏ và kết quả tốt hơn của V1 chưa đủ để đổi mặc định.

## Replay Product trên ảnh thật

| Ảnh | Kết quả chạy luồng Product |
|---|---|
| PM01 Bravo, PM02 Arla, PM03 Oatly | Detector trả lần lượt 4/3/7 box. Không tự chọn một SKU, barcode hoặc giá, và yêu cầu chọn vùng. |
| PM04 Arla | Detector trả một box và chạy MobileNet 1.024 chiều. Chưa đủ bằng chứng định danh hoặc giá. |
| Quả cạnh hóa đơn | Không có box sản phẩm phù hợp. Không dùng hóa đơn để điền tên hoặc giá. |
| Gấu bông | Detector trả một box nhưng OCR không đủ định danh. Không tự điền giá. |
| PM01, vùng chọn tay | ROI `[0.30, 0.14, 0.61, 0.47]`, chạy MobileNet 1.024 chiều trong 592 ms cho toàn lượt. **Chưa đọc được Bravo từ crop thật**, giá để trống và Buddy không báo nhận diện thành công. Đây là giới hạn OCR còn lại, không phải PASS định danh. |

Benchmark vector dùng 16 ảnh Real16 có ground truth. Replay pipeline dùng 6 ảnh thật khác nhau gồm 4 truy vấn Real16 và 2 ảnh đã được phép ở lượt trước, cộng một lượt chọn vùng tay trên PM01. Ca Product cạnh hóa đơn CHIN HOUSE 27.000 ₫ và barcode nằm ngoài vùng được kiểm tra bằng fixture Android cắm detector/OCR/barcode/label ports. Fixture xác minh cả bốn nguồn nhận cùng crop, ROI mới thay kết quả cũ và giá vẫn null. Chưa có ảnh vật lý CHIN HOUSE, ảnh barcode có ground truth riêng hoặc ảnh giỏ nhiều SKU để kết luận độ chính xác các ca đó. Raw OCR, barcode được chấp nhận, ROI, candidate, giá/nguồn, model, latency, kết quả retrieval và assertions lưu cục bộ trong `app/build/ss06-product-private`.

## Kiểm thử và bàn giao

- **JVM** · 48 PASS, 0 FAIL. Bao gồm Product Focus, Quick Scan, Hybrid, memory account isolation, ứng viên gần đúng cần xác nhận và Smart Receipt.
- **Instrumentation** · 5 PASS trên AVD, gồm kiểm tra an toàn crop, benchmark/replay Product, hai ca Basket và replay Receipt. Ma trận nút quét tại 320/360/393/412dp và font scale 1.0/1.3/1.5. Kiểm tra nhãn một dòng, nút bấm được, danh sách và chỉnh số lượng/đơn giá khi giá chưa biết. Replay Receipt V3 PASS cả ba ảnh, giữ nguyên kết quả 3 dòng tin cậy, chưa biết tổng in ở ảnh 1.
- **Ảnh Smart Basket** · [trước](../../app/build/outputs/apk/qa/SS06-product-basket-before.png) và [sau](../../app/build/outputs/apk/qa/SS06-product-basket-after.png), cùng 320dp và font scale 1.5.
- **APK QA** · [MoneyLens-SS06-Product-Hardening-QA-b8ec9595.apk](../../app/build/outputs/apk/qa/MoneyLens-SS06-Product-Hardening-QA-b8ec9595.apk). SHA-256 `b8ec959550a995688de0b691f66a366e3f98b3e152927e9ba0102b95a1ce79f0`; chữ ký APK v2 hợp lệ, package `com.moneylens.app` 1.0, API QA `http://127.0.0.1:8082/`. Bản bàn giao được xuất sau lượt test mục tiêu cuối..

## Giới hạn còn lại

Detector V2 vẫn đề xuất thêm box ở ảnh kệ hàng hoặc box lệch khỏi chủ thể. Luồng chọn vùng giảm nguy cơ tự điền nhầm nhưng chưa giải quyết recall OCR trên nhãn chữ nhỏ hoặc cách điệu. Không suy rộng kết quả sang thiết bị thật hoặc SKU ngoài benchmark. HTTP 503 và Price Memory recovery vẫn ở nhiệm vụ riêng. CameraX giữ 1.4.1; không gọi Gemini, thay model, bật Billing, truy cập production hay thao tác giao dịch/ví.

