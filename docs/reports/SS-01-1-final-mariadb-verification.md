# BÁO CÁO XÁC MINH CUỐI CÙNG — SS-01.1: FINAL MARIADB INTEGRATION VERIFICATION

**Ngày thực hiện:** `2026-12-05`  
**Workspace:** `D:\doan2`  
**Phạm vi:** Kiểm tra tiền kiểm Docker, rà soát triển khai thực tế SS-01, sửa lỗi đúng đắn phạm vi hẹp và xác minh tích hợp đầy đủ trên MariaDB `10.4.32` cô lập bằng Testcontainers cho toàn bộ 19 tiêu chí nghiệm thu của **MoneyLens Smart Snap AI V2 — SS-01**.  
**Kết luận:** **`DEV-READY`**  
*(Toàn bộ 19/19 tiêu chí nghiệm thu, DDL đề xuất `up`/`down`/preflight, tương tranh InnoDB, cô lập xuyên tài khoản, phục hồi lease quá hạn và chế độ tắt tính năng khi chưa có schema đã được xác minh trực tiếp trên MariaDB `10.4.32` cô lập — 23/23 kiểm thử Smart Snap PASS, 0 lỗi, 0 bỏ qua; cộng thêm 8/8 kiểm thử tương thích Auth/Context đã xác minh trước đó.)*

---

## 1. Bằng chứng tiền kiểm Docker (Docker Preflight Evidence)

Kiểm tra trực tiếp đường dẫn Docker Desktop đã cài đặt trên máy (`$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe`) và chỉ bổ sung vào `PATH` của tiến trình hiện tại (không cài lại, không xóa container/image, không sửa cấu hình hệ thống vĩnh viễn):

- **Đường dẫn thực thi:** `C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe` (`Exists: True`)
- **Docker CLI:** `Docker version 29.7.2, build a7dcaa6`
- **Docker Context hiện hành:** `desktop-linux` (`npipe:////./pipe/dockerDesktopLinuxEngine`, kèm `default` `npipe:////./pipe/docker_engine`)
- **Docker Engine & Linux Container Mode:** `ServerVersion=29.7.2 | OSType=linux | Architecture=x86_64 | OperatingSystem=Docker Desktop`
- **Tương thích Testcontainers:** `Testcontainers 2.0.5` kết nối thành công qua local Npipe (`npipe:////./pipe/docker_engine`), `API Version: 1.55`, `Ryuk 0.14.0` khởi chạy và dọn dẹp container tự động khi kết thúc JVM.
- **Image MariaDB sẵn có cục bộ:** `mariadb:10.4.32` (`IMAGE ID: ee75c0457ab1`, `530MB`).

---

## 2. Phiên bản MariaDB cô lập và Database mục tiêu

Toàn bộ kiểm thử tích hợp được chạy qua `QaMariaDbSupport.connect(DATABASE, QA_DATABASE)` trên container Testcontainers dùng một lần (`withReuse(false)`):

- **Image & Phiên bản thực tế:** `mariadb:10.4.32` (`SELECT VERSION()` xác nhận bắt đầu bằng `10.4.32-MariaDB`).
- **Database cô lập (lần chạy cuối cùng):** `moneylens_qa_c623d0b0907c4bd7b0684461bd0c0f24` (khớp mẫu `moneylens_qa_[0-9a-f]{32}`, xác nhận `DATABASE() != 'moneylens_db'`).
- **Cổng ánh xạ ngẫu nhiên:** `localhost:50379` (xác nhận cổng `!= 3306`; `QaMariaDbSupport.validateTarget` từ chối tuyệt đối cổng `3306` và mọi schema không phải QA).
- **SQL Mode & cờ toàn vẹn:** `NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION`; `@@foreign_key_checks = 1`, `@@unique_checks = 1`, `@@check_constraint_checks = 1`.

---

## 3. Kết quả xác minh Migration DDL đề xuất

Thay vì dùng schema rút gọn chỉ cho test, `SmartSnapCreditMariaDbIntegrationTest` dựng bảng cha `users` đúng cấu trúc đã xác minh (`qa/auth-users-contract.sql`) và trích xuất thực thi trực tiếp khối SQL đề xuất từ:

1. **Pre-migration check (`smart-snap-credits.preflight.readonly.sql`):** Xác nhận bảng `users` tồn tại (`InnoDB`, `utf8mb4_unicode_ci`, đủ cột `user_id`, `account_status`) và cả 3 bảng Smart Snap chưa tồn tại trước khi chạy UP (`COUNT = 0`).
2. **UP migration (`backend/docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed`):** Thực thi thành công 100% trên MariaDB `10.4.32`:
   - Tạo đủ 3 bảng `smart_snap_entitlement_grants`, `smart_snap_analysis_requests`, `smart_snap_credit_ledger` với `ENGINE=InnoDB` và `TABLE_COLLATION=utf8mb4_unicode_ci`.
   - Cột sinh lưu trữ `settlement_slot` được MariaDB xác nhận `STORED GENERATED` qua `information_schema.COLUMNS`.
   - Toàn bộ khóa duy nhất (`uq_ss_grant_user_key`, `uq_ss_req_user_idem`, `uq_ss_ledger_grant`, `uq_ss_ledger_req_type`, `uq_ss_ledger_req_settlement`), khóa ngoại phức hợp (`fk_ss_ledger_grant`, `fk_ss_ledger_req`) và ràng buộc `CHECK` (`chk_ss_ledger_delta_and_refs`, regex UUID v4, SHA-256 64-hex, `json_valid`) hoạt động thực tế.
3. **DOWN migration (`backend/docs/migrations/smart-snap-credits/smart-snap-credits.down.sql.proposed`):** Đã xác minh trong `case19_featureDisabledWithSmartSnapSchemaAbsent_preservesExistingAppBehavior` — xóa sạch đúng 3 bảng Smart Snap (`COUNT = 0`), giữ nguyên bảng `users` và toàn bộ dữ liệu người dùng hiện có, sau đó áp dụng lại `up.sql.proposed` sạch sẽ.

---

## 4. Lệnh kiểm thử chính xác và kết quả thực tế

### Lệnh chạy thực tế (sau khi áp dụng các bản sửa lỗi đúng đắn và bổ sung test thiếu):

```powershell
Set-Location D:\doan2\backend
$dockerBin = Join-Path $env:LOCALAPPDATA 'Programs\DockerDesktop\resources\bin'
if (Test-Path (Join-Path $dockerBin 'docker.exe')) {
    $env:Path = "$dockerBin;$env:Path"
}
$env:JAVA_HOME = 'C:\Users\Tran Huynh Chi\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -o -B test "-Dmoneylens.mariadb.qa=true" "-Dtest=SmartSnapRequestFingerprintTest,SmartSnapCreditServiceUnitTest,SmartSnapCreditMariaDbIntegrationTest"
```

### Tổng hợp số liệu kiểm thử thực tế:

| Bộ kiểm thử | Passed | Failed | Errors | Skipped | Thời gian |
|---|---:|---:|---:|---:|---:|
| `SmartSnapCreditMariaDbIntegrationTest` (MariaDB `10.4.32` Testcontainers) | **11** | 0 | 0 | 0 | `35.62 s` |
| `SmartSnapCreditServiceUnitTest` | **9** | 0 | 0 | 0 | `0.573 s` |
| `SmartSnapRequestFingerprintTest` | **3** | 0 | 0 | 0 | `0.017 s` |
| **Tổng lần chạy SS-01.1** | **23** | **0** | **0** | **0** | **50.705 s (`BUILD SUCCESS`)** |

*(Các kiểm thử không liên quan đã xác minh trong SS-01 trước đó không lặp lại thừa: `AuthServiceTest` 7/7 PASS, `MoneylensBackendApplicationTests` 1/1 PASS.)*

---

## 5. Bao phủ chi tiết 19 tiêu chí nghiệm thu (Acceptance Cases Coverage)

| # | Tiêu chí nghiệm thu bắt buộc | Phương thức kiểm thử MariaDB 10.4.32 | Kết quả & bằng chứng DB đã xác minh |
|---:|---|---|---|
| 1 | Cấp đúng 1 lần 10 credit ban đầu | `cases1To3_initialGrantOnce_repeatedAndConcurrentInit_andReadOnlyGetCredits` | 1 bản ghi `smart_snap_entitlement_grants` (`LIFETIME_FREE_10`, `10`), 1 bút toán `GRANT (+10)`, `SUM(delta)=10`. |
| 2 | Khởi tạo lặp lại và đồng thời | `cases1To3_initialGrantOnce_repeatedAndConcurrentInit_andReadOnlyGetCredits` | 8 luồng song song đều nhận `remainingCredits=10`; sau khi tiêu 1 credit, gọi lặp `POST /entitlements/initialize` trả `lifetimeGranted=10, remainingCredits=9`, vẫn chỉ có đúng 1 `GRANT`. |
| 3 | `GET /credits` chỉ đọc | `cases1To3_initialGrantOnce_repeatedAndConcurrentInit_andReadOnlyGetCredits` | HTTP `200`, `Cache-Control: no-store`, `entitlementInitialized=false`, `eligibleForInitialGrant=true`, `0` dòng trong `grants` và `ledger`; `GET /credits/history?limit=2` trả giới hạn `hasMore=true`; chưa xác thực trả `401`. |
| 4 | Từ chối tài khoản không đủ điều kiện | `case4_ineligibleAccounts_lockedAndDeleted_rejectedOnInitAndReserve` | `LOCKED` & `DELETED` bị từ chối `403 ACCOUNT_INELIGIBLE` khi khởi tạo (`0` grant); tài khoản đang `ACTIVE` đã cấp rồi bị chuyển sang `LOCKED` bị từ chối `403 ACCOUNT_INELIGIBLE` khi reserve (`0` request mới, số dư giữ nguyên `10`). |
| 5 | 15 yêu cầu reserve đồng thời trên 10 credit | `case5_fifteenConcurrentReservationsAgainstTenCredits_neverOverspends` | Đúng `10` `RESERVED_NEW`, đúng `5` `403 CREDITS_EXHAUSTED`; DB lưu đúng `1 GRANT (+10)`, `10 RESERVE (-1)`, `SUM(delta)=0`, `10` request `RESERVED`, `remaining=0, reserved=10, used=0`. |
| 6 | Quyết toán thành công tiêu thụ đúng 1 credit | `cases6To8_successFailureUnknownSettlement_andDuplicateSettlementImmutability` | `settleSuccess` chuyển `SUCCEEDED`, `settledByThisCall=true`, DB có đúng `1 RESERVE (-1)` + `1 COMMIT (0)`, `0 RELEASE`, `remaining=9, used=1, reserved=0`. |
| 7 | Quyết toán thất bại & không rõ kết quả hoàn trả đúng 1 credit | `cases6To8_successFailureUnknownSettlement_andDuplicateSettlementImmutability` | `settleFailure` → `FAILED` + `RELEASE (+1)`; `settleUnknownOutcome` → `UNKNOWN_OUTCOME` + `RELEASE (+1)`; cả hai đều khôi phục số dư về `9`. |
| 8 | Quyết toán trùng lặp không làm thay đổi số dư lần nữa | `cases6To8_successFailureUnknownSettlement_andDuplicateSettlementImmutability` | Gọi lặp `settleSuccess`, gọi `settleFailure` trên request đã `SUCCEEDED`, gọi lặp `settleFailure` & `settleUnknownOutcome` đều trả `settledByThisCall=false`, giữ nguyên trạng thái và không chèn thêm bút toán sổ cái. |
| 9 | CSDL từ chối đồng thời `COMMIT` và `RELEASE` | `cases9To11_dbConstraintsRejectDualSettlementInvalidDeltasAndCrossAccountRefs` | Chèn `RELEASE` sau `COMMIT` và chèn `COMMIT` sau `RELEASE` đều bị MariaDB từ chối bằng mã lỗi **`1062`** (`uq_ss_ledger_req_settlement` dựa trên `settlement_slot`). |
| 10 | CSDL từ chối delta sổ cái không hợp lệ | `cases9To11_dbConstraintsRejectDualSettlementInvalidDeltasAndCrossAccountRefs` | Chèn `RESERVE -5`, `GRANT +20`, `COMMIT -1`, `RELEASE +2`, và `RESERVE` kèm đồng thời `request_id` + `grant_id` đều bị MariaDB từ chối bằng mã lỗi **`4025`** (`chk_ss_ledger_delta_and_refs`). |
| 11 | CSDL từ chối tham chiếu xuyên tài khoản | `cases9To11_dbConstraintsRejectDualSettlementInvalidDeltasAndCrossAccountRefs` | Chèn sổ cái với `userB` trỏ vào `request_id` chưa quyết toán của `userA` bị từ chối mã **`1452`** (`fk_ss_ledger_req`); trỏ vào `grant_id` của `userC` bị từ chối mã **`1452`** (`fk_ss_ledger_grant`); gọi service xuyên user trả `404 ANALYSIS_REQUEST_NOT_FOUND`. |
| 12 | Thành công trễ sau khi hết lease (trước khi recovery chạy) không thể thành `SUCCEEDED` | `case12_lateSuccessAfterLeaseExpiry_beforeRecoveryRuns_cannotBecomeSucceeded` | Hết hạn `lease_expires_at` theo `UTC_TIMESTAMP()` của MariaDB; token sai bị chặn `409 INVALID_LEASE_TOKEN`; `settleSuccess` trễ với đúng token trả `settledByThisCall=false, EXPIRED`, DB lưu `EXPIRED` + `1 RELEASE (+1)`, `0 COMMIT`, `remaining=10`, recovery sau đó trả `0`. |
| 13 | Quyết toán đồng thời và phục hồi hết hạn tạo đúng 1 kết quả kết thúc | `case13_concurrentSettlementAndExpirationRecovery_produceExactlyOneTerminalOutcome` | 5 lượt đua `settleSuccess` vs `recovery`, 5 lượt đua `settleFailure` vs `recovery`, và đua `settleSuccess` vs `settleFailure` trên lease còn hạn: mỗi request có đúng `1` trạng thái kết thúc, đúng `1` bút toán quyết toán (`COMMIT` hoặc `RELEASE`), không deadlock/ngoại lệ. |
| 14 | Phát lại request bền vững sau khi khởi động lại dịch vụ | `cases14To17_persistentReplayAfterRestart_mismatch_terminalImmutability_andPurgedResult` | Khởi tạo mới hoàn toàn `SmartSnapCreditService` + `SmartSnapCreditRepository` (không chia sẻ bộ nhớ trong): phát lại `SUCCEEDED` trả `REPLAYED_SUCCESS` kèm JSON gốc; phát lại `FAILED` trả `REPLAYED_FAILURE`, không trừ thêm credit. |
| 15 | Cùng `idempotency_key` nhưng khác `request_fingerprint` bị từ chối | `cases14To17_persistentReplayAfterRestart_mismatch_terminalImmutability_andPurgedResult` | Trả `409 IDEMPOTENCY_PAYLOAD_MISMATCH`, không tạo bản ghi request/ledger mới, số dư không đổi. |
| 16 | Request ở trạng thái kết thúc không thể mở lại | `cases14To17_persistentReplayAfterRestart_mismatch_terminalImmutability_andPurgedResult` | Phát lại / gọi lại trên `SUCCEEDED`, `FAILED`, `EXPIRED`, `UNKNOWN_OUTCOME` giữ nguyên trạng thái kết thúc và số lượng dòng DB, không quay lại `RESERVED`. |
| 17 | Kết quả thành công đã purge không cấp phát credit mới | `cases14To17_persistentReplayAfterRestart_mismatch_terminalImmutability_andPurgedResult` | `purgeResultPayload` đặt `result_json = NULL, result_purged_at = UTC_TIMESTAMP()`; gọi lại cùng khóa idempotency trả `410 RESULT_EXPIRED`, số dư và số dòng request/ledger không thay đổi. |
| 18 | Xóa tài khoản / privacy purge không để lại dữ liệu credit mồ côi | `case18_accountDeletionAndPrivacyPurge_leavesNoOrphanedCreditData` | `DELETE FROM users WHERE user_id = userA` thành công sạch sẽ (không lỗi FK-1451), còn `0` dòng cho `userA` trên cả 3 bảng Smart Snap; dữ liệu `userB` còn nguyên vẹn (`remaining=9`). |
| 19 | Tắt tính năng khi chưa có schema Smart Snap không làm hỏng ứng dụng hiện có | `case19_featureDisabledWithSmartSnapSchemaAbsent_preservesExistingAppBehavior` | Sau khi chạy `down.sql.proposed` (cả 3 bảng Smart Snap vắng mặt), khởi động Spring Boot `MoneylensBackendApplication` với `enabled=false` trên MariaDB cô lập: `POST /api/auth/register` thành công; cả 3 endpoint Smart Snap trả `503 SMART_SNAP_DISABLED`; `recoverExpiredReservations()` trả `0` không truy vấn bảng vắng mặt. |

---

## 6. Bằng chứng sổ cái và tính tương tranh (Persisted Ledger & Concurrency Evidence)

- **Thứ tự khóa thống nhất trên InnoDB:** Mọi đường ghi (`initializeForUser`, `reserveCredit`, `settleSuccess`, `settleFailure`, `settleUnknownOutcome`, `purgeResultPayload`, `recoverSingle`) đều khóa `users(user_id) FOR UPDATE` trước tiên, sau đó `smart_snap_analysis_requests`, cuối cùng ghi `smart_snap_credit_ledger` → không ghi nhận bất kỳ deadlock nào trong 8 luồng khởi tạo đồng thời, 15 luồng reserve đồng thời và 11 lượt đua quyết toán/phục hồi.
- **Bất biến sổ cái sau tương tranh 15-vs-10:** `COUNT(GRANT) = 1`, `COUNT(RESERVE) = 10`, `COUNT(COMMIT) = 0`, `COUNT(RELEASE) = 0`, `SUM(delta) = 0`, `COUNT(requests) = 10`.
- **Cưỡng chế mức CSDL xác nhận bằng mã lỗi MariaDB thực tế:** `1062` (`uq_ss_ledger_req_settlement`), `4025` (`chk_ss_ledger_delta_and_refs`), `1452` (`fk_ss_ledger_req` và `fk_ss_ledger_grant`).

---

## 7. Các lỗi / điểm yếu phát hiện trong rà soát và đã khắc phục

### Lỗi 1 — Ranh giới 1 giây đồng hồ DB (`UTC_TIMESTAMP()`) và bảo vệ token trong `SmartSnapCreditService.settleSuccess`
- **Nguyên nhân gốc:** `settleSuccess` đọc `lease_expired` tại câu `SELECT ... FOR UPDATE`, sau đó chạy `UPDATE ... WHERE lease_expires_at > UTC_TIMESTAMP()`. Nếu đồng hồ MariaDB nhảy qua mốc hết hạn giữa 2 câu lệnh, `UPDATE` ảnh hưởng `0` dòng nhưng cờ `existing.leaseExpiredByDbClock()` từ `SELECT` trước đó vẫn là `false` → ném nhầm `409 INVALID_LEASE_TOKEN` thay vì hết hạn & hoàn credit. Đồng thời, nếu caller gửi sai `leaseToken` khi lease đã hết hạn, nhánh cũ vẫn chuyển trạng thái mà không từ chối token sai.
- **Khắc phục:** Kiểm tra `!existing.leaseToken().equals(leaseToken)` trước để từ chối ngay `409 INVALID_LEASE_TOKEN` khi token sai; khi token khớp mà `updated == 0`, gọi trực tiếp `transitionExpiredReservation(...)` đối chiếu `UTC_TIMESTAMP()` hiện thời và chỉ ghi `RELEASE (+1)` + trả `EXPIRED` khi `expired == 1`.
- **Trước / Sau:** Trước: lỗi biên 1 giây ném `INVALID_LEASE_TOKEN`, token sai khi hết hạn vẫn tự chuyển `EXPIRED`. Sau: xác minh bằng cả unit test mới (`settleSuccess_handlesClockBoundaryExpiryAndRejectsMismatchedLeaseToken`) và MariaDB integration test (`case12`).

### Lỗi 2 — Cô lập giao dịch MariaDB (`REPEATABLE READ` mặc định trên giao dịch ghi)
- **Nguyên nhân gốc:** Các phương thức ghi trong `SmartSnapCreditService`, `SmartSnapEntitlementInitializer` và `SmartSnapExpiredReservationRecovery` dùng `@Transactional` mặc định (kế thừa `REPEATABLE READ` của InnoDB). Nếu một giao dịch bao ngoài đã mở read view trước khi khóa `users(user_id) FOR UPDATE`, hoặc trong nhánh `catch (DuplicateKeyException)` của `SmartSnapEntitlementInitializer`, câu `SELECT` không khóa (`findLifetimeGrant`, `readBalanceSnapshot`) có thể đọc snapshot cũ; đồng thời `REPEATABLE READ` tăng khóa gap/next-key trên chỉ mục phụ khi nhiều người dùng ghi đồng thời.
- **Khắc phục:** Chỉ định tường minh `@Transactional(isolation = Isolation.READ_COMMITTED)` cho toàn bộ phương thức ghi (`initializeForUser`, `reserveCredit`, `reserveCreditWithLease`, `settleSuccess`, `settleFailure`, `settleUnknownOutcome`, `purgeResultPayload`, và `ISOLATION_READ_COMMITTED` trong `requiresNewTx` của `SmartSnapExpiredReservationRecovery`), giữ tường minh `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)` cho các phương thức chỉ đọc (`getCreditSummary`, `getCreditHistory`) để đảm bảo nhất quán đa truy vấn không khóa.
- **Trước / Sau:** Đảm bảo mọi truy vấn đọc số dư/grant ngay sau `users(user_id) FOR UPDATE` luôn thấy dữ liệu đã commit mới nhất; toàn bộ 11/11 bài kiểm thử tích hợp MariaDB và 9/9 unit test đều PASS.

### Lỗi 3 — Che khuất kiểm chứng khóa ngoại phức hợp trong bộ test tích hợp ban đầu
- **Nguyên nhân gốc:** Trong `SmartSnapCreditMariaDbIntegrationTest` ban đầu, kiểm thử xuyên tài khoản chèn `RESERVE` cho `request_id` đã có `RESERVE` và chỉ kiểm tra `DataIntegrityViolationException` chung — thực tế MariaDB bắn lỗi `1062` (`uq_ss_ledger_req_type`) trước khi tới khóa ngoại `fk_ss_ledger_req` (`1452`).
- **Khắc phục:** Khẳng định chính xác mã lỗi MariaDB (`assertSqlError`) và dùng `request_id` chưa có `COMMIT` cùng `grant_id` chưa có `GRANT` ledger để chứng minh trực tiếp cả `fk_ss_ledger_req` và `fk_ss_ledger_grant` thực sự bắn mã lỗi `1452`.

---

## 8. Danh sách tệp đã chỉnh sửa trong SS-01.1

Chỉ sửa tối thiểu 5 tệp trong phạm vi Smart Snap Credit Foundation (không sửa Auth, Finance, Android UI, `application.properties`, hay migration SQL):

1. `backend/src/main/java/com/moneylens/backend/smartsnap/credit/SmartSnapCreditService.java`
2. `backend/src/main/java/com/moneylens/backend/smartsnap/credit/SmartSnapEntitlementInitializer.java`
3. `backend/src/main/java/com/moneylens/backend/smartsnap/credit/SmartSnapExpiredReservationRecovery.java`
4. `backend/src/test/java/com/moneylens/backend/smartsnap/credit/SmartSnapCreditServiceUnitTest.java`
5. `backend/src/test/java/com/moneylens/backend/smartsnap/credit/SmartSnapCreditMariaDbIntegrationTest.java`

Và tạo mới báo cáo này:
- `docs/reports/SS-01-1-final-mariadb-verification.md`

---

## 9. Hạn chế còn lại (Remaining Limitations)

1. **Migration DDL vẫn ở trạng thái đề xuất (`*.sql.proposed`):** Chưa áp dụng lên `moneylens_db` thật; chỉ triển khai khi có bản sao lưu đã xác minh và phê duyệt phát hành riêng.
2. **Chưa gắn lịch nền `@Scheduled` cho `SmartSnapExpiredReservationRecovery`:** Thành phần recovery đã được xác minh chạy an toàn theo batch và tương tranh trên MariaDB `10.4.32`, nhưng lịch tự động sẽ chỉ kích hoạt ở giai đoạn mở luồng Deep Analysis (`SS-03`) khi `enabled=true`.
3. **Chưa tích hợp Gemini API / `SS-02P`:** Theo đúng phạm vi `SS-01.1`, `moneylens.smartsnap.credits.enabled=false` và `gemini-configured=false` được giữ nguyên mặc định.

---

## 10. Bảo toàn Database thật (Real Database Preservation)

- Không thực hiện bất kỳ kết nối, migration, truy vấn ghi hay đột biến tài khoản nào lên `127.0.0.1:3306/moneylens_db`.
- Mọi thao tác MariaDB trong suốt SS-01.1 đều được cách ly hoàn toàn trong container Testcontainers tạm thời (`localhost:50379/moneylens_qa_c623d0b0907c4bd7b0684461bd0c0f24`) và đã bị Ryuk hủy tự động sau khi kết thúc.

---

## 11. Trạng thái Git cuối cùng (Final Git State)

- **Branch / HEAD:** `main...origin/main` tại commit `6fa0c67`.
- **Không thực hiện:** `git commit`, `push`, `reset`, `clean`, `stash`, `checkout`, `restore`.
- **Bảo toàn công việc chưa commit:** Toàn bộ các thay đổi chưa commit trước đó ở Android (`app/...`) và Backend (`auth`, `finance`, `wallet`, `budget`, `savings`, `transaction`, `smartsnap`, `docs`) được giữ nguyên vẹn.

---

## 12. Kết luận

**Trạng thái SS-01 / SS-01.1:** **`DEV-READY`**

Toàn bộ yêu cầu nghiệm thu cốt lõi của nền tảng Credit & Entitlement cho MoneyLens Smart Snap AI V2 đã được xác minh đầy đủ bằng bằng chứng thực thi thực tế trên MariaDB `10.4.32` cô lập và bộ unit test (`23/23 PASS`, `0 Failures`, `0 Errors`, `0 Skipped`).

**ĐÃ DỪNG SAU SS-01.1 — Chưa tự động chuyển sang SS-02P. Chờ phê duyệt của chủ dự án.**
