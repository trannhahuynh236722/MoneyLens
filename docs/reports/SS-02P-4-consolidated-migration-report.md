# BÁO CÁO NGHIỆM THU — SS-02P.4: CONSOLIDATED LOCAL DATABASE MIGRATION

**Ngày thực hiện:** `2026-12-05`  
**Workspace:** `D:\doan2`  
**Target database:** `127.0.0.1:3306/moneylens_db` (`MariaDB 10.4.32-MariaDB`)  
**Final Verdict:** **`MIGRATION-PASS — READY FOR SS-02`**

---

## 1. Tóm tắt điều hành (Executive Summary)

Đợt triển khai hợp nhất **SS-02P.4** đã hoàn tất áp dụng tuần tự hai nhóm migration nền tảng đã được phê duyệt lên `moneylens_db` (`MariaDB 10.4.32`) trong cửa sổ dừng toàn bộ writer:
1. **`smart-snap-credits` (SS-01):** Tạo 3 bảng `smart_snap_entitlement_grants`, `smart_snap_analysis_requests`, `smart_snap_credit_ledger`.
2. **`smart-snap-tx-link` (SS-02P):** Mở rộng `snaps` thêm 2 cột (`client_uuid`, `image_storage_mode`) + 2 unique indexes + 1 CHECK constraint, và tạo 2 bảng `smart_snap_transaction_links`, `smart_snap_scan_confirm_idempotency`.

Toàn bộ pre-migration gate, local-development receipt & second copy theo ngoại lệ đã phê duyệt tại Mục 2, diễn tập QA cô lập dưới `sql_mode` thực tế của source, triển khai từng bước lên `moneylens_db`, kiểm tra hậu kiểm `29` bảng / `299` cột / `47` nhóm khóa ngoại (`0` orphan) và bảo toàn nguyên vẹn `33/33` bản ghi gốc đều đạt **`PASS`**. Toàn bộ các cờ tính năng Smart Snap vẫn giữ **`false`**.

---

## 2. Backup Freshness & Local-Development Recovery Acceptance

### 2.1. Độ tươi của bản backup (Backup Freshness)
- **Thư mục backup đã nghiệm thu (`SS-02P.3B.2C`):**  
  `D:\MoneyLens-private-backups\moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5`
- **Báo cáo tham chiếu:** [SS-02P-3B-2-backup-account-and-recovery-report.md](file:///D:/doan2/docs/reports/SS-02P-3B-2-backup-account-and-recovery-report.md) (`BACKUP-AND-RESTORE-PASS`)
- **Kiểm tra trước migration (Pre-Migration Gate):**
  - `moneylens.sql` SHA-256: `63162F27A7DBD20835462EBB89601AC032B46DD2445A0DCA9DDB5C762B37FA57` (**KHỚP** trước & sau migration)
  - `data-baseline.sql` SHA-256: `EC0F8C9A5095EA848434FFC3CA77524C896CB564894D4E2D6C664FF27C9B7E48` (**KHỚP** trước & sau migration)
  - Live `mysqldump.exe` deterministic data SHA-256 từ `moneylens_db` trước khi chạy `UP` (chuẩn hóa LF `12,350 bytes`): `EC0F8C9A5095EA848434FFC3CA77524C896CB564894D4E2D6C664FF27C9B7E48` → **KHỚP 100%, không có drift dữ liệu**.
  - `24/24` bảng gốc, `33/33` bản ghi, `13/13` metadata sections, `249` cột, `141` index metadata rows, `36` FKs (`7` composite), `43` CHECK constraints, `0` orphan records, thời lượng restore đo được `24.939 seconds`.

### 2.2. Local-Development Exception, Second Copy & Recovery Receipt
- **Cơ sở phê duyệt:** Mục 2 của prompt `SS-02P.4` phê duyệt rõ ràng phạm vi **local-development migration recovery** sử dụng bản backup ngày `2026-12-05` và quy trình ngoại lệ đã thiết kế (không giả mạo bằng chứng, không sửa runbook).
- **Bản sao thứ hai được tạo mới (ACL-protected, ngoài Git):**
  - Thư mục: `C:\Users\Tran Huynh Chi\MoneyLens-private-recovery-copy-fef59a97a2a4462a9ef92db517eb4f19`
  - Quyền truy cập: Tắt kế thừa ACL (`AreAccessRulesProtected = true`), chỉ cấp `FullControl` cho chủ sở hữu hiện tại và `NT AUTHORITY\SYSTEM`.
  - Xác minh SHA-256: **7/7 file** (`moneylens.sql`, `moneylens.sql.sha256`, `data-baseline.sql`, `manifest.json`, `dump-errors.private.log`, `source-verification.private.tsv`, `qa-verification.private.tsv`) đều khớp SHA-256 nguyên bản 100%.
  - Mã hóa EFS: `EFS unavailable for one or more files; ACL-protected copy, encryption not claimed` (`efsFailures = 7`, ghi nhận trung thực).
  - Ràng buộc vật lý: `samePhysicalSsdAsOriginal = true`, `physicalDiskIndependent = false`, `productionDisasterRecoveryAccepted = false` (`C:\` và `D:\` cùng thuộc `Disk 0` NVMe SSD).
- **Recovery Receipt:**
  - Tạo mới: `D:\MoneyLens-private-backups\moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5\restore-verification.receipt.json`
  - Kiểm định tự động bằng hàm `Resolve-VerifiedBackupReceipt` trong [reset-moneylens-app-password.ps1](file:///D:/doan2/backend/reset-moneylens-app-password.ps1): **`PASS`** (cả chỉ định đường dẫn trực tiếp lẫn tự động chọn receipt mới nhất).

---

## 3. Migration Discovery & Checksums

Không có bảng lịch sử migration (`flyway*`, `liquibase*`, `*migration*`) trên `moneylens_db` và không tự tạo bảng lịch sử không thuộc thiết kế; toàn bộ artifact được kiểm toán và ghi nhận checksum SHA-256 nguyên bản (không chỉnh sửa bất kỳ file DDL nào):

| Nhóm | Vai trò | Tệp | SHA-256 |
|---|---|---|---|
| **SS-01 (`smart-snap-credits`)** | Preflight | [smart-snap-credits.preflight.readonly.sql](file:///D:/doan2/backend/docs/migrations/smart-snap-credits/smart-snap-credits.preflight.readonly.sql) | `1095B7F4F143B41234D9793C1188713C427F7224EB9D5FF983300A62ACE9A64E` |
| **SS-01 (`smart-snap-credits`)** | **UP** | [smart-snap-credits.up.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed) | `9643A626E2CB9D76AB1D0F27A425090193D0B529D8DB0D47721A9622CC462677` |
| **SS-01 (`smart-snap-credits`)** | DOWN | [smart-snap-credits.down.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-credits/smart-snap-credits.down.sql.proposed) | `887CC49FE609F2C4D2A879D2C018E0E223A8270A22316D4DFC1ECAB50B0432B9` |
| **SS-02P (`smart-snap-tx-link`)** | Preflight | [smart-snap-tx-link.preflight.readonly.sql](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql) | `18C340CF96CD011C3708E3B86FD70D7B6E553C813E3FAB3CB0FBE2B0E5BC5547` |
| **SS-02P (`smart-snap-tx-link`)** | **UP** | [smart-snap-tx-link.up.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed) | `0815CE439EF36785EA5C2C75117DD7144A07E8D4722B0473AF25CF7D121861FD` |
| **SS-02P (`smart-snap-tx-link`)** | DOWN | [smart-snap-tx-link.down.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed) | `0C76E34E73AEA387DBBB2CADB37AA77B8A39E95990C718240BB6EE43F840D72C` |

---

## 4. Migration Execution Order & Compatibility

### 4.1. Thứ tự phụ thuộc và triển khai thực tế
1. **Bước 1 — `smart-snap-credits.up.sql.proposed`:**
   - Phụ thuộc duy nhất `users (user_id BIGINT(20) NOT NULL PRIMARY KEY)`.
   - Tạo theo thứ tự: `smart_snap_entitlement_grants` → `smart_snap_analysis_requests` → `smart_snap_credit_ledger`.
   - `exitCode = 0`, `stderr` rỗng.
   - Kiểm tra trung gian ngay sau Bước 1: `27` bảng (`+3`), `278` cột (`+29`), `41` FKs (`+5`), `50` CHECKs (`+7`), `users=2, categories=20, password_resets=8, pending_registrations=3, snaps=0, transactions=0`, các bảng mới `0` dòng.
2. **Bước 2 — `smart-snap-tx-link.up.sql.proposed`:**
   - Phụ thuộc `users`, `snaps` (`10` cột, `fk_snaps_user`), `transactions (uq_transactions_user_tx)`.
   - Chạy theo thứ tự: `ALTER TABLE snaps` (thêm `client_uuid`, `image_storage_mode`, `uq_snaps_user_snap`, `uq_snaps_user_client_uuid`, `chk_snaps_client_uuid`) → `CREATE TABLE smart_snap_transaction_links` → `CREATE TABLE smart_snap_scan_confirm_idempotency`.
   - `exitCode = 0`, `stderr` rỗng.
- **Lưu ý implicit commit:** Toàn bộ lệnh `CREATE TABLE` và `ALTER TABLE` trên MariaDB `10.4.32` gây implicit commit và không thể rollback bằng `ROLLBACK`; cả 2 bước thực thi thành công trọn vẹn nên không cần dùng `DOWN` hoặc restore.

### 4.2. Targeted QA Rehearsal & Bằng chứng QA tái sử dụng
- **Bằng chứng tái sử dụng (không chạy lại thừa toàn bộ suite):**
  - **SS-01.1** ([SS-01-1-final-mariadb-verification.md](file:///D:/doan2/docs/reports/SS-01-1-final-mariadb-verification.md)): **23/23 PASS** (`11` MariaDB 10.4.32 integration + `9` service unit + `3` fingerprint) cho toàn bộ 19 tiêu chí credit/entitlement (`10` lượt lifetime miễn phí không reset tháng, `reserve/commit/release`, lease recovery, composite ownership FK, account delete CASCADE, flag OFF khi vắng schema).
  - **SS-02P.2** ([SS-02P-scan-transaction-foundation-report.md](file:///D:/doan2/docs/reports/SS-02P-scan-transaction-foundation-report.md)): **15/15 PASS** (`5` nhóm MariaDB 10.4.32 integration + `7` service unit + `3` fingerprint) cho scan link 1-1, `client_uuid`, idempotency độc lập, bảo toàn `MANUAL` transaction và flag OFF khi vắng schema.
- **Targeted QA Rehearsal bổ sung (`SS-02P.4`) trên container Docker cô lập mới hoàn toàn (`moneylens-qa-rehearsal-32b5a81dfd18`, `mariadb:10.4.32`, dữ liệu giả lập, không đụng container restore `moneylens-restore-be508a25b03746f29ad28c3e84a7951b`):**
  - Cưỡng chế đúng `sql_mode` thực tế của source: `NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION`, `foreign_key_checks=1`, `unique_checks=1`, `check_constraint_checks=1`.
  - Xác nhận cả hai nhóm migration cùng tồn tại (`6` bảng nền giả lập + `5` bảng Smart Snap = `11` bảng, `snaps` `10 -> 12` cột), preflight nhóm 2 sạch sau khi áp nhóm 1.
  - Dữ liệu giả lập (`2` users, `2` categories, `1` wallet, `1` giao dịch `MANUAL`, `1` bản ghi `snaps` `PENDING`) được bảo toàn 100% (`client_uuid=NULL`, `image_url=NULL`, `image_storage_mode='METADATA_ONLY'`).
  - Xác nhận từ chối ở tầng DB dưới `sql_mode` thực tế: `chk_ss_grant_credits` bắn lỗi **`4025`**, khóa ngoại xuyên tài khoản `fk_sstl_tx` bắn lỗi **`1452`**.
  - Xác nhận hoàn nguyên `DOWN -> UP` hai nhóm theo thứ tự ngược (`tx-link.down` → `credits.down` → `0` bảng Smart Snap, `snaps` về `10` cột, dữ liệu giả lập còn nguyên) rồi áp lại (`credits.up` → `tx-link.up` → `5` bảng Smart Snap, `snaps` `12` cột). Container rehearsal đã được dọn sạch (`docker rm -f`).

---

## 5. Schema Before / After & Data Preservation trên `moneylens_db`

### 5.1. Biến đổi Schema thực tế (đo trực tiếp từ `information_schema`)

| Chỉ số (`moneylens_db`) | Trước migration (`SS-02P.3B.2C`) | Sau Bước 1 (`credits`) | Sau Bước 2 (`tx-link` — Hiện tại) | Chênh lệch |
|---|---:|---:|---:|---:|
| **Base tables (`InnoDB`)** | `24` | `27` | **`29`** | `+5` |
| **Tổng số cột toàn DB** | `249` | `278` | **`299`** | `+50` |
| **Số cột bảng `snaps`** | `10` | `10` | **`12`** | `+2` (`client_uuid`, `image_storage_mode`) |
| **Index metadata rows (`STATISTICS`)** | `141` | — | **`188`** | `+47` |
| **Foreign keys (`REFERENTIAL_CONSTRAINTS`)** | `36` | `41` | **`47`** | `+11` |
| **Composite Foreign Keys** | `7` | `9` | **`13`** | `+6` |
| **CHECK Constraints** | `43` | `50` | **`58`** | `+15` |

**Chi tiết 5 bảng mới (đều `InnoDB`, `utf8mb4_unicode_ci`, `0` dòng):**
- `smart_snap_entitlement_grants` (`6` cột, PK `grant_id`, UK `(user_id, grant_key)`, UK `(user_id, grant_id)`, FK `fk_ss_grant_user`, 2 CHECKs)
- `smart_snap_analysis_requests` (`15` cột, PK `request_id`, UK `(user_id, idempotency_key)`, UK `(user_id, request_id)`, 2 indexes, FK `fk_ss_req_user`, 4 CHECKs)
- `smart_snap_credit_ledger` (`8` cột, cột sinh `settlement_slot STORED GENERATED`, PK `ledger_id`, 3 UKs gồm `uq_ss_ledger_req_settlement (request_id, settlement_slot)`, index `idx_ss_ledger_user_id`, 3 FKs gồm composite `fk_ss_ledger_grant` & `fk_ss_ledger_req`, 1 CHECK `chk_ss_ledger_delta_and_refs`)
- `smart_snap_transaction_links` (`7` cột, PK `snap_id`, UK `uq_sstl_tx (transaction_id)`, UK `uq_sstl_user_client_uuid (user_id, client_uuid)`, index `idx_sstl_user_tx`, 3 FKs gồm composite `fk_sstl_snap` & `fk_sstl_tx`, 1 CHECK `chk_sstl_client_uuid`)
- `smart_snap_scan_confirm_idempotency` (`12` cột, PK `idempotency_id`, UK `uq_ss_scan_idem_user_key`, 2 indexes, 3 FKs gồm composite `fk_ss_scan_idem_snap` & `fk_ss_scan_idem_tx`, 6 CHECKs gồm `json_valid(response_body)`)

**Chi tiết 2 cột bổ sung trên `snaps`:**
- `client_uuid` (`char(36)`, `YES`, `NULL`, `ascii_bin`) + `uq_snaps_user_snap (user_id, snap_id)` + `uq_snaps_user_client_uuid (user_id, client_uuid)` + `chk_snaps_client_uuid`
- `image_storage_mode` (`enum('METADATA_ONLY')`, `NO`, `'METADATA_ONLY'`)
- Xác nhận: **không** có cột `scan_source_type` trên `snaps`; `image_url` giữ nguyên `varchar(1000) YES NULL`.

### 5.2. Bảo toàn dữ liệu (Data Preservation — `29/29` bảng)
- **Tổng số bảng gốc tồn tại:** `24/24` bảng gốc vẫn còn nguyên vẹn (`100%` `InnoDB`).
- **Số dòng thực tế sau migration (`33/33` bản ghi gốc được bảo toàn, `0` dữ liệu test / `0` dòng phát sinh):**
  - `categories`: `20`
  - `password_resets`: `8`
  - `pending_registrations`: `3`
  - `users`: `2`
  - `20` bảng gốc còn lại (`transactions`, `snaps`, `wallets`, `auth_sessions`, `auth_refresh_tokens`, `ai_analyses`, `scan_items`, `transaction_items`, `products`, `money_memories`, `budgets`, `budget_categories`, `monthly_budgets`, `saving_goals`, `savings_goals`, `savings_contributions`, `goal_contributions`, `transaction_wallet_assignments`, `user_preferences`, `wallet_transfers`): **`0`**
  - `5` bảng Smart Snap mới: **`0`** (`0` entitlement grant được tự tạo cho user thật).

### 5.3. Foreign Key Verification (`moneylens_db` sau migration)
- Đọc toàn bộ `47` nhóm khóa ngoại từ `information_schema.KEY_COLUMN_USAGE` (bao gồm `13` composite FKs) và chạy kiểm tra anti-join `NOT EXISTS` trên từng FK:
  - **`FULL_FK_GROUPS = 47`**
  - **`COMPOSITE_FK = 13`**
  - **`ALL_FK_ORPHANS_ZERO = True`** (`47/47` trả về `0` bản ghi mồ côi).
- Toàn bộ 11 FK mới trên 5 bảng Smart Snap đều dùng `ON DELETE CASCADE ON UPDATE RESTRICT` (tương thích xóa tài khoản sạch sẽ không gây `ERROR 1451` hoặc bản ghi mồ côi).

---

## 6. Feature Flags, Accounts, Services & Git State

### 6.1. Feature Flags (`false` trên toàn bộ cấu hình)
Kiểm tra [application.properties](file:///D:/doan2/backend/src/main/resources/application.properties) và xác nhận không bị ghi đè trong `backend/.env` hoặc `backend/application-local.properties`:
- `moneylens.smartsnap.credits.enabled=false`
- `moneylens.smartsnap.credits.gemini-configured=false`
- `moneylens.smartsnap.scan-transactions.enabled=false`
- `moneylens.transactions.idempotency-enabled=false`

### 6.2. Tài khoản MariaDB & Quyền (không đổi, không xuất password hash)
- `'moneylens_app'@'localhost'` & `'moneylens_app'@'127.0.0.1'`: `mysql_native_password`, `password_expired = N`, giữ nguyên quyền tối thiểu `GRANT USAGE ON *.*` và `GRANT SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*` (tự động bao phủ 5 bảng mới mà không mở rộng quyền DDL/admin).
- `'moneylens_backup'@'localhost'`: `mysql_native_password`, `password_expired = N`, giữ nguyên `USAGE`, `SELECT, SHOW VIEW ON moneylens_db.*`, `SELECT ON mysql.proc` (zero `TRIGGER`, zero `EVENT`, zero `GRANT OPTION`, zero write grants).

### 6.3. Trạng thái tiến trình & môi trường
- **MariaDB (`mysqld.exe`, PID `5004`):** `RUNNING` trên cổng `3306`; `SHOW PROCESSLIST` sạch, không có writer nào ngoài phiên kiểm tra chỉ đọc.
- **MoneyLens Backend (`8081`) & Apache (`80`, `443`):** Đang **`STOPPED`** đúng theo điều kiện dừng đến khi nghiệm thu xong.
- **Container restore đã nghiệm thu (`moneylens-restore-be508a25b03746f29ad28c3e84a7951b`):** Vẫn `RUNNING` cô lập và nguyên vẹn.

### 6.4. Trạng thái Git
- **Branch / HEAD:** `main` tại `6fa0c67` (không thực hiện `reset`, `clean`, `stash`, `restore`, `commit` hay `push`).
- **Thay đổi trong nhiệm vụ `SS-02P.4`:** Chỉ tạo mới file báo cáo này ([SS-02P-4-consolidated-migration-report.md](file:///D:/doan2/docs/reports/SS-02P-4-consolidated-migration-report.md)); giữ nguyên 100% file DDL, Backend Java, Auth, Finance, Android UI và `application.properties`.

---

## 7. Remaining Risks & Điều kiện khởi động lại Backend

### 7.1. Rủi ro còn lại cần lưu ý
1. **Local-only backup trên cùng ổ vật lý (`Disk 0`):** Bản sao thứ hai (`C:\Users\Tran Huynh Chi\MoneyLens-private-recovery-copy-fef59a97a2a4462a9ef92db517eb4f19`) và bản gốc trên `D:\` dùng chung một SSD NVMe và không có mã hóa EFS; đạt mức phục hồi phát triển cục bộ (`local-development-only`), chưa phải production DR chống hỏng ổ cứng vật lý.
2. **Implicit commit & mất dữ liệu khi `DOWN` sau khi có traffic:** Sau khi bật feature flag và phát sinh dữ liệu Smart Snap thật, không dùng `DOWN` làm rollback vì sẽ xóa toàn bộ credit ledger, link 1-1 và idempotency; chỉ khôi phục qua backup đầy đủ.
3. **Feature flags đang tắt:** Cả credit và scan transaction endpoint hiện trả `503` nếu được gọi trước khi bật flag có chủ đích ở giai đoạn tiếp theo.
4. **Hardening tương lai cho `moneylens_backup`:** Quyền `SELECT ON mysql.proc` có phạm vi metadata routine toàn server; không cản trở local dev nhưng cần lưu ý trong checklist hardening production.

### 7.2. Điều kiện khởi động lại Backend (`8081`) sau nghiệm thu
Vì toàn bộ kiểm tra hậu kiểm (Post-Migration Acceptance) đã hoàn tất và feature flags Smart Snap đều đang `false`, chủ dự án có thể khởi động lại Backend `8081` khi cần theo điều kiện sau:
1. Chỉ khởi động bằng script chuẩn nội bộ với tài khoản `moneylens_app` (không chạy dưới quyền `root`).
2. Giữ nguyên `moneylens.smartsnap.credits.enabled=false`, `moneylens.smartsnap.credits.gemini-configured=false`, và `moneylens.smartsnap.scan-transactions.enabled=false` cho đến khi triển khai & bật từng bước theo kế hoạch **SS-02** / **SS-03**.
3. Sau khi khởi động lại, xác minh các luồng hiện hữu (Auth, OTP, Category, Wallet, Transaction `MANUAL`) hoạt động bình thường; các route `/api/v1/smart-snap/**` giữ trạng thái `503` cho tới khi bật flag tương ứng.

---

## 8. Kết luận & Trạng thái sẵn sàng cho SS-02

- **FINAL VERDICT:** **`MIGRATION-PASS — READY FOR SS-02`**
- Toàn bộ nền tảng cơ sở dữ liệu cho **Smart Snap Credits (SS-01)** và **Smart Snap Transaction Link (SS-02P)** đã được áp dụng sạch sẽ, an toàn và xác minh đầy đủ trên `moneylens_db` (`MariaDB 10.4.32`), bảo toàn 100% dữ liệu gốc, tương thích hoàn toàn với các module hiện có (Auth, Gmail OTP, Transaction `MANUAL`, Categories, Wallets, Android, `TransactionStore`/`FinanceStore`). Đủ điều kiện chuyển sang **SS-02 — Quick Scan & Snap Inbox**.
