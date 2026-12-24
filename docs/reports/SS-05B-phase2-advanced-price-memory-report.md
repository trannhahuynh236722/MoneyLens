# SS-05B Phase 2 — Advanced Price Memory

Ngày 10/12/2026. Phạm vi là Price Memory trên Android, với dữ liệu tổng hợp và cấu hình QA.

## Kiến trúc và dữ liệu

`ProductMemoryRepository` lưu `PriceObservation` trong tệp riêng `filesDir/smart_snap/product_memory_v1.json` hiện có. Mỗi bản ghi chứa ID quan sát, tài khoản, ID bộ nhớ, ID giao dịch, vị trí dòng, ngày mua và thời điểm ghi, số lượng, thành tiền gốc, quy cách, đơn giá, đơn giá quy đổi, tiền tệ, nguồn, provenance và trạng thái chỉnh sửa. Vị trí dòng là `line_index` thuộc khóa dòng hàng Phase 1, nên không cần cột hay ID mới trong MariaDB.

Khóa học giá là tài khoản + ID giao dịch + vị trí dòng. Sửa giá cập nhật bộ nhớ và các số liệu dẫn xuất, đồng thời giữ thành tiền gốc. Xóa một lần ghi giá loại giá khỏi lịch sử hiển thị và phép tính. Khóa nguồn còn lại ngăn retry khôi phục quan sát vừa xóa. Dữ liệu JSON cũ được đọc bằng cách tạo một mốc lịch sử từ giá gần nhất. Số lượt cũ không đủ để khôi phục từng lần mua nên không được dựng lại.

## Năm nguồn giá

| Nguồn | Ý nghĩa |
|---|---|
| `RECEIPT_OBSERVED` | Giá đơn vị đọc được từ dòng hóa đơn đã lưu. |
| `SHELF_LABEL_OBSERVED` | Giá đọc từ nhãn trong ảnh sản phẩm đã xác nhận. |
| `PERSONAL_HISTORY` | Giá đã có trong lịch sử cá nhân, gồm mốc dữ liệu cũ. |
| `REFERENCE_ESTIMATE` | Giá tham khảo. |
| `USER_CONFIRMED` | Giá người dùng nhập hoặc xác nhận trực tiếp. |

Nguồn giữ nguyên khi sửa một quan sát. UI hiển thị trạng thái chỉnh sửa bên cạnh nguồn. Giá lịch sử hoặc tham khảo dùng làm gợi ý. Giá quan sát bằng OCR giữ provenance quan sát.

## Quy đổi và so sánh

- Đơn giá quy đổi bằng số tiền trên mỗi gói chia cho kích thước gói theo L, kg hoặc đơn vị đếm tương thích. Khi có thành tiền đã lưu và số lượng, giá trên mỗi gói bằng thành tiền chia số lượng. Phép chia dùng `BigDecimal`, kết quả quy đổi làm tròn hai chữ số với `HALF_UP`.
- Thể tích hỗ trợ ml, cl, dl và L. Khối lượng hỗ trợ mg, g và kg. Đơn vị đếm giữ riêng loại quy cách như cái, gói, chai hoặc lon.
- 18.000 ₫ cho 180 ml tương ứng 100.000 ₫/L. 85.000 ₫ cho 1 L tương ứng 85.000 ₫/L. Với cùng sản phẩm và biến thể, gói 1 L có giá trên đơn vị thấp hơn.
- Giá trung bình là tổng các mức giá hợp lệ của cùng quy cách chia số lần ghi. Trung bình quy đổi dùng trung bình cộng các mức quy đổi của cùng quy cách. Xu hướng cần hai mức quy đổi tương thích. So sánh giữa quy cách dùng giá quy đổi mới nhất của mỗi quy cách thuộc cùng tài khoản, sản phẩm, biến thể và tiền tệ.

## Học giá và giao diện

Smart Basket và Smart Receipt mang bằng chứng giá theo dòng trong bản nháp cục bộ. Luồng cục bộ đọc bản ghi giao dịch sau khi lưu và gán ví thành công. Luồng remote dùng danh sách dòng trong phản hồi xác nhận đã ghi của backend. Hệ thống so khớp tên và giá với dòng đã duyệt rồi ghi bộ nhớ. Dòng thiếu giá, chỉ có giá từ lịch sử hoặc tham khảo, hoặc chỉ có nhận diện bằng hình ảnh không được học tự động.

Lịch sử giá nằm trong **Bộ nhớ sản phẩm cá nhân** của Snap Inbox. Hộp thoại hiển thị tên, thương hiệu, biến thể, quy cách, ảnh giao dịch còn lưu, giá gần nhất, lần mua trước, giá trung bình, xu hướng, so sánh quy cách và nguồn từng lần mua. Có thể sửa giá một lần mua hoặc xóa lần ghi đó.

## Quyền sở hữu và riêng tư

Giá học được chỉ đi vào tệp cục bộ phân vùng theo `accountKey`. API tài chính Phase 1 tiếp tục nhận cùng hợp đồng. Phần bằng chứng dùng cho học giá ở lại trong bản nháp riêng của Android. Tệp bộ nhớ nằm trong đường dẫn đã được loại khỏi Android backup. Sửa hoặc xóa giá không thay đổi giao dịch, số dư hay liên kết ví. Xóa giao dịch dùng hành vi media hiện có. Lịch sử Product Memory là bản ghi riêng có thể xóa từ Snap Inbox.

## Tệp tạo hoặc sửa

- Dữ liệu và tính giá: `PriceObservation.kt`, `ConfirmedPriceLearning.kt`, `ProductMemoryRepository.kt`, `ProductScanParser.kt`, `PriceIntelligenceEngine.kt`.
- Tích hợp: `SmartBasketEngine.kt`, `SmartSnapModels.kt`, `SmartSnapConfirmRepository.kt`, `ReceiptSaveRepository.kt`, `ReceiptReviewScreen.kt`, `SmartBasketAndReceiptCards.kt`, `AiConfirmationScreen.kt`.
- Giao diện: `SnapInboxScreen.kt`, `ProductPriceHistory.kt`.
- QA: `AdvancedPriceMemoryTest.kt`, `SmartSnapConfirmRepositoryTest.kt`, `ReceiptSaveRepositoryTest.kt`, `AdvancedPriceHistoryUiTest.kt`.

## Kiểm thử QA

| Bộ kiểm thử | Kết quả |
|---|---|
| JVM mục tiêu | 35 ca qua, 0 lỗi, 0 bỏ qua. Bao gồm chuyển đổi thập phân, đơn vị không hợp lệ, loại đơn vị và biến thể không tương thích, giá chưa biết, cách ly tài khoản, sửa/xóa và retry sau lưu. |
| Regression hẹp | 61 ca qua, 0 lỗi, 0 bỏ qua. Bao gồm Remote Transaction, chỉnh sửa giao dịch local, Quick Scan, SmartSnap confirm và quyền riêng tư của Hybrid Recognition. |
| Instrumentation | 4 ca qua trên `MoneyLens_QA_Device` với cấu hình debug QA cổng 8082. Bao gồm lịch sử giá, chỉnh sửa, xóa, so sánh quy cách và giao diện giao dịch Phase 1. |

Android dùng dữ liệu tổng hợp. Kiểm thử confirm remote dùng API giả. Phase 2 không thay đổi schema hoặc hợp đồng backend.

## Ảnh trước và sau

Hai ảnh chụp cùng màn hình trên AVD QA trước và sau khi thêm các lần mua tổng hợp.

- [Trước khi có lịch sử giá](../../qa/ss05b-phase2/price-history-before.png)
- [Sau khi ghi giá 180 ml và 1 L](../../qa/ss05b-phase2/price-history-after.png)

## Giới hạn đã biết

Giao dịch cũ thiếu provenance theo dòng không được tự nhập vào lịch sử. Ảnh giỏ hàng hoặc hóa đơn là ảnh giao dịch đã lưu, có thể chứa nhiều món. Hệ thống chỉ quy đổi VND và quy cách rõ ràng. Lịch sử từ các thiết bị khác chưa có trong bộ nhớ cục bộ. Nếu ghi tệp lịch sử giá thất bại sau khi giao dịch đã lưu, giao dịch và số dư vẫn được giữ, còn lần ghi giá có thể thiếu.

## Phán quyết

**PASS trên QA theo phạm vi nêu trên.** Phase 2 dừng tại mốc nghiệm thu để chủ dự án xem xét.
