# SS-05B Phase 1 — Relational Transaction Items

Ngày 10/12/2026. Môi trường kiểm thử gồm MariaDB 10.4.32 trong container QA, HTTP Spring Boot với cổng động, và Android AVD `MoneyLens_QA_Device`.

## Quy tắc tổng giao dịch

Smart Basket và Smart Receipt lưu một giao dịch với số tiền người dùng xác nhận. Khi tính được tổng từ toàn bộ dòng, backend đối soát chiết khấu và VAT rồi trả `CONFIRMED_TOTAL_DIFFERS` nếu chênh lệch. Ví dụ, tổng tính lại 120.000 ₫ và số tiền xác nhận 115.000 ₫ tạo giao dịch 115.000 ₫. Khoản chênh lệch xuất hiện ở màn hình xác nhận thành công khi lưu qua backend và ở chi tiết giao dịch local hoặc remote. Số dư ví tính theo giao dịch đã lưu.

Backend tính thành tiền từ số lượng × đơn giá, làm tròn HALF_UP đến hai chữ số thập phân, rồi trừ chiết khấu dòng. Khi thiếu số lượng hoặc đơn giá, backend dùng thành tiền đã quan sát nếu có. Đối soát tổng chỉ thực hiện khi đủ dữ liệu. Thuế đã bao gồm được giữ trong thông tin hóa đơn. Thuế cộng thêm được cộng một lần. Giá và số lượng chưa biết lưu `NULL`.

## Migration và baseline QA

`SHOW CREATE TABLE transactions` xác nhận khóa chính `transaction_id BIGINT` và `user_id BIGINT` tham chiếu `users(user_id)`. UP thêm bảng `transaction_items`, khóa ngoại ghép `(transaction_id, user_id)` và các cột tùy chọn cho tổng phụ, chiết khấu, thuế và chế độ VAT. Khóa ngoại ràng buộc quyền sở hữu và hỗ trợ xóa dây chuyền khi xóa cứng giao dịch. Xóa mềm ẩn giao dịch và các dòng khỏi API detail.

| Bước trên MariaDB dùng một lần, mạng tắt | Số giao dịch | Tổng | Dữ liệu dòng hàng |
|---|---:|---:|---|
| Trước UP, sau seed | 1 | 115.000,00 ₫ | Chưa có bảng |
| Sau UP và insert | 1 | 115.000,00 ₫ | 2 dòng, 1 đơn giá `NULL`, xác minh `0.500 × 240000.00 = 120000.00` |
| Sau DOWN | 1 | 115.000,00 ₫ | Bảng dòng hàng và bốn cột hóa đơn đã được gỡ |

DOWN hủy các snapshot dòng hàng và metadata hóa đơn. Dữ liệu header vẫn tồn tại. UP cần được áp dụng trước khi đưa backend mới vào phục vụ.

## API và Android

- `POST /api/transactions` và `POST /api/v1/smart-snap/confirm-scan-transaction` nhận `items` tùy chọn. Scan confirm cũng nhận `receiptBreakdown`. `GET /api/transactions/{id}` trả các dòng theo thứ tự và cảnh báo đối soát khi có dữ liệu. Giao dịch cũ và phản hồi danh sách giữ payload hiện tại.
- Ghi header, items, liên kết Snap, gán ví và bản ghi idempotency trong cùng database transaction. SmartSnap giữ fingerprint v1 cho payload cũ và dùng v2 cho payload có dòng hàng. Cùng khóa và cùng payload phát lại cùng phản hồi.
- Android chuyển snapshot của giỏ đã bấm áp dụng hoặc các dòng hóa đơn đã duyệt qua bước xác nhận. Snap Inbox và cơ chế retry giữ payload có cấu trúc. Local lưu cùng bản ghi trong SharedPreferences và đọc được dữ liệu cũ. Chi tiết local và remote hiển thị từng dòng cùng số lượng, đơn giá, thành tiền và nhãn **Chưa xác định**.
- Khi tạo giao dịch manual với đầy đủ dữ liệu, tổng header phải khớp tổng tính lại. Luồng sửa manual giữ các dòng đã lưu. Backend giới hạn 200 dòng cho mỗi yêu cầu.

## Kiểm thử

| Hạng mục | Kết quả |
|---|---|
| Migration UP/DOWN MariaDB | PASS, xác minh bằng dữ liệu seed ở trên. |
| Backend targeted unit | 36 ca qua trong bộ transaction service và SmartSnap fingerprint/service. |
| Backend targeted HTTP + Testcontainers | 25 ca qua, 0 skip. Bao gồm hai nguồn scan, số tiền đã xác nhận, dữ liệu sai, số lượng thập phân, giá NULL, truy cập trái quyền, replay và lỗi insert rollback. |
| Backend regression | 157 ca qua, 0 lỗi, 0 skip. Bao gồm transaction CRUD, SmartSnap, DDL và API idempotency, số dư và gán ví, Finance Foundation, kiểm thử đồng thời và Final Finance QA Gate. |
| Android JVM targeted và regression | 47 ca targeted qua. 500 ca regression qua trên bản cuối, 0 skip. |
| Android instrumentation | 3 ca qua trên AVD QA với cấu hình debug cổng 8082. Xác minh giỏ hàng, hóa đơn, đọc lại dữ liệu local cũ, giá chưa biết, số lượng thập phân và cảnh báo chênh lệch. |

Backend được kiểm thử qua HTTP thật và MariaDB Testcontainers. Android được kiểm thử qua repository với API giả và Compose trên AVD với dữ liệu tổng hợp. Chưa có một phiên kiểm thử duy nhất nối AVD trực tiếp với Testcontainer.

## Ảnh chi tiết giao dịch

- Giỏ hàng 115.000 ₫ với hai dòng, trong đó một dòng có đơn giá và thành tiền **Chưa xác định**. [Smart Basket](../../qa/ss05b-phase1/basket-detail.png)
- Hóa đơn xác nhận 115.000 ₫. Dòng hàng 0,5 kg có thành tiền 120.000 ₫ và màn hình hiển thị cảnh báo. [Smart Receipt](../../qa/ss05b-phase1/receipt-detail.png)

## Tệp tạo hoặc sửa

- Migration và báo cáo: `backend/docs/migrations/transaction-items/transaction-items.up.sql`, `transaction-items.down.sql`, báo cáo này.
- Backend transactions: `TransactionItems.java`, `TransactionItemRequest.java`, `TransactionItemResponse.java`, `ReceiptBreakdown.java`, `CreateTransactionRequest.java`, `TransactionResponse.java`, `TransactionService.java`, `TransactionRepository.java`, `IdempotencyFingerprint.java`. Controller dùng các DTO và service đã mở rộng qua endpoint hiện có.
- Backend SmartSnap: `ConfirmScanTransactionRequest.java`, `ConfirmScanTransactionResponse.java`, `SmartSnapScanTransactionService.java`, `SmartSnapScanTransactionFingerprint.java`.
- Backend QA: `QaMariaDbSupport.java`, `FinanceQaSchemaSupport.java`, `TransactionMariaDbIntegrationTest.java`, `SmartSnapScanTransactionMariaDbIntegrationTest.java`, `WalletBalanceMariaDbIntegrationTest.java`, `FinalFinanceQaGateMariaDbIntegrationTest.java`, `FinanceFoundationMariaDbIntegrationTest.java`, `FinanceConcurrencyReliabilityMariaDbTest.java`.
- Android models và persistence: `TransactionModels.kt`, `TransactionStore.kt`, `TransactionDto.kt`, `RemoteTransactionRepository.kt`, `ReceiptSaveRepository.kt`, `SmartSnapModels.kt`, `SmartBasketEngine.kt`, `SmartReceiptEngine.kt`, `SmartSnapConfirmDtos.kt`, `SmartSnapConfirmRepository.kt`, `PendingConfirmationStore.kt`.
- Android UI: `ReceiptReviewScreen.kt`, `SmartBasketAndReceiptCards.kt`, `AiConfirmationScreen.kt`, `ReceiptSaveSuccessDialog.kt`, `TransactionDetailScreen.kt`, `RemoteTransactionDetailScreen.kt`, `TransactionItemsSection.kt`.
- Android QA: `SmartBasketAndReceiptTest.kt`, `SmartSnapConfirmRepositoryTest.kt`, `TransactionItemsDetailUiTest.kt`, `qa/ss05b-phase1/basket-detail.png`, `qa/ss05b-phase1/receipt-detail.png`.

## Phán quyết

**PASS trên QA theo phạm vi kiểm thử ở trên.** Các bộ kiểm thử cuối hoàn tất với 0 lỗi và 0 ca bỏ qua. Migration, rollback và các bài backend dùng schema QA cô lập. Mốc Phase 1 dừng tại đây để chủ dự án nghiệm thu.
