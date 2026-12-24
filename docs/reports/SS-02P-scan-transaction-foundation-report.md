# BÁO CÁO TRIỂN KHAI & XÁC MINH — SS-02P: SCAN TRANSACTION FOUNDATION

**Ngày thực hiện:** `2026-12-05`  
**Workspace:** `D:\doan2`  
**Phạm vi:** Xây dựng nền tảng Backend cho việc tạo giao dịch tài chính `EXPENSE` từ kết quả quét ảnh đã được người dùng xác nhận rõ ràng (**MoneyLens Smart Snap AI V2 — SS-02P**).  
**Kết luận:** **`DEV-READY`**  
*(Đã triển khai đầy đủ API, quy tắc tài chính, transaction nguyên tử, liên kết 1-1 an toàn quyền sở hữu, idempotency bền vững độc lập, đề xuất migration cộng thêm và xác minh trực tiếp 15/15 kiểm thử đơn vị + tích hợp MariaDB `10.4.32` cô lập với 0 lỗi, 0 thất bại, 0 bỏ qua. Chưa áp dụng bất kỳ migration nào lên `moneylens_db` thật; tính năng mặc định tắt `moneylens.smartsnap.scan-transactions.enabled=false`.)*

---

## 1. Phân loại rõ trạng thái bàn giao (Implemented / Verified / Proposed / Deferred)

| Trạng thái | Hạng mục cụ thể |
|---|---|
| **Đã triển khai (Implemented)** | Endpoint chuẩn `POST /api/v1/smart-snap/confirm-scan-transaction`, tầng Service/Repository/DTO/Fingerprint/ExceptionHandler trong gói `com.moneylens.backend.smartsnap.scan`, cờ tính năng `moneylens.smartsnap.scan-transactions.enabled=false` trong `application.properties`, tái sử dụng trực tiếp `TransactionRepository` và `TransactionWalletService`. |
| **Đã xác minh (Verified)** | **15/15 PASS** (0 failures, 0 errors, 0 skipped) gồm 3 unit test Fingerprint, 7 unit test Service validation/flag, và 5 nhóm integration test A–E trên container Testcontainers `mariadb:10.4.32` cô lập (`moneylens_qa_*`), thực thi đúng nguyên văn `preflight.readonly.sql`, `up.sql.proposed`, `down.sql.proposed`, và áp lại `up.sql.proposed`. |
| **Đề xuất — CHƯA chạy lên DB thật (Proposed)** | Bộ tài liệu và DDL cộng thêm có trạng thái bất hoạt (`/* ... */`) tại `backend/docs/migrations/smart-snap-tx-link/` (`README.md`, `smart-snap-tx-link.preflight.readonly.sql`, `smart-snap-tx-link.up.sql.proposed`, `smart-snap-tx-link.down.sql.proposed`). Bắt buộc chạy preflight read-only trên `moneylens_db` và có phê duyệt riêng trước khi triển khai. |
| **Trì hoãn có chủ đích (Deferred / Out of Scope)** | Lưu chi tiết dòng hóa đơn (`scan_items`, `transaction_items`, `products`, `ai_analyses` — chưa tồn tại trong schema đã xác minh), nhận diện Gemini AI, nhận diện barcode/basket thực tế, giao diện Android/camera, Snap Inbox, thanh toán trả phí, và SS-02. |

---

## 2. Kết quả rà soát schema hiện có & các sai khác (Schema Audit & Discrepancies)

Trước khi viết mã và đề xuất DDL, đã rà soát trực tiếp schema và mã nguồn hiện hành trong repository (`qa/mariadb-schema.sql`, `qa/auth-users-contract.sql`, `FinanceQaSchemaSupport.java`, `FINANCE_MIGRATION_READINESS.md`, `wallets.up.sql.proposed`, `transaction-wallet-assignments.up.sql.proposed`, `TransactionController`, `TransactionService`, `TransactionRepository`, `TransactionWalletService`, `WalletBalanceRepository`, `IdempotencyService`):

1. **Sai khác về bảng `snaps`:**
   - Các fixture QA hiện tại (`qa/mariadb-schema.sql`, `FinanceQaSchemaSupport.java`) chỉ khai báo placeholder tối giản `CREATE TABLE snaps (snap_id BIGINT NOT NULL PRIMARY KEY)`.
   - Không có bằng chứng xác minh độc lập trong Git về việc bảng `snaps` thật trên `moneylens_db` có sẵn các cột `CONFIRMED`, `confirmed_at`, `transaction_id`, hay `image_url` cho phép `NULL`.
   - **Quyết định thiết kế an toàn:** Không giả định `snaps` có trạng thái `CONFIRMED` hay `transaction_id`; không bao giờ chèn `image_url` giả. Dùng cột trung thực `image_storage_mode ENUM('METADATA_ONLY') NOT NULL DEFAULT 'METADATA_ONLY'` cùng bảng liên kết riêng `smart_snap_transaction_links`, và bắt buộc chạy `smart-snap-tx-link.preflight.readonly.sql` để phát hiện mọi cột `NOT NULL` không có giá trị mặc định (ví dụ `image_url`) trên `moneylens_db.snaps` trước khi chạy UP DDL.
2. **Các bảng chi tiết chưa tồn tại trong schema đã xác minh:**
   - `scan_items`, `transaction_items`, `products`, `ai_analyses` **không tồn tại** trong bất kỳ tệp DDL/migration hay QA schema nào của repository.
   - Do đó, SS-02P **không** tự ý tạo hoặc ghi các bảng này, và API từ chối rõ ràng mọi trường không được hỗ trợ (như `items`) thay vì bỏ qua âm thầm.
3. **Khả năng tương thích sẵn có trên `transactions` và `wallets`:**
   - `transactions` đã có `source_snap_id BIGINT DEFAULT NULL`, `merchant_name VARCHAR(180) DEFAULT NULL`, `source_type ENUM('MANUAL','PRODUCT_SCAN','RECEIPT_SCAN','BASKET_SCAN','BARCODE_SCAN')`, `deleted_at DATETIME DEFAULT NULL`, `fk_transactions_snap (ON DELETE SET NULL)`, và khóa duy nhất `uq_transactions_user_tx (user_id, transaction_id)` (từ `transaction-wallet-assignments.up.sql.proposed`).
   - `TransactionResponse` (`GET /api/transactions`, `GET /api/transactions/{id}`) đã trả sẵn `merchantName` và `sourceType`; `TransactionService.updateForSubject` đã chặn sửa giao dịch khác `MANUAL` với mã `400`.
   - `transaction_wallet_assignments` mang quan hệ `0..1` (gắn ví là tùy chọn) và `fk_twa_wallet` dùng `ON DELETE RESTRICT`.
   - `WalletBalanceRepository` cộng dồn `t.amount` từ `transaction_wallet_assignments INNER JOIN transactions ... AND deleted_at IS NULL` trên mọi `source_type`, nên mỗi giao dịch scan có gắn ví tác động chính xác 1 lần lên số dư ví.
   - `transaction_idempotency` cho luồng `MANUAL` hiện mặc định tắt (`moneylens.transactions.idempotency.enabled=false`), nên SS-02P xây dựng cơ chế idempotency bền vững hoàn toàn độc lập.

---

## 3. Hợp đồng API chuẩn (`POST /api/v1/smart-snap/confirm-scan-transaction`)

- **Endpoint:** `POST /api/v1/smart-snap/confirm-scan-transaction`
- **Bảo mật:** Bắt buộc xác thực JWT (`@AuthenticationPrincipal Jwt`), chỉ lấy `userId` từ `jwt.getSubject()`. Không bao giờ tin `userId` hoặc quyền sở hữu do client gửi lên.
- **Header bắt buộc:** `Idempotency-Key` — đúng 1 giá trị UUID v4 chữ thường (`^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$`).
- **Payload JSON được chấp nhận (từ chối mọi trường lạ qua `@JsonAnySetter`):**

| Trường | Bắt buộc | Quy ước & Ràng buộc |
|---|---|---|
| `clientUuid` | Có | UUID v4 chữ thường — định danh ổn định của bản nháp xác nhận phía client. |
| `snapId` | Không | Số nguyên dương (`> 0`) khi tái sử dụng một bản ghi `snaps` đã có thuộc chính user hiện tại. |
| `sourceType` | Có | Chỉ chấp nhận `RECEIPT_SCAN`, `PRODUCT_SCAN`, `BARCODE_SCAN`, `BASKET_SCAN`. **Từ chối `MANUAL` (`400 INVALID_SOURCE_TYPE`).** |
| `title` | Có | Chuỗi không rỗng, độ dài sau khi trim từ `1..180` ký tự. |
| `amount` | Có | Số dương `> 0`, tối đa 2 chữ số thập phân, `<= 9999999999999.99` (`DECIMAL(15,2)`). |
| `transactionDate` | Có | Định dạng nghiêm ngặt `uuuu-MM-dd'T'HH:mm:ss` (`OptBoolean.FALSE`), độ chính xác giây (`nano == 0`), năm `1000..9999`. |
| `categoryId` | Có | ID danh mục `EXPENSE` đang hoạt động (`is_active = 1`) và thuộc về user hoặc danh mục dùng chung (`user_id IS NULL`). |
| `walletId` | Không | `null` = giao dịch không gắn ví rõ ràng (**không bao giờ tự chọn ví mặc định**). Nếu có giá trị, phải là ví đang hoạt động (`is_active = 1`) thuộc chính user. |
| `merchantName` | Không | Chuỗi tối đa `180` ký tự (trắng sẽ chuẩn hóa thành `null`). |
| `note` | Không | Chuỗi UTF-8 tối đa `65535` byte (trắng sẽ chuẩn hóa thành `null`). |

- **Quan hệ chính xác giữa `clientUuid`, `snapId` và `Idempotency-Key`:**
  - `Idempotency-Key` định danh **một yêu cầu HTTP có thể thử lại (retry)**: cùng `(user_id, idempotency_key)` + cùng canonical fingerprint trả lại bản chụp kết quả đã lưu (`200 OK`, `Idempotency-Replayed: true`); khác fingerprint trả `409 IDEMPOTENCY_PAYLOAD_MISMATCH`.
  - `clientUuid` định danh **bản nháp xác nhận logic**: cùng `(user_id, client_uuid)` đã được xác nhận thành công sẽ **không thể** tạo giao dịch thứ hai dù client đổi `Idempotency-Key` khác (`409 SCAN_DRAFT_ALREADY_CONFIRMED`).
  - `snapId` định danh **bản ghi ảnh/scan**: mỗi `snap_id` chỉ liên kết tối đa 1 giao dịch (`PRIMARY KEY (snap_id)` trên `smart_snap_transaction_links`). Cố xác nhận lại cùng `snapId` với key khác trả `409 SNAP_ALREADY_CONFIRMED` (và trả `404 SNAP_NOT_FOUND` nếu `snapId` thuộc tài khoản khác để tránh rò rỉ thông tin chéo).
- **Mã phản hồi:**
  - Tạo mới thành công: `201 Created`, `Cache-Control: no-store`, `Idempotency-Replayed: false`.
  - Phát lại idempotent: `200 OK`, `Cache-Control: no-store`, `Idempotency-Replayed: true`, giữ nguyên chính xác JSON response đã lưu.
  - Mọi lỗi được chuẩn hóa qua `SmartSnapScanTransactionExceptionHandler` với `errorCode` ổn định, `Cache-Control: no-store`, không rò rỉ SQL hay stacktrace.
- **Bảo toàn API cũ:** `POST /api/transactions` (`MANUAL`), `GET /api/transactions`, `GET /api/transactions/{id}`, `PUT /api/transactions/{id}`, `DELETE /api/transactions/{id}` được giữ nguyên hoàn toàn (0 dòng sửa đổi trong các controller/service Finance hiện hữu).

---

## 4. Quy tắc nghiệp vụ tài chính đã thực thi

- Chỉ tạo giao dịch khi có yêu cầu xác nhận tường minh ở `POST /api/v1/smart-snap/confirm-scan-transaction`; luôn gán `transaction_type = 'EXPENSE'` theo phạm vi MVP đã duyệt.
- Không suy diễn số tiền thực trả từ kết quả dự đoán AI — chỉ lưu số tiền do người dùng xác nhận trong request.
- Không tự tạo category hay wallet; không âm thầm fallback sang ví mặc định khi `walletId` là `null`, bị lưu trữ (`409 WALLET_ARCHIVED`), không tồn tại hoặc thuộc tài khoản khác (`404 WALLET_NOT_FOUND`).
- Kiểm tra tài khoản người dùng đang ở trạng thái `ACTIVE` (tài khoản `LOCKED`/không hợp lệ bị từ chối với `403 ACCOUNT_INELIGIBLE`).

---

## 5. Lưu trữ tài chính nguyên tử & Thứ tự khóa chống deadlock

Toàn bộ luồng xác nhận chạy trong **một database transaction duy nhất** (`@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)`):

1. Khóa `users(user_id) FOR UPDATE` (gốc tuần tự hóa per-user thống nhất với `WalletService`, `TransactionWalletService`, `WalletTransferService`).
2. Kiểm tra bản ghi `smart_snap_scan_confirm_idempotency` (xử lý replay/mismatch sớm trước các kiểm tra trạng thái active để đảm bảo tính ổn định sau soft-delete).
3. Kiểm tra trùng lặp `client_uuid` / `snap_id` trên `smart_snap_transaction_links`.
4. Nếu có `walletId`: khóa `wallets(wallet_id) FOR UPDATE`, kiểm tra quyền sở hữu và `is_active = 1`.
5. Khóa `categories(category_id) FOR UPDATE` (lọc `user_id = ? OR user_id IS NULL`), kiểm tra `is_active = 1` và `type = 'EXPENSE'`.
6. Tạo mới `snaps` (`image_storage_mode = 'METADATA_ONLY'`) hoặc tái sử dụng an toàn bản ghi `snaps` cùng chủ sở hữu chưa được xác nhận.
7. Chèn bản ghi `transactions` (`EXPENSE`, `source_type`, `source_snap_id`, `merchant_name`, `deleted_at = NULL`).
8. Chèn bản ghi liên kết 1-1 `smart_snap_transaction_links` (khóa ngoại phức hợp ép đúng quyền sở hữu).
9. Nếu có `walletId`: gọi trực tiếp `TransactionWalletService.assignForSubject(...)` trong cùng transaction (`Propagation.REQUIRED`).
10. Đọc lại giao dịch qua `TransactionRepository.findCreatedByIdAndUserId(...)`, tuần tự hóa JSON response và chèn vào `smart_snap_scan_confirm_idempotency`.

Bất kỳ lỗi nào ở bước 6–10 đều rollback nguyên tử toàn bộ giao dịch (đã chứng minh trực tiếp qua inject lỗi ở bước tạo tx, bước tạo link và bước gắn ví trong Group B).

---

## 6. Idempotency bền vững & Canonical Fingerprint

- **Độc lập hoàn toàn** với `moneylens.transactions.idempotency.enabled=false`.
- **Canonical Fingerprint (`SmartSnapScanTransactionFingerprint`):** Mã hóa độ dài tiền tố (4-byte big-endian length prefix + tag byte `0`/`1` cho trường optional) + SHA-256 hex 64 ký tự, chuẩn hóa `BigDecimal` về scale 2 (`50000` == `50000.00`), gắn chặt `userId`, `clientUuid`, `snapId`, `sourceType`, `"EXPENSE"`, `title`, `amount`, `transactionDate`, `categoryId`, `walletId`, `merchantName`, `note`. Loại trừ hoàn toàn va chạm delimiter giữa các trường chuỗi.
- **Ổn định qua khởi động lại dịch vụ và soft-delete:** Trạng thái được lưu hoàn toàn trong MariaDB (`smart_snap_scan_confirm_idempotency`). Sau khi người dùng gọi `DELETE /api/transactions/{id}` (gán `deleted_at`), việc phát lại cùng `Idempotency-Key` trả về snapshot đã lưu (`200 OK`, `Idempotency-Replayed: true`) và **không** hồi sinh cũng như không tạo giao dịch mới.

---

## 7. Đề xuất Migration DDL (Cộng thêm, bất hoạt, chưa áp dụng lên `moneylens_db`)

Thư mục: `D:/doan2/backend/docs/migrations/smart-snap-tx-link/`

1. [`README.md`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/README.md) — Tài liệu điều kiện tiên quyết, phân tích sai khác schema và trình tự chạy/rollback an toàn.
2. [`smart-snap-tx-link.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql) — Kiểm tra read-only `START TRANSACTION READ ONLY ... ROLLBACK` (xác minh engine InnoDB, collation, cột thật của `snaps`, phát hiện cột `NOT NULL` không default như `image_url`, kiểm tra `uq_transactions_user_tx` và thống kê dữ liệu lịch sử).
3. [`smart-snap-tx-link.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed) — Bổ sung 3 cột (`client_uuid`, `scan_source_type`, `image_storage_mode`) + 2 unique index (`uq_snaps_user_snap`, `uq_snaps_user_client_uuid`) + `CHECK` lên `snaps`; tạo 2 bảng mới `smart_snap_transaction_links` và `smart_snap_scan_confirm_idempotency` với khóa ngoại phức hợp `ON DELETE CASCADE ON UPDATE RESTRICT` và `CHECK` toàn vẹn.
4. [`smart-snap-tx-link.down.sql.proposed`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed) — Rollback bù trừ gỡ sạch đúng 2 bảng mới và các cột/index/constraint đã thêm trên `snaps`, bảo toàn nguyên vẹn dữ liệu nền.

---

## 8. Cờ tính năng & Tương thích xóa tài khoản / chế độ tắt

- **Feature Flag:** `moneylens.smartsnap.scan-transactions.enabled=false` trong [`application.properties`](file:///D:/doan2/backend/src/main/resources/application.properties).
- **Fail-closed khi chưa có schema SS-02P:** Đã kiểm chứng trực tiếp bằng cách chạy `down.sql.proposed` để xóa toàn bộ bảng/cột SS-02P rồi khởi động một context `MoneylensBackendApplication` độc lập với `--moneylens.smartsnap.scan-transactions.enabled=false` — ứng dụng khởi động sạch, `POST /api/transactions` (`MANUAL`) tạo thành công (`201`), còn `POST /api/v1/smart-snap/confirm-scan-transaction` trả về `503 SMART_SNAP_SCAN_TX_DISABLED` mà không truy vấn bảng vắng mặt.
- **Xóa tài khoản & Privacy Purge:**
  - Giao dịch scan không gắn ví: `DELETE FROM users WHERE user_id = ?` tự động cascade xóa sạch `snaps`, `transactions`, `smart_snap_transaction_links`, `smart_snap_scan_confirm_idempotency` (0 bản ghi mồ côi).
  - Giao dịch scan có gắn ví: do ràng buộc hiện hữu `transaction_wallet_assignments.fk_twa_wallet` là `ON DELETE RESTRICT`, quy trình xóa cứng xóa `transaction_wallet_assignments` của user trước rồi `DELETE FROM users` — toàn bộ dữ liệu liên quan được dọn sạch 0 bản ghi mồ côi.

---

## 9. Danh sách đầy đủ các tệp đã tạo và sửa đổi

### Mã nguồn Backend mới (`backend/src/main/java/com/moneylens/backend/smartsnap/scan/`)
- [`SmartSnapScanSourceType.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanSourceType.java)
- [`SmartSnapScanTransactionProperties.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionProperties.java)
- [`SmartSnapScanTransactionConfig.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionConfig.java)
- [`SmartSnapScanTransactionException.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionException.java)
- [`SmartSnapScanTransactionExceptionHandler.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionExceptionHandler.java)
- [`SmartSnapScanTransactionFingerprint.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionFingerprint.java)
- [`SmartSnapScanTransactionRepository.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionRepository.java)
- [`SmartSnapScanTransactionService.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionService.java)
- [`SmartSnapScanTransactionController.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionController.java)
- [`ConfirmScanTransactionRequest.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/dto/ConfirmScanTransactionRequest.java)
- [`ConfirmScanTransactionResponse.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/scan/dto/ConfirmScanTransactionResponse.java)

### Cấu hình sửa đổi (tối thiểu)
- [`application.properties`](file:///D:/doan2/backend/src/main/resources/application.properties) — Chỉ thêm 1 dòng `moneylens.smartsnap.scan-transactions.enabled=false`.
- **Không sửa bất kỳ tệp Java nào của Auth hay Finance hiện hữu.**

### Đề xuất Migration (`backend/docs/migrations/smart-snap-tx-link/`)
- [`README.md`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/README.md)
- [`smart-snap-tx-link.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql)
- [`smart-snap-tx-link.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed)
- [`smart-snap-tx-link.down.sql.proposed`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed)

### Bộ kiểm thử mới (`backend/src/test/java/com/moneylens/backend/smartsnap/scan/`)
- [`SmartSnapScanTransactionFingerprintTest.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionFingerprintTest.java)
- [`SmartSnapScanTransactionServiceUnitTest.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionServiceUnitTest.java)
- [`SmartSnapScanTransactionMariaDbIntegrationTest.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionMariaDbIntegrationTest.java)

---

## 10. Lệnh kiểm thử thực tế & Tổng hợp kết quả xác minh MariaDB 10.4.32

### Môi trường MariaDB cô lập (lần chạy cuối cùng)
- **Docker:** Docker Desktop `29.7.2` (Linux container mode, context `desktop-linux`), Testcontainers `2.0.5`.
- **Database mục tiêu:** `mariadb:10.4.32` cô lập (`withReuse(false)`), cổng ánh xạ ngẫu nhiên `localhost:62655` (`!= 3306`), database tạm `moneylens_qa_ec7ca6dac2b742cab1b32e78029da248` (`!= moneylens_db`), xác minh `10.4.32-MariaDB` và toàn bộ công tắc toàn vẹn `ON`.
- **DDL xác minh trực tiếp:** Chạy nguyên văn `smart-snap-tx-link.preflight.readonly.sql` -> `up.sql.proposed` -> `down.sql.proposed` -> `up.sql.proposed` trên container MariaDB `10.4.32`.

### Lệnh đã thực thi

```powershell
Set-Location D:\doan2\backend
$dockerBin = Join-Path $env:LOCALAPPDATA 'Programs\DockerDesktop\resources\bin'
if (Test-Path (Join-Path $dockerBin 'docker.exe')) { $env:Path = "$dockerBin;$env:Path" }
$env:JAVA_HOME = 'C:\Users\Tran Huynh Chi\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -o -B test "-Dmoneylens.mariadb.qa=true" "-Dtest=SmartSnapScanTransactionFingerprintTest,SmartSnapScanTransactionServiceUnitTest,SmartSnapScanTransactionMariaDbIntegrationTest"
```

### Bảng kết quả

| Bộ kiểm thử | Passed | Failed | Errors | Skipped | Thời gian |
|---|---:|---:|---:|---:|---:|
| `SmartSnapScanTransactionFingerprintTest` | **3** | 0 | 0 | 0 | `0.194 s` |
| `SmartSnapScanTransactionServiceUnitTest` | **7** | 0 | 0 | 0 | `0.181 s` |
| `SmartSnapScanTransactionMariaDbIntegrationTest` (MariaDB `10.4.32`) | **5** | 0 | 0 | 0 | `32.30 s` |
| **Tổng SS-02P** | **15** | **0** | **0** | **0** | **48.421 s (`BUILD SUCCESS`)** |

---

## 11. Ma trận xác minh 5 nhóm kịch bản bắt buộc (Nhóm A – E)

| Nhóm | Kịch bản yêu cầu | Phương thức kiểm thử | Kết quả & Bằng chứng đã xác minh |
|---|---|---|---|
| **A. Xác nhận thành công** | `RECEIPT_SCAN`, `PRODUCT_SCAN`, `BARCODE_SCAN`, `BASKET_SCAN`; liên kết `source_snap_id`/`source_type`/`merchant_name`; tái sử dụng Snap cùng chủ; gắn ví & cập nhật số dư đúng 1 lần; `walletId=null` giữ trạng thái không gắn ví | `groupA_confirmsAllFourScanSourceTypesWithWalletUnassignedAndExistingSnapReuse` | **PASS.** Tất cả 4 `sourceType` trả `201`, lưu `image_storage_mode='METADATA_ONLY'`, Snap `777` được tái sử dụng đúng, `PRODUCT_SCAN` (`walletId=null`) có `0` bản ghi ví (không tự lấy ví mặc định `1001`), `WalletBalanceController` tính chính xác số dư ví `1002` (`1,000,000 -> 825,000`) và ví `1001` (`500,000 -> 482,000`). |
| **B. Tính nguyên tử (Atomicity)** | Lỗi ngay sau tạo Snap; lỗi ngay sau chèn Transaction; lỗi trong quá trình gắn ví (`TransactionWalletService`) | `groupB_rollsBackEntireTransactionWhenFailureOccursAfterSnapTransactionOrDuringWalletAssignment` | **PASS.** Cả 3 điểm inject lỗi đều trả `500` và rollback sạch toàn bộ 5 bảng (`snaps=0`, `transactions=0`, `smart_snap_transaction_links=0`, `transaction_wallet_assignments=0`, `smart_snap_scan_confirm_idempotency=0`), số dư ví `1001` nguyên vẹn `500,000`. |
| **C. Idempotency & Tương tranh** | Phát lại cùng request (`201 -> 200`); đổi số tiền/danh mục/ví trên cùng key (`409`); cùng `clientUuid`/`snapId` với key khác (`409`); 8 luồng song song; phát lại sau tái tạo Service; phát lại sau soft-delete `DELETE /api/transactions/{id}` | `groupC_idempotencyReplayPayloadMismatchDraftConflictConcurrencyRestartAndSoftDelete` | **PASS.** 8 luồng cạnh tranh tạo đúng 1 giao dịch (`1x 201`, `7x 200`), ví trừ đúng 1 lần (`1,000,000 -> 950,000`); payload mismatch trả `409 IDEMPOTENCY_PAYLOAD_MISMATCH`; trùng draft/snap trả `409 SCAN_DRAFT_ALREADY_CONFIRMED` / `SNAP_ALREADY_CONFIRMED`; phát lại sau khởi tạo mới Service và sau soft-delete giữ nguyên `deleted_at != NULL` và không tạo bản ghi mới. |
| **D. Bảo mật & Kiểm tra đầu vào** | Chưa xác thực (`401`); tài khoản khóa (`403`); Snap/Wallet/Category xuyên tài khoản (`404`); ví lưu trữ (`409`); category ngừng hoạt động (`403`) / `INCOME` (`400`); từ chối `MANUAL` (`400`); từ chối trường lạ (`userId`, `transactionType`, `imageUrl`, `items` -> `400`); cưỡng chế khóa ngoại phức hợp ở DB | `groupD_enforcesAuthOwnershipValidationUnknownFieldsAndCompositeForeignKeys` + `SmartSnapScanTransactionServiceUnitTest` | **PASS.** Đủ toàn bộ mã HTTP/errorCode; MariaDB InnoDB trực tiếp từ chối liên kết chéo tài khoản với mã lỗi vendor `1452` trên cả `smart_snap_transaction_links` và `smart_snap_scan_confirm_idempotency`. |
| **E. Tương thích & Chế độ tắt** | Luồng `MANUAL` (`POST`/`PUT /api/transactions`); đọc `GET /api/transactions` & `GET /api/transactions/{id}`; chặn `PUT` trên giao dịch scan (`400`); xóa tài khoản & privacy purge; tắt cờ `enabled=false` khi xóa sạch schema SS-02P | `groupE_manualFlowReadFlowAccountDeletionAndDisabledFlagWithAbsentSchema` | **PASS.** Luồng `MANUAL` và `GET` hoạt động nguyên vẹn; xóa tài khoản để lại `0` bản ghi mồ côi cho cả trường hợp có ví và không ví; context con với `enabled=false` trên DB không có schema SS-02P khởi động sạch, `POST /api/transactions` trả `201`, endpoint scan trả `503 SMART_SNAP_SCAN_TX_DISABLED`. |

---

## 12. Tuân thủ điều khoản an toàn & trạng thái Git

- Không chạy migration, không kết nối và không ghi dữ liệu lên `127.0.0.1:3306/moneylens_db` hay bất kỳ tài khoản thật nào.
- Không sửa đổi Android UI, không cấu hình Gemini API/key, không bật thanh toán trả phí, không mở rộng sang SS-02 hay Snap Inbox.
- Không thực hiện lệnh Git thay đổi trạng thái (`commit`, `push`, `reset`, `clean`, `stash`, `checkout`, `restore`); toàn bộ thay đổi chưa commit trước đó trên `main` (`HEAD = 6fa0c67`) được bảo toàn nguyên vẹn.

---

## 13. Điều kiện tiên quyết trước khi triển khai thực tế & Điểm dừng

1. **Điều kiện tiên quyết bắt buộc trên `moneylens_db`:** Chạy [`smart-snap-tx-link.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql) để xác nhận cấu trúc cột thực tế của bảng `snaps`. Nếu `moneylens_db.snaps` đang có cột `image_url NOT NULL` không có giá trị mặc định, cần xin phê duyệt riêng để nới lỏng `image_url` thành nullable trước khi chạy `up.sql.proposed` (tuyệt đối không chèn URL giả).
2. **Trạng thái dừng:** Đã hoàn tất trọn vẹn **SS-02P — Scan Transaction Foundation** và **DỪNG TẠI ĐÂY**, chờ phê duyệt rõ ràng của chủ dự án trước khi chuyển sang giai đoạn **SS-02** hoặc cấp phép chạy migration lên DB thật.
