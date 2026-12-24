# MoneyLens · SS-06 Gate 4A.2 · Product Parser V2

**V2 là candidate chẩn đoán. V1 vẫn là mặc định.** Gate 4A holdout vẫn BLOCKED.

## Candidate và bằng chứng

- `ProductScanParser.parseLayoutCandidate` gọi parser V2 trên box theo tọa độ pixel của crop. Loại box nằm ngoài crop trước khi phân loại. Hình chữ nhật toàn ảnh chứa nhiều dòng không được dùng làm dòng có vị trí.
- Tách vai trò tên, hãng, biến thể, quy cách, marketing, thành phần/thông tin phụ, hạn dùng, mã vạch, giá và chữ nền. Tên cần cụm từ chỉ loại sản phẩm. Biến thể có thể dùng mẫu ngôn ngữ cho hương/vị hoặc kiểu chế biến. Bảo toàn mặt chữ OCR khi xuất ứng viên. Từ điển hãng chỉ hỗ trợ khớp nguyên dòng.
- Box liên tiếp nằm cùng cột tạo nhóm với giới hạn khoảng hở theo chiều cao dòng. Chữ nằm dưới heading metadata trong cùng cột không tham gia định danh. Trường hợp hai tên có bằng chứng cạnh tranh thì bỏ trống tên và giữ các ứng viên. Hãng có thể đến từ marker nhãn hiệu, ký hiệu thương hiệu, khớp dictionary hoặc một tên riêng duy nhất cùng vùng với tên sản phẩm và quy cách. Ứng viên hãng từ layout luôn cần xác nhận. V2 bỏ fallback lấy ứng viên thứ hai. Tách tên/hãng chung dòng chỉ khi có dấu phân cách rõ và bên tên có bằng chứng ngữ nghĩa. 
- `QuickScanEngine.compareProductLayout` là entry QA opt-in. Cùng một lượt OCR trên crop đã chọn cấp dữ liệu cho cả V1 và V2. Entry bỏ ROI chưa đủ điều kiện hoặc có bằng chứng hóa đơn. V2 không xuất giá, barcode đã xác minh hay trạng thái IDENTIFIED. Entry trả kết quả so sánh riêng, không sửa draft, user edits, Product Memory, Price Observation, consent hoặc routing. OCR màu và enhanced chỉ chạy tuần tự trong phép đối chứng A/B, không bật lượt OCR thứ hai trên đường production.

## So sánh trên AVD

**AVD 2/2 PASS**, gồm A/B trên sáu JPEG đã khóa hash và kiểm tra cắt pixel trước OCR. Trên MoneyLens_QA_Device, chạy màu và enhanced xen thứ tự theo ảnh, cùng ROI tay toàn khung. Detector tự động được bỏ qua trong phép so sánh. Cả hai parser dùng chung một output OCR cho từng nhánh. Exact score giữ nguyên dấu tiếng Việt, bỏ khác biệt hoa/thường và khoảng trắng. Định danh đầy đủ yêu cầu tên, hãng, biến thể và lượng chuẩn hóa đúng.

| Metric | Enhanced V1 | Enhanced V2 | Màu V1 | Màu V2 |
|---|---:|---:|---:|---:|
| Định danh đầy đủ | 0/6 | 2/6 | 0/6 | 5/6 |
| Tên đúng | 1/6 | 4/6 | 2/6 | 5/6 |
| Hãng đúng | 0/6 | 4/6 | 0/6 | 6/6 |
| Biến thể đúng | 2/6 | 3/6 | 2/6 | 6/6 |
| Quy cách và lượng chuẩn hóa đúng | 6/6 | 6/6 | 6/6 | 6/6 |
| Đề xuất sai tên | 5/6 | 1/6 | 4/6 | 1/6 |
| Đề xuất sai hãng | 4/6 | 1/6 | 4/6 | 0/6 |
| Bỏ trống tên | 0/6 | 1/6 | 0/6 | 0/6 |
| Bỏ trống hãng | 2/6 | 1/6 | 2/6 | 0/6 |
| Parser median / p95 ms | 7.01 / 9.20 | 4.50 / 8.32 | 12.16 / 19.80 | 9.31 / 15.89 |

Đề xuất sai là giá trị không null khác ground truth. V2 cả hai nhánh đều **NEEDS_CONFIRMATION 6/6** và không phát hành identity xác nhận. Quy cách in, đơn vị và lượng chuẩn hóa đều đúng 6/6 ở cả bốn cột. Giá chưa biết giữ trống 6/6 mỗi nhánh; V2 không có đầu ra số tiền để được dùng làm bằng chứng tài chính.

**Ca còn lỗi và thoái lui.** QA03 cả hai bitmap đọc `Nước mo`; V2 không tự sửa dấu. Enhanced QA02 giữ `Vườn Mầu` từ OCR. Enhanced QA04 bỏ tên, hãng và biến thể khi không còn bằng chứng vai trò tên từ dòng OCR hỏng; V1 từng đề xuất một tên sai ở ca này. Enhanced QA01 V1 chuẩn hóa được `Ít đường`, V2 giữ nguyên chữ OCR `it đường`, giảm exact score riêng ca đó. Enhanced QA03 chấp nhận ứng viên `Vi gừng` nhưng vẫn sai dấu. Một dòng không có separator hoặc một layout nhiều tên ngang sức có thể cần owner chọn, kể cả nếu tên thật hiện diện trong text.

**Chi phí OCR.** Enhanced median/p95 **340/460 ms**, màu **446/1.409 ms**, mỗi nhánh n=6, p95 nearest-rank. Lượt OCR đầu của tiến trình là QA01 màu, cũng là mẫu 1.409 ms. Parser timing gồm các bước của từng đường QA; chênh lệch không đại diện cho latency Quick Scan end-to-end. Không bật fallback. Quy tắc chỉ thử màu khi V2 enhanced thiếu tên/hãng sẽ thêm một OCR ở QA04 và bỏ sót lỗi đã điền của QA02/QA03. Chạy hai OCR cho mọi ảnh không có cơ sở từ tập này.

[Bảng từng trường](../../qa/ss06-gate3d/gate4a2-field-comparison.csv) · [Kết quả, box và timings](../../qa/ss06-gate3d/gate4a2-layout-comparison.json)

## Dataset và quyết định

Không có ảnh pilot mới trong thư mục tiếp nhận riêng đã ghi trong README. Sáu ảnh tổng hợp và các fixture cạnh tranh ngữ nghĩa ở JVM thuộc REGRESSION/DEVELOPMENT. Không thay đổi split của Real16, ảnh Receipt hoặc holdout. [Pilot intake](../evaluation/real-images/gate4a1-pilot/README.md)

Giữ V1 mặc định. Cần đánh giá mẫu DEVELOPMENT thực tế với bố cục đa dạng, chữ marketing, nhiều panel và ngữ cảnh thiếu để đo tỷ lệ gán nhầm hãng/tên cũng như mức độ từ chối hợp lý. Phép so sánh này không dùng threshold từ holdout và không đánh giá được hiệu quả ngoài corpus đã biết.

## Kiểm thử và tệp

- JVM **35/35 PASS**, gồm sáu ca dành cho candidate layout và các suite Product Focus/Visual Memory, Smart Basket/Receipt, Quick Scan, Hybrid/Fusion và Product Memory. Lượt đầu có một ca package bị tách khỏi tên khi logo/variant xen giữa; sửa nhóm dòng rồi chạy lại PASS.
- Production candidate: `ProductLayoutParser.kt`, `ProductScanParser.kt`, `QuickScanEngine.kt`.
- QA: `ProductLayoutParserTest.kt`, `Gate4a2LayoutCandidateTest.kt` và artifact so sánh Gate 4A.2. Không thay đổi preprocessing Smart Receipt hay các model/lifecycle.
- **0 request Gemini, 0 ảnh gửi Google.** Không kiểm tra quota, khởi tạo one-shot claim, đổi Billing, kết nối production DB hay thay đổi Git index/lịch sử. Chỉ build và cài APK QA nội bộ trên AVD.
