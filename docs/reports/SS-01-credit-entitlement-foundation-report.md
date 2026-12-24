# BÁO CÁO HOÀN THÀNH — SS-01: CREDIT & ENTITLEMENT FOUNDATION

**Ngày thực hiện:** `2026-12-05`  
**Workspace:** `D:\doan2`  
**Phạm vi:** Triển khai nền tảng Credit & Entitlement cho MoneyLens Smart Snap AI V2 (`SS-01` only — chưa triển khai `SS-02P`, `SS-02`, hay Gemini API).  
**Kết luận:** **`CONDITIONAL PASS`**  
*(Toàn bộ mã nguồn Backend, migration proposals và unit test đã biên dịch sạch và PASS 19/19; riêng bộ integration test trên Testcontainers MariaDB `10.4.32` bị `BLOCKED` do máy hiện tại không cài Docker — tuyệt đối không thay thế bằng `moneylens_db` thật.)*

---

## 1. Executive Summary

- Đã hoàn thành toàn bộ hạ tầng backend **SS-01 Credit & Entitlement Foundation** tách biệt hoàn toàn khỏi `AuthService` và `RegistrationOtpService`.
- Hỗ trợ cấp **đúng 10 credit trọn đời** duy nhất 1 lần cho tài khoản `ACTIVE` qua `SmartSnapEntitlementInitializer` (khóa cố định `LIFETIME_FREE_10`), lưu sổ cái bất biến (`GRANT`, `RESERVE`, `COMMIT`, `RELEASE`), khóa nguyên tử chống race condition, idempotency bằng SHA-256 length-prefixed fingerprint, và cơ chế phục hồi reservation quá hạn (`SmartSnapExpiredReservationRecovery`).
- Mặc định tắt (`moneylens.smartsnap.credits.enabled=false`, `gemini-configured=false`), không chạm vào `moneylens_db` thật, không gọi Gemini API, không sửa Android UI hay Finance/Auth.

### Phân loại trạng thái hạng mục

| Trạng thái | Hạng mục |
|---|---|
| **Implemented and tested** | `SmartSnapRequestFingerprint`, `SmartSnapCreditService` (unit tests state machine, idempotency, late response, 403 `CREDITS_EXHAUSTED`, 410 `RESULT_EXPIRED`), `SmartSnapEntitlementInitializer` (unit tests), `SmartSnapCreditProperties`, tương thích khởi động Spring Boot & `AuthService` khi feature disabled (`19/19 PASS`). |
| **Implemented but not tested (runtime DB)** | `SmartSnapCreditRepository` SQL thực thi trực tiếp trên MariaDB 10.4.32, `SmartSnapExpiredReservationRecovery` concurrent DB race, `SmartSnapCreditController` + `SmartSnapCreditExceptionHandler` HTTP end-to-end trên Testcontainers (`SmartSnapCreditMariaDbIntegrationTest` đã viết và biên dịch sạch). |
| **Proposed only** | Bộ migration additive `backend/docs/migrations/smart-snap-credits/*.sql.proposed` (chưa áp dụng lên bất kỳ DB thật nào). |
| **Blocked** | Chạy `SmartSnapCreditMariaDbIntegrationTest` trên Testcontainers `mariadb:10.4.32` do máy hiện tại không có Docker (`docker` CLI / Docker Desktop không tồn tại). |

---

## 2. Initial Repository State

- **Git HEAD:** `6fa0c67` (không tạo commit, không đổi branch, không stash/reset).
- **Uncommitted changes được bảo toàn nguyên vẹn:** Toàn bộ các thay đổi Android/Backend trước đó (bao gồm phần Auto Remote/Local + Offline Sync Queue và các module Finance/Auth) được giữ nguyên không chỉnh sửa.
- **Database thật (`moneylens_db` trên cổng `3306`):** Không thực hiện bất kỳ thao tác ghi hay migration nào.

---

## 3. Exact Files Created and Modified

### Files tạo mới — Migration Proposals
- `backend/docs/migrations/smart-snap-credits/README.md`
- `backend/docs/migrations/smart-snap-credits/smart-snap-credits.preflight.readonly.sql`
- `backend/docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed`
- `backend/docs/migrations/smart-snap-credits/smart-snap-credits.down.sql.proposed`

### Files tạo mới — Backend Source (`backend/src/main/java/com/moneylens/backend/smartsnap/credit/`)
- `SmartSnapCreditConfig.java`
- `SmartSnapCreditProperties.java`
- `SmartSnapRequestStatus.java`
- `SmartSnapLedgerEntryType.java`
- `SmartSnapAnalysisMode.java`
- `SmartSnapCreditException.java`
- `SmartSnapRequestFingerprint.java`
- `SmartSnapCreditRepository.java`
- `SmartSnapEntitlementInitializer.java`
- `SmartSnapCreditService.java`
- `SmartSnapExpiredReservationRecovery.java`
- `SmartSnapCreditController.java`
- `SmartSnapCreditExceptionHandler.java`
- `dto/CreditSummaryResponse.java`
- `dto/CreditLedgerEntryResponse.java`
- `dto/CreditHistoryResponse.java`
- `dto/CreditReservationResult.java`
- `dto/CreditSettlementResult.java`

### Files tạo mới — Targeted Tests (`backend/src/test/java/com/moneylens/backend/smartsnap/credit/`)
- `SmartSnapRequestFingerprintTest.java`
- `SmartSnapCreditServiceUnitTest.java`
- `SmartSnapCreditMariaDbIntegrationTest.java`

### Files chỉnh sửa (tối thiểu)
- `backend/src/main/resources/application.properties` (chỉ thêm 6 dòng cấu hình `moneylens.smartsnap.credits.*`, mặc định `enabled=false`, `gemini-configured=false`).

### Báo cáo tạo mới
- `docs/reports/SS-01-credit-entitlement-foundation-report.md`

---

## 4. Database Schema and Integrity Constraints

Định nghĩa tại `backend/docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed` (MariaDB `10.4.32`, InnoDB, `utf8mb4_unicode_ci`):

1. **`smart_snap_entitlement_grants`**:
   - `UNIQUE (user_id, grant_key)`, `CHECK (grant_key = 'LIFETIME_FREE_10')`, `CHECK (credits_granted = 10)`.
   - `UNIQUE (user_id, grant_id)` hỗ trợ composite FK.
2. **`smart_snap_analysis_requests`**:
   - `UNIQUE (user_id, idempotency_key)`, `UNIQUE (user_id, request_id)`.
   - `CHECK` regex UUID v4 cho `idempotency_key` và `lease_token`; `CHECK` 64-hex cho `request_fingerprint`; `CHECK (result_json IS NULL OR json_valid(result_json))`.
   - Index `(status, lease_expires_at)` cho recovery có giới hạn.
   - Hoãn tham chiếu `snap_id` sang `SS-02P` để không tạo FK thiếu bảo vệ ownership.
3. **`smart_snap_credit_ledger`**:
   - Generated stored column `settlement_slot TINYINT GENERATED ALWAYS AS (CASE WHEN entry_type IN ('COMMIT', 'RELEASE') THEN 1 ELSE NULL END) STORED`.
   - `UNIQUE (request_id, settlement_slot)` cưỡng chế **loại trừ lẫn nhau** giữa `COMMIT` và `RELEASE`.
   - `UNIQUE (grant_id)` và `UNIQUE (request_id, entry_type)`.
   - `CHECK chk_ss_ledger_delta_and_refs` khóa cứng delta (`GRANT:+10`, `RESERVE:-1`, `COMMIT:0`, `RELEASE:+1`) và tính hợp lệ của `grant_id`/`request_id`.
   - **Hiệu chỉnh FK Deletion Behavior:** Cả 3 FK (`user_id`, `(user_id, grant_id)`, `(user_id, request_id)`) đều đặt `ON DELETE CASCADE ON UPDATE RESTRICT` để khi xóa tài khoản / privacy purge (`DELETE FROM users WHERE user_id = ?`) không bị lỗi FK-1451 và không để lại bản ghi mồ côi.

---

## 5. API Contracts

Tất cả endpoint dưới `/api/v1/smart-snap/**` yêu cầu `Authorization: Bearer <JWT>` (kế thừa `SecurityConfig`), trả header `Cache-Control: no-store`, và chỉ dùng `Jwt.getSubject()`:

1. **`GET /api/v1/smart-snap/credits`** (Read-only, không ghi DB):
   - Trả `CreditSummaryResponse` (`entitlementInitialized`, `eligibleForInitialGrant`, `lifetimeGranted`, `remainingCredits`, `reservedCredits`, `usedCredits`, `deepAnalysisAvailable`).
   - Phân biệt rõ tài khoản chưa khởi tạo (`entitlementInitialized=false, eligibleForInitialGrant=true`) với tài khoản đã hết credit.
   - Luôn trả `deepAnalysisAvailable=false` khi `geminiConfigured=false`.
2. **`POST /api/v1/smart-snap/entitlements/initialize`** (Idempotent):
   - Cấp đúng 10 credit 1 lần cho tài khoản `ACTIVE`; gọi lặp trả lại số dư hiện tại.
3. **`GET /api/v1/smart-snap/credits/history?limit=50`** (Bounded):
   - Trả tối đa `maxHistoryLimit` (100) bút toán của riêng tài khoản đang đăng nhập (`items`, `limit`, `hasMore`).
4. **Giới hạn bảo mật:** Không mở bất kỳ endpoint công khai nào cho `reserve`, `commit`, `release`, `recovery`, hay cấp credit tùy ý. Lỗi hết credit dùng `403 CREDITS_EXHAUSTED` qua `SmartSnapCreditExceptionHandler`.

---

## 6. Credit State Machine

- Trạng thái: `RESERVED`, `SUCCEEDED`, `FAILED`, `EXPIRED`, `UNKNOWN_OUTCOME`.
- Mọi trạng thái kết thúc (`isTerminal() == true`) đều bất biến, không bao giờ quay lại `RESERVED`.
- `settleSuccess` kiểm tra đồng thời `request_id`, `user_id`, `status = 'RESERVED'`, `lease_token`, và `lease_expires_at > UTC_TIMESTAMP()` theo đồng hồ DB. Nếu phản hồi đến trễ sau khi lease hết hạn (kể cả trước khi recovery chạy), hệ thống chuyển thẳng sang `EXPIRED` + `RELEASE (+1)` và trả `settledByThisCall = false`.
- `settleFailure` và `settleUnknownOutcome` đều trả lại đúng 1 credit cho user (`RELEASE +1`).

---

## 7. Transaction Locking and Recovery Implementation

- **Thứ tự khóa thống nhất:** `users(user_id) FOR UPDATE` → `smart_snap_analysis_requests` → `smart_snap_credit_ledger` cho mọi thao tác khởi tạo, dự trữ, quyết toán và phục hồi.
- **Không dùng `INSERT IGNORE`:** `SmartSnapEntitlementInitializer` bắt `DuplicateKeyException` tường minh và kiểm tra đối chiếu `existsGrantLedgerEntry`; nếu lệch phát sinh `500 CREDIT_LEDGER_INCONSISTENT` thay vì cấp đúp.
- **Crash recovery (`SmartSnapExpiredReservationRecovery`):** Lấy danh sách ứng viên theo batch (`recoveryBatchSize = 50`) và xử lý từng request trong `REQUIRES_NEW` transaction ngắn, an toàn khi nhiều worker chạy song song hoặc đua với `settleSuccess`.

---

## 8. Idempotency Implementation

- `SmartSnapRequestFingerprint.compute(...)` dùng mã hóa nhị phân **4-byte length-prefixed UTF-8** cho từng trường (`version`, `userId`, `mode`, `sanitizedImageSha256`, `optional ocrHint`, `optional barcodeHint`) rồi băm SHA-256 → loại bỏ hoàn toàn va chạm dấu phân cách (*delimiter collision*).
- Cùng `idempotencyKey` + khác `requestFingerprint` → `409 IDEMPOTENCY_PAYLOAD_MISMATCH`.
- Đang `RESERVED` còn lease → `409 REQUEST_IN_PROGRESS`.
- `SUCCEEDED` còn payload → replay kết quả, 0 trừ thêm; `SUCCEEDED` đã purge payload → `410 RESULT_EXPIRED`, không cấp thêm credit.
- `FAILED`/`EXPIRED`/`UNKNOWN_OUTCOME` → replay lỗi đã ghi, không gọi lại provider.

---

## 9. Targeted Tests — Commands & Actual Results

### Lệnh đã chạy (Unit + Spring Boot Context Compatibility):
```powershell
cd D:\doan2\backend
$env:JAVA_HOME='C:\Users\Tran Huynh Chi\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
.\mvnw.cmd -o -B test "-Dtest=SmartSnapRequestFingerprintTest,SmartSnapCreditServiceUnitTest,AuthServiceTest,MoneylensBackendApplicationTests"
```

### Kết quả thực tế:
- Biên dịch: **171 main source files** + **91 test source files** (gồm cả `SmartSnapCreditMariaDbIntegrationTest`) → **0 errors**.
- `SmartSnapRequestFingerprintTest`: **3/3 PASS** (`0.018s`).
- `SmartSnapCreditServiceUnitTest`: **8/8 PASS** (`0.155s`).
- `AuthServiceTest`: **7/7 PASS** (`5.117s`).
- `MoneylensBackendApplicationTests`: **1/1 PASS** (`14.48s`).
- **Tổng:** `Tests run: 19, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`.

### Lệnh Testcontainers MariaDB 10.4.32 (Chưa chạy được — BLOCKED):
```powershell
.\mvnw.cmd -o -B test -Dmoneylens.mariadb.qa=true -Dtest=SmartSnapCreditMariaDbIntegrationTest
```
- **Lý do BLOCKED:** Máy hiện tại không cài đặt Docker (`docker` not recognized; `C:\Program Files\Docker\Docker\resources\bin\docker.exe` không tồn tại).

---

## 10. Concurrency and Ledger Verification Evidence

- **Mức thiết kế & Unit Test (Đã kiểm chứng):** Logic locking order, conditional lease-expiry rejection, idempotency replay/mismatch/purged, và ledger invariant checks đã được kiểm chứng qua `SmartSnapCreditServiceUnitTest`.
- **Mức thực thi InnoDB + MariaDB 10.4.32 DDL (Chưa chạy do thiếu Docker):** `SmartSnapCreditMariaDbIntegrationTest` đã cài đặt sẵn kiểm thử 8 luồng khởi tạo đồng thời, 15 luồng reserve đồng thời trên 10 credit, kiểm chứng `uq_ss_ledger_req_settlement`, `CHECK` delta, composite FK cross-user và `DELETE FROM users` cascade — cần chạy trên máy có Docker trước khi chuyển sang `DEV-READY` hoàn toàn.

---

## 11. Existing Account & Authentication Compatibility

- **0 dòng sửa đổi** trong `AuthService.java`, `RegistrationOtpService.java`, `SecurityConfig.java`, hoặc bất kỳ module Finance/Transaction nào.
- Khi `moneylens.smartsnap.credits.enabled=false` (mặc định), mọi request Smart Snap trả `503 SMART_SNAP_DISABLED` mà **không truy vấn SQL** (`verifyNoInteractions(repository)` đã PASS); `MoneylensBackendApplicationTests` khởi động thành công không yêu cầu bảng Smart Snap tồn tại.

---

## 12. QA Isolation Evidence

- `SmartSnapCreditMariaDbIntegrationTest` chỉ kích hoạt opt-in khi `-Dmoneylens.mariadb.qa=true`, sử dụng `QaMariaDbSupport.connect(DATABASE, QA_DATABASE)` (từ chối cổng `3306` và mọi schema không khớp `moneylens_(qa|ddl)_[0-9a-f]{32}`).
- Trong toàn bộ quá trình thực hiện SS-01, không có bất kỳ test nào kết nối vào `127.0.0.1:3306/moneylens_db`.

---

## 13. Real Database Preservation

- Không chạy `up.sql.proposed` hay `down.sql.proposed` lên `moneylens_db`.
- Không tạo/sửa/xóa bất kỳ tài khoản hay dữ liệu giao dịch thật nào.

---

## 14. Remaining Issues and Limitations

1. **Docker không có sẵn trên máy hiện tại:** Cần chạy `SmartSnapCreditMariaDbIntegrationTest` trên môi trường có Docker để xác minh thực tế DDL generated column `settlement_slot` và InnoDB concurrency trên `mariadb:10.4.32`.
2. **Scheduled trigger cho `SmartSnapExpiredReservationRecovery`:** Component recovery đã sẵn sàng để gọi theo batch nhưng chưa gắn `@Scheduled` cron cố định (sẽ kích hoạt cùng `SS-03` khi mở luồng Deep Analysis thật).

---

## 15. Proposed Prerequisite for SS-02P

Trước khi bước sang **SS-02P (Backend Scan Transaction Confirm API)**:
1. Xác minh và chạy `SmartSnapCreditMariaDbIntegrationTest` trên môi trường có Docker (đạt 100% PASS trên `mariadb:10.4.32`).
2. Chủ dự án phê duyệt báo cáo `SS-01` và cấp lệnh triển khai riêng cho `SS-02P` (thêm `UNIQUE (user_id, snap_id)` + `client_uuid` trên `snaps` và endpoint `/api/v1/smart-snap/confirm-scan-transaction` hỗ trợ `RECEIPT_SCAN`/`PRODUCT_SCAN`/`BARCODE_SCAN`/`BASKET_SCAN` + gán ví nguyên tử).
