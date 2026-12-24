# SS-06 — Sửa độ chính xác Smart Receipt

**Ngày 12/12/2026, giờ Việt Nam · Workspace `D:\doan2` · Branch `main`, HEAD `6fa0c673`**

## Kết quả

Fixture văn bản dựng lại từ mô tả của chủ dự án cho kết quả **một mặt hàng `Trà Sữa Truyen`, tổng in 27.000 ₫ và tổng chi tiết 27.000 ₫**. Ghi chú chỉ chứa dòng món. Kết quả trước sửa là quan sát do chủ dự án cung cấp trên điện thoại, gồm 6 dòng và tổng chi tiết 112.810 ₫. Kết quả sau sửa đến từ dữ liệu văn bản và AVD QA. Chưa có ảnh gốc hoặc OCR thô từ Vivo để đối chiếu trực tiếp qua ML Kit.

## Nguyên nhân và thay đổi

| Đường xử lý | Trước sửa | Sau sửa |
|---|---|---|
| Nhận dạng vai trò dòng | Hai bộ luật Quick Scan và Smart Receipt xử lý riêng. Smart Receipt có thể dùng số trên dòng mã/giờ làm giá, coi ký hiệu tiền là chữ trong tên, hoặc tạo tên `Sản phẩm dòng N` khi thấy giá mà thiếu tên. | Dùng cùng kết quả phân tích cấu trúc cho Quick Scan, Review và dữ liệu chuyển sang Confirmation. Xét nhãn đầu dòng tiếng Việt, thứ tự và vị trí dòng. Mã hóa đơn, ngày giờ, định danh, thanh toán và footer không đi qua nhánh tạo item. Mặt hàng chỉ được tạo khi có bằng chứng tên cùng giá hoặc cặp dòng hợp lệ. |
| Tổng và đối soát | Dòng tổng, tiền khách đưa và giá đứng riêng có thể bị cộng vào chi tiết. Ghi chú đến từ tập tóm tắt của bộ luật khác. | Tách thành tiền/tạm tính, giảm giá, VAT, tổng thanh toán và thanh toán. Ưu tiên tổng in có nhãn, chấp nhận giá nằm ngay dòng sau nếu dòng đó chỉ có tiền. Hai tổng cùng giá giữ một ứng viên; hai tổng khác nhau đưa ra lựa chọn xác nhận. Hai món khác tên cùng giá vẫn là hai dòng. Ghi chú lấy từ item đã phân tích. |
| Ảnh thông thường | Chọn chế độ Receipt đủ để cho chữ nền qua bộ bóc tách và gợi ý merchant. | Kiểm tra tín hiệu cấu trúc tài liệu trước khi điền trường hóa đơn. Thiếu bằng chứng dẫn tới thông báo, chụp lại, chuyển sang chụp sản phẩm hoặc nhập tay. Hóa đơn có cấu trúc vẫn giữ trường đọc được khi mất dòng hàng hoặc VAT. |
| ML Kit và ảnh | Quick Scan Receipt đưa chuỗi OCR vào parser. | Dùng bounding box hiện có để sắp dòng và ghép cột cùng hàng khi có tọa độ. Đường text-only vẫn hoạt động. Không đổi thuật toán tiền xử lý ảnh, OCR engine, model hay CameraX. |
| Snap Inbox | Tải bản nháp và chạy lại Quick Scan ở hai effect độc lập. Thay đổi danh mục/lịch sử hoặc lần OCR khác có thể ghi đè trạng thái. Chi tiết hóa đơn được ghép khi sang xác nhận, nên lưu Inbox sớm có thể thiếu chi tiết. | Lưu snapshot phân tích, item, đối soát và nguồn trong bản nháp. Chờ tải bản nháp trước khi quyết định quét. Khi mở lại, dùng snapshot đã lưu và giữ chỉnh sửa. Với dữ liệu cũ thiếu snapshot, có thể dựng phần chi tiết từ OCR thô sẵn có, giữ giá trị form đã lưu và cho phép người dùng chọn **Chạy lại Quick Scan** khi muốn phân tích lại. |
| Số tiền chưa xác định | Điều hướng có thể dùng sentinel 0, và một số màn hình có thể hiển thị 0 cho giá chưa biết. | Giữ giá thiếu hoặc đã xóa là `null` với nguồn `UNKNOWN`. Confirmation hiển thị “Chưa xác định” cho ô trống. Không đưa giá thiếu vào bằng chứng giá mua. Mở lại bản nháp chỉ đọc lưu trữ và hiển thị; lưu/POST giao dịch vẫn cần thao tác xác nhận riêng. |

Phân loại cấu trúc và đối soát dùng số tiền từ bằng chứng OCR. Không có quy tắc đặc biệt cho 27.000 ₫. Ca ngày 10/12/2026 có kiểm tra ngày đọc được; chuỗi giờ 18:07 và dạng nhiễu `1.807` được chặn khỏi nhánh giá. Giờ và mã hóa đơn phục vụ phân loại dòng, không tự suy ra giờ giao dịch từ chúng.

## Tệp sửa

| Tệp | Vai trò |
|---|---|
| `ReceiptScanParser.kt`, `SmartReceiptEngine.kt` | Phân loại cấu trúc, bóc tách món và đối soát có provenance. |
| `QuickScanEngine.kt`, `SmartSnapModels.kt` | Thứ tự dòng OCR theo vị trí, cùng một kết quả phân tích xuyên luồng và snapshot lưu cục bộ. |
| `PriceIntelligenceEngine.kt` | Giữ giá trống và nguồn chưa biết khi merge chỉnh sửa. |
| `ReceiptReviewScreen.kt`, `MoneyLensNavHost.kt` | Khôi phục draft và điều hướng cho ảnh chưa nhận diện được. |
| `AiConfirmationScreen.kt`, `SnapInboxScreen.kt` | Giữ trạng thái, nguồn, chỉnh sửa và giá chưa xác định qua xác nhận và Inbox. |
| `SmartReceiptAccuracyTest.kt`, `SnapInboxStoreTest.kt`, `SmartReceiptInboxRestoreUiTest.kt` | Fixture hồi quy, round-trip JSON và instrumentation màn Review mở bản nháp từ lưu trữ. |

Đã đối chiếu `ReceiptParser.kt`, `ImagePreprocessor.kt`, `SnapInboxStore.kt` và [báo cáo preflight](SS-06-physical-device-diagnostic-preflight.md). Schema lưu Inbox cũ vẫn được đọc với trường snapshot tùy chọn.

## Kiểm thử

| Ca bắt buộc | Kết quả trên QA |
|---|---|
| 1. Trà sữa 27.000 ₫, một mặt hàng | PASS · fixture văn bản, kiểm tra cả parser và Quick Scan. |
| 2. Mã 1013003 | PASS · kiểm tra mã liền và dạng OCR tách nhóm. |
| 3. Giờ 18:07 | PASS · cả giờ có dấu hai chấm và dạng OCR giống giá. |
| 4. Thành tiền/tổng/thanh toán lặp | PASS · danh sách một món và tổng chi tiết 27.000 ₫. |
| 5. Hai món cùng giá | PASS · giữ cả hai món. |
| 6. Nhiều sản phẩm | PASS · dòng tách, bố cục nhiều cột và số lượng × đơn giá. |
| 7. Giảm giá và VAT | PASS · kiểm tra VAT đã gồm và VAT cộng thêm. |
| 8. Ảnh thường | PASS ở lớp fixture văn bản · không điền merchant, item, số tiền hay VAT từ chữ nền. ML Kit ảnh ổi chưa chạy lại. |
| 9. Hóa đơn mất dòng | PASS ở lớp fixture văn bản · giữ tổng in hợp lệ, không tự tạo món hay VAT. Chất lượng ảnh thật chưa chạy lại. |
| 10. Khôi phục bản nháp | PASS · đọc lại JSON bằng store mới và mở màn Review trên Android từ bản nháp QA đã lưu. Ảnh test cố ý thiếu, nội dung/phân tích còn nguyên; số tiền đã xóa vẫn null. Thao tác mở không ghi lại JSON hoặc thêm giao dịch. |
| Bổ sung · tổng in mâu thuẫn và bounding box | PASS · cần xác nhận tổng, ghép nhãn và số cùng hàng theo tọa độ fixture. |

**JVM:** 44 PASS, 0 FAIL, 0 SKIP ở 7 lớp, gồm hồi quy Smart Receipt, Quick Scan, Snap Inbox, parser cũ, Advanced Price Memory và Hybrid Recognition. Chạy `:app:testDebugUnitTest` với `-Pmoneylens.isolatedQa=true`. XML nằm trong `app/build/test-results/testDebugUnitTest`.

**Instrumentation:** 2 PASS, 0 FAIL. AVD `MoneyLens_QA_Device`, API 37, phiên tạm `-read-only -no-snapshot`. Hai ca gồm mở lại Review từ Snap Inbox và hiển thị thẻ đối soát. Các ca dùng fixture và không xác minh camera vật lý hay POST backend.

## Phạm vi và giới hạn

- Chủ dự án xác nhận camera trước/sau, chuyển camera, chụp và lưu Snap Inbox đã hoạt động trong phiên thiết bị thật trước sửa. CameraX vẫn ở **1.4.1**.
- Không có ảnh gốc hoặc raw OCR thật được cung cấp, và ADB trong lượt này không thấy Vivo. Mốc 112.810 ₫ là kết quả quan sát trước sửa; không có ảnh trước/sau để đính kèm. Cần chạy lại ảnh thật khi có bằng chứng hợp lệ mới kết luận chất lượng OCR trên Vivo.
- Bộ luật xử lý dòng theo tín hiệu cấu trúc và nhãn. Ảnh quá thiếu cấu trúc hoặc nhãn bị OCR nhận sai có thể cần nhập tay. Bản nháp cũ giữ trường đã lưu cho đến khi người dùng chủ động chạy lại Quick Scan.
- QA backend cổng 8082 không lắng nghe trong lượt kiểm thử. Không gọi Gemini, không bật Billing, không chạy migration hay truy cập production. Không thay đổi dữ liệu giao dịch/ví hiện có hoặc xóa bản nháp người dùng. Không reset, clean, stash, checkout hay commit.

