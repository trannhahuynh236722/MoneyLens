# BÁO CÁO KIỂM TOÁN CUỐI CÙNG — TASK SS-02P.3
## FINAL MIGRATION REVIEW & PRODUCTION READINESS GATE (`smart-snap-tx-link`)

- **Dự án:** MoneyLens — Smart Snap AI V2
- **Phạm vi:** Kiểm toán cuối cùng trước khi xem xét triển khai migration SS-02P lên `moneylens_db` (**KHÔNG triển khai migration trong bước này**)
- **Thời điểm kiểm toán:** `2026-12-05 17:45 +07:00`
- **Workspace:** `D:\doan2\backend` (Git root: `D:\doan2`)
- **Kết luận cuối cùng:** **`BLOCKED — DO NOT DEPLOY`**

---

## 1. Executive Summary

Vòng kiểm toán SS-02P.3 đã xác minh độc lập toàn bộ DDL (`UP`, `DOWN`, `preflight`), kết quả kiểm thử cô lập trên MariaDB `10.4.32` (`STRICT_TRANS_TABLES`), trạng thái schema/dữ liệu chỉ đọc trên `127.0.0.1:3306/moneylens_db`, cấu hình feature flag, tính an toàn Git working tree và bản backup hiện có.

- **Về mặt kỹ thuật DDL & ứng dụng: 9/10 hạng mục ĐẠT (`PASS`).** Không phát hiện lỗi cú pháp, xung đột tên đối tượng, lệch schema hay rủi ro phụ thuộc ứng dụng khi feature flag đang tắt. Không cần chỉnh sửa file DDL hay code nghiệp vụ SS-02P.2.
- **Về mặt sẵn sàng phục hồi (`Backup readiness`): KHÔNG ĐẠT (`FAIL`).** Bản backup MariaDB gần nhất (`moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d`) được tạo từ `2026-12-02T10:34:52Z` (~72 giờ trước) với tổng `23` bản ghi, trong khi kiểm tra chỉ đọc trên `moneylens_db` thực tế lúc `2026-12-05 17:43 +07:00` chứng minh database đã có dữ liệu mới phát sinh sau thời điểm backup (`pending_registrations` cập nhật tới `2026-12-03 10:51:17`, `password_resets` cập nhật tới `2026-12-05 11:59:16`, tổng riêng 4 bảng lõi đã đạt `33` bản ghi). Ngoài ra, biên bản xác minh restore hiện có ghi rõ `verificationScope = "local-development-only"`, `productionDisasterRecoveryAccepted = false`, `physicalDiskIndependent = false` và chưa đo `rpoSeconds`/`rtoSeconds`.
- **Quyết định cổng kiểm duyệt:** **`BLOCKED — DO NOT DEPLOY`** cho tới khi tạo và xác minh restore cô lập một bản backup mới ngay trước cửa sổ bảo trì triển khai migration.

### Bảng tổng hợp tiêu chí nghiệm thu

| Hạng mục | Điều kiện | Kết quả thực tế | Bằng chứng ngắn gọn |
|---|---|---|---|
| Schema compatibility | PASS | **PASS** | Khớp hoàn toàn 10 cột `snaps` (gồm `scan_type NOT NULL`, `image_url NULL`), `uq_transactions_user_tx`, MariaDB `10.4.32` + `STRICT_TRANS_TABLES` |
| Migration UP | PASS trên QA | **PASS** | Chạy `smart-snap-tx-link.up.sql.proposed` trên Testcontainers `mariadb:10.4.32`: `snaps` 10→12 cột, tạo 2 bảng mới, không có `scan_source_type` |
| Migration DOWN | PASS trên QA | **PASS** | Chạy `smart-snap-tx-link.down.sql.proposed` trên QA: xóa đúng 2 bảng SS-02P + 2 cột/2 index/1 CHECK trên `snaps`, trả về đúng 10 cột |
| UP → DOWN → UP | PASS trên QA | **PASS** | `SmartSnapScanTransactionMariaDbIntegrationTest.@BeforeAll` chạy đầy đủ `Base(10) → Preflight → UP(12,2) → DOWN(10,0) → UP(12,2)` thành công |
| Foreign keys / Indexes | PASS | **PASS** | Toàn bộ PK/UK/FK composite `(user_id, snap_id)` & `(user_id, transaction_id)` và CHECK đã được xác minh cả DDL lẫn lỗi `1452`/`1265`/`1048` |
| Data preservation | PASS | **PASS** | Không sửa cột hiện hữu, không xóa dữ liệu nghiệp vụ; bảo toàn dữ liệu nền và các bảng ngoài phạm vi SS-02P |
| Production read-only audit | PASS | **PASS** | Chạy trực tiếp `START TRANSACTION READ ONLY` trên `127.0.0.1:3306/moneylens_db`: 24 bảng, 36 FK, 0 xung đột, 0 orphan, 0 `snaps` |
| Backup readiness | PASS | **FAIL** | Backup gần nhất từ `2026-12-02T10:34:52Z` đã lỗi thời (có dữ liệu mới tới `2026-12-05 11:59:16`) và biên bản ghi `local-development-only` / `productionDisasterRecoveryAccepted: false` |
| Feature flag disabled | PASS | **PASS** | `moneylens.smartsnap.scan-transactions.enabled=false`; Group E chứng minh app khởi động và tạo MANUAL bình thường khi chưa có bảng SS-02P |
| Git working tree safety | PASS | **PASS** | Không `reset`/`checkout`/`stash`/`commit`/`push`; giữ nguyên toàn bộ thay đổi chưa commit của người dùng; chỉ tạo duy nhất file báo cáo này |

---

## 2. Repository state trước và sau kiểm tra

### Trạng thái trước khi kiểm tra SS-02P.3
- **Git branch:** `main`
- **HEAD commit:** `6fa0c67`
- **Tổng số dòng `git status --short`:** `234` (gồm các thay đổi chưa commit sẵn có của người dùng trên toàn repo, được giữ nguyên tuyệt đối)
- **Các nhóm file liên quan Smart Snap / SS-02P.2 trong working tree:**
  - `M backend/src/main/resources/application.properties`
  - `?? backend/docs/migrations/smart-snap-tx-link/` (`README.md`, `smart-snap-tx-link.up.sql.proposed`, `smart-snap-tx-link.down.sql.proposed`, `smart-snap-tx-link.preflight.readonly.sql`)
  - `?? backend/src/main/java/com/moneylens/backend/smartsnap/` (gồm module SS-01 `credit/` và SS-02P `scan/`)
  - `?? backend/src/test/java/com/moneylens/backend/smartsnap/` (gồm test SS-01 và 3 bộ test SS-02P)
  - `?? docs/reports/`

### Trạng thái sau khi kiểm tra SS-02P.3
- **Thao tác Git bị cấm đã tuân thủ 100%:** không chạy `git reset`, `git checkout`, `git stash`, `git commit`, `push` hay bất kỳ thao tác ghi Git nào; giữ nguyên `branch = main`, `HEAD = 6fa0c67`.
- **Xác minh cây thư mục sau kiểm tra (qua IDE VFS):** thư mục `backend/docs/migrations/smart-snap-tx-link/` gồm đúng 5 file (`README.md`, `smart-snap-tx-link.up.sql.proposed`, `smart-snap-tx-link.down.sql.proposed`, `smart-snap-tx-link.preflight.readonly.sql`, và file báo cáo mới `SS-02P.3-final-review.md`). Không có bất kỳ file DDL, mã nguồn Java, file cấu hình hay backup nào bị chỉnh sửa. *(Ghi chú minh bạch: lệnh shell `git status` kiểm tra lại sau khi tạo báo cáo bị timeout 3 phút trên kênh MCP, không thực hiện thay đổi nào trong working tree.)*

---

## 3. Danh sách file đã kiểm tra hoặc thay đổi

### A. File đã kiểm tra (chỉ đọc — không chỉnh sửa)

| Loại | Đường dẫn | Nội dung xác minh |
|---|---|---|
| Migration UP | `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed` | Cú pháp MariaDB 10.4.32, cột bổ sung, PK/UK/FK/Index/CHECK, thứ tự tạo bảng |
| Migration DOWN | `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed` | Thứ tự xóa ngược FK, phạm vi chỉ xóa đối tượng SS-02P, khôi phục 10 cột `snaps` |
| Preflight SQL | `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql` | 100% truy vấn `SELECT` trong `START TRANSACTION READ ONLY ... ROLLBACK` |
| Migration docs | `backend/docs/migrations/smart-snap-tx-link/README.md` | Đối chiếu điều kiện tiên quyết, đảm bảo toàn vẹn và trình tự thực thi |
| Config | `backend/src/main/resources/application.properties` | Xác nhận `moneylens.smartsnap.scan-transactions.enabled=false` (dòng 104) và `moneylens.smartsnap.credits.enabled=false` (dòng 96) |
| Backend code | `backend/src/main/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionConfig.java`, `SmartSnapScanTransactionProperties.java`, `SmartSnapScanTransactionService.java` | Xác nhận không có truy vấn DB lúc khởi động; kiểm tra feature flag trước khi chạm repository |
| Test & Reports | `backend/src/test/java/com/moneylens/backend/smartsnap/scan/SmartSnapScanTransactionMariaDbIntegrationTest.java` và 3 file `backend/target/surefire-reports/com.moneylens.backend.smartsnap.scan.*.txt` | Xác nhận kịch bản UP/DOWN/UP trên MariaDB `10.4.32` + `STRICT_TRANS_TABLES` và kết quả 15/15 PASS |
| Backup docs | `backend/docs/migrations/readiness/backup-verification.md`, `verify-moneylens-restore.notes.md` | Đối chiếu quy trình backup/restore và giới hạn hiện hữu |
| Backup thực tế (chỉ đọc metadata & hash) | `D:\MoneyLens-private-backups\moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d\{manifest.json, moneylens.sql.sha256, restore-verification.receipt.json}` và bản sao `C:\Users\Tran Huynh Chi\MoneyLens-private-recovery-copy-4cc0d9893afc406c8804e5a1b7b236a5` | Kiểm tra tồn tại, thời điểm tạo, tính lại SHA-256 (`moneylens.sql`, `data-baseline.sql`) và phạm vi xác minh restore (không in nội dung SQL) |

### B. File được tạo mới trong SS-02P.3
- `backend/docs/migrations/smart-snap-tx-link/SS-02P.3-final-review.md` (báo cáo kiểm toán này).
- **Số file DDL / Java / config / backup / Android bị sửa đổi:** `0`.

---

## 4. Migration UP audit

**File kiểm toán:** `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed` (82 dòng, được bọc `/* ... */` để vô hiệu hóa thực thi tự động).

### Đối chiếu từng tiêu chí

1. **Chỉ bổ sung các cột cần thiết trên `snaps` — PASS:**
   - `client_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL`
   - `image_storage_mode ENUM('METADATA_ONLY') NOT NULL DEFAULT 'METADATA_ONLY'`
   - Không làm ảnh hưởng các bản ghi cũ (nếu có) nhờ `DEFAULT NULL` và `DEFAULT 'METADATA_ONLY'`.
2. **Không thêm `scan_source_type` — PASS:**
   - Đã loại bỏ hoàn toàn `scan_source_type`. Code SS-02P.2 ánh xạ trực tiếp sang cột `snaps.scan_type ENUM('PRODUCT','RECEIPT','BASKET','BARCODE') NOT NULL` sẵn có trên production.
3. **Không thay đổi các cột production hiện có ngoài phạm vi — PASS:**
   - Không có bất kỳ `MODIFY COLUMN`, `CHANGE COLUMN`, `DROP COLUMN` nào trên 10 cột hiện hữu của `snaps` (`image_url` giữ nguyên `VARCHAR(1000) NULL`).
4. **Hai bảng mới thuộc phạm vi SS-02P — PASS:**
   - `smart_snap_transaction_links` (`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`)
   - `smart_snap_scan_confirm_idempotency` (`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`)
5. **Kiểm tra đầy đủ PK, UK, FK, INDEX và CHECK CONSTRAINT — PASS:**
   - Trên `snaps`:
     - `UNIQUE KEY uq_snaps_user_snap (user_id, snap_id)` — phục vụ composite ownership FK.
     - `UNIQUE KEY uq_snaps_user_client_uuid (user_id, client_uuid)` — đảm bảo mỗi `client_uuid` chỉ thuộc một `snap` theo user (cho phép nhiều `NULL`).
     - `CONSTRAINT chk_snaps_client_uuid CHECK (client_uuid IS NULL OR client_uuid REGEXP '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$')`.
   - Trên `smart_snap_transaction_links`:
     - `PRIMARY KEY (snap_id)` — đảm bảo quan hệ tối đa 1 giao dịch cho mỗi Snap.
     - `UNIQUE KEY uq_sstl_tx (transaction_id)` — đảm bảo quan hệ 1-1 từ giao dịch về Snap.
     - `UNIQUE KEY uq_sstl_user_client_uuid (user_id, client_uuid)` — chặn trùng giao dịch theo draft UUID ngay cả khi đổi `Idempotency-Key`.
     - `KEY idx_sstl_user_tx (user_id, transaction_id)`.
     - 3 FK: `fk_sstl_user (user_id) -> users(user_id)`, `fk_sstl_snap (user_id, snap_id) -> snaps(user_id, snap_id)`, `fk_sstl_tx (user_id, transaction_id) -> transactions(user_id, transaction_id)` — toàn bộ `ON DELETE CASCADE ON UPDATE RESTRICT`.
     - `CHECK chk_sstl_client_uuid` (UUID v4 lowercase).
   - Trên `smart_snap_scan_confirm_idempotency`:
     - `PRIMARY KEY (idempotency_id)` (`AUTO_INCREMENT`).
     - `UNIQUE KEY uq_ss_scan_idem_user_key (user_id, idempotency_key)`.
     - `KEY idx_ss_scan_idem_user_client (user_id, client_uuid)`, `KEY idx_ss_scan_idem_user_tx (user_id, transaction_id)`.
     - 3 FK: `fk_ss_scan_idem_user`, `fk_ss_scan_idem_snap (user_id, snap_id)`, `fk_ss_scan_idem_tx (user_id, transaction_id)` — toàn bộ `ON DELETE CASCADE ON UPDATE RESTRICT`.
     - 6 CHECK constraints: `chk_ss_scan_idem_key` (UUID v4), `chk_ss_scan_idem_client_uuid` (UUID v4), `chk_ss_scan_idem_fp` (SHA-256 64 hex), `chk_ss_scan_idem_ver` (`>= 1`), `chk_ss_scan_idem_status` (`= 201`), `chk_ss_scan_idem_json` (`json_valid(response_body)`).
6. **Thứ tự tạo bảng và phụ thuộc khóa ngoại — PASS:**
   - `ALTER TABLE snaps` chạy trước → tạo sẵn `uq_snaps_user_snap (user_id, snap_id)` → sau đó mới tạo `smart_snap_transaction_links` và `smart_snap_scan_confirm_idempotency`.
   - Điều kiện tiên quyết `transactions.uq_transactions_user_tx (user_id, transaction_id)` đã được xác minh tồn tại trên `moneylens_db`.
7. **Không xung đột tên đối tượng hiện có — PASS:**
   - Preflight trên `moneylens_db` xác nhận `0` bảng, `0` cột và `0` index/constraint trùng tên.
8. **Tương thích cú pháp MariaDB 10.4.32 — PASS:**
   - Đã kiểm chứng thực thi nguyên văn (sau khi bỏ comment khối) trên MariaDB `10.4.32` với `STRICT_TRANS_TABLES` và `check_constraint_checks = 1`. Kiểu `LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin` + `CHECK (json_valid(response_body))` đúng chuẩn MariaDB 10.4.

---

## 5. Migration DOWN audit

**File kiểm toán:** `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed` (17 dòng, được bọc `/* ... */`).

### Đối chiếu từng tiêu chí

1. **Chỉ xóa đối tượng thuộc quyền sở hữu SS-02P — PASS:**
   - Chỉ tác động lên `smart_snap_scan_confirm_idempotency`, `smart_snap_transaction_links` và 5 đối tượng bổ sung trên `snaps` (`chk_snaps_client_uuid`, `uq_snaps_user_client_uuid`, `uq_snaps_user_snap`, `image_storage_mode`, `client_uuid`).
2. **Thứ tự xóa đúng phụ thuộc khóa ngoại — PASS:**
   - Xóa 2 bảng con (`smart_snap_scan_confirm_idempotency`, `smart_snap_transaction_links`) trước khi `ALTER TABLE snaps` xóa `uq_snaps_user_snap` (đang được composite FK tham chiếu).
3. **Không xóa bảng nghiệp vụ hiện hữu — PASS:**
   - Bảo toàn nguyên vẹn `users`, `snaps`, `transactions`, `categories`, `wallets`, `transaction_wallet_assignments`, và toàn bộ 24 bảng hiện có.
4. **Không xóa cột hoặc index thuộc module khác — PASS:**
   - Không chạm vào `PRIMARY`, `fk_snaps_user`, `idx_snaps_user`, `idx_snaps_status`, `idx_snaps_user_status`, `idx_snaps_captured_at` hay `uq_transactions_user_tx`.
5. **Khôi phục đúng 10 cột `snaps` ban đầu — PASS:**
   - Đã kiểm chứng trên QA (`12 → 10` cột, `2 → 0` bảng SS-02P, `2 → 0` cột bổ sung).
6. **Cảnh báo mất dữ liệu & giới hạn rollback (BẮT BUỘC LƯU Ý):**
   - **KHÔNG ĐƯỢC XEM DOWN LÀ PHƯƠNG ÁN ROLLBACK KHÔNG MẤT DỮ LIỆU.**
   - Nếu chạy `DOWN` sau khi hệ thống đã bật tính năng và phát sinh dữ liệu SS-02P thực tế, các dữ liệu sau sẽ **bị xóa vĩnh viễn**:
     - Toàn bộ bản ghi trong `smart_snap_scan_confirm_idempotency` (mất lịch sử `Idempotency-Key`, request fingerprint và JSON response replay — mở nguy cơ tạo trùng nếu client retry).
     - Toàn bộ bản ghi trong `smart_snap_transaction_links` (mất liên kết 1-1 ràng buộc ở tầng DB và mất chặn trùng theo `client_uuid`).
     - Toàn bộ giá trị `snaps.client_uuid` và `snaps.image_storage_mode` trên các bản ghi `snaps` (trong khi bản ghi `snaps` và `transactions` gốc vẫn còn).
   - **Implicit commit trong MariaDB 10.4:** Mọi lệnh `ALTER TABLE`, `CREATE TABLE`, `DROP TABLE` trên MariaDB 10.4 đều gây **implicit commit**, không thể rollback bằng `START TRANSACTION ... ROLLBACK`. Do đó, `DOWN` chỉ phù hợp làm bù trừ schema trước khi có dữ liệu thực; phương án khôi phục an toàn bắt buộc khi xảy ra sự cố là **restore từ bản backup mới đã được xác minh ngay trước migration**.

---

## 6. Preflight audit

**File kiểm toán:** `backend/docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql` (130 dòng).

- **Xác minh tính chất chỉ đọc (`READ-ONLY`) — PASS:**
  - Bao bọc bởi `START TRANSACTION READ ONLY;` (dòng 3) và `ROLLBACK;` (dòng 130).
  - Gồm đúng **18 câu lệnh `SELECT`**, tuyệt đối **không chứa** `INSERT`, `UPDATE`, `DELETE`, `ALTER`, `DROP`, `CREATE`, `REPLACE`, `TRUNCATE`, `SET`.
  - Khi chạy trong kiểm toán này, lớp JDBC runner tiếp tục khóa cứng `conn.setReadOnly(true)` và từ chối mọi câu lệnh ngoài danh sách `SELECT`/`START TRANSACTION READ ONLY`/`ROLLBACK`.
- **Phạm vi kiểm tra — PASS:**
  - Kiểm tra phiên bản MariaDB, database hiện hành, `foreign_key_checks`, `unique_checks`, `check_constraint_checks`, `@@SESSION.sql_mode`.
  - Kiểm tra 6 bảng cha (`users`, `snaps`, `transactions`, `categories`, `wallets`, `transaction_wallet_assignments`), đầy đủ cột của `snaps`, phát hiện cột `NOT NULL` không có default ngoài dự kiến (`snap_id`, `user_id`, `scan_type`).
  - Kiểm tra toàn bộ FK trên `snaps` (bao gồm `fk_snaps_user -> users.user_id` với `DELETE_RULE`/`UPDATE_RULE`) và toàn bộ FK tham chiếu tới `snaps`, kèm kiểm tra constraint và trigger trên `snaps`.
  - Kiểm tra cột và index trên `transactions` (bao gồm `uq_transactions_user_tx`).
  - Kiểm tra xung đột tên bảng (`smart_snap_transaction_links`, `smart_snap_scan_confirm_idempotency`) và cột (`client_uuid`, `image_storage_mode`).
  - Kiểm kê các bảng deferred (`scan_items`, `transaction_items`, `products`, `ai_analyses`).
  - Kiểm tra toàn vẹn dữ liệu lịch sử: tổng số `snaps`, `snaps` mồ côi `user_id`, `transactions` có `source_snap_id`, tham chiếu `source_snap_id` mồ côi và trùng lặp.

---

## 7. QA UP/DOWN/UP results

Bằng chứng lấy từ bộ kiểm thử cô lập SS-02P.2 (`SmartSnapScanTransactionMariaDbIntegrationTest`, `SmartSnapScanTransactionServiceUnitTest`, `SmartSnapScanTransactionFingerprintTest`). Vì **không có bất kỳ thay đổi nào về DDL hay code nghiệp vụ kể từ khi SS-02P.2 đạt 15/15 PASS**, không cần chạy lại toàn bộ test suite theo đúng hướng dẫn mục 2E.

### Cấu hình môi trường QA cô lập
- **Container:** Testcontainers `mariadb:10.4.32` (`withReuse(false)`), ánh xạ cổng động (khẳng định `port != 3306`).
- **Database cô lập:** `moneylens_qa_<uuid>` (khẳng định `catalog != "moneylens_db"`).
- **SQL Mode khớp production:** `IGNORE_SPACE,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION` (áp ở cả command khởi động server lẫn `SET SESSION sql_mode`).
- **Fixture nền:** Khớp đầy đủ 10 cột thực tế của `moneylens_db.snaps` kèm `fk_snaps_user` và các migration tiên quyết của Finance (`wallets`, `transaction_wallet_assignments`, `wallet_transfers`).

### Trình tự kiểm thử migration đã xác minh (`@BeforeAll`)
1. Xác minh `VERSION()` bắt đầu bằng `10.4.32-MariaDB`, `STRICT_TRANS_TABLES` đang bật và `snaps` gốc có đúng `10` cột.
2. Thực thi nguyên văn `smart-snap-tx-link.preflight.readonly.sql`.
3. Thực thi **UP lần 1** (`smart-snap-tx-link.up.sql.proposed`): xác minh `2` bảng SS-02P tồn tại, `2` cột bổ sung trên `snaps`, tổng `12` cột trên `snaps`, và `scan_source_type` **không tồn tại**.
4. Thực thi **DOWN** (`smart-snap-tx-link.down.sql.proposed`): xác minh `0` bảng SS-02P, `0` cột bổ sung, `snaps` trở về đúng `10` cột ban đầu; các bảng nền nghiệp vụ còn nguyên vẹn.
5. Thực thi **UP lần 2** (`smart-snap-tx-link.up.sql.proposed`): xác minh tái tạo sạch `2` bảng SS-02P và `2` cột bổ sung.

### Kết quả kiểm thử đã ghi nhận trong `backend/target/surefire-reports/`
| Bộ kiểm thử | Kết quả | Thời gian | Phạm vi chính |
|---|---|---|---|
| `SmartSnapScanTransactionMariaDbIntegrationTest` | **5/5 PASS** (0 fail, 0 error, 0 skip) | `46.62 s` | UP/DOWN/UP; Group A (4 loại scan + wallet/unassigned + reuse Snap); Group B (rollback ACID khi lỗi); Group C (idempotency, conflict 409, soft-delete replay, 8 luồng đồng thời); Group D (ownership, `DELETED` Snap, strict `1265`/`1048`, composite FK `1452`); Group E (MANUAL flow, account purge, boot khi thiếu schema SS-02P & flag `false`) |
| `SmartSnapScanTransactionServiceUnitTest` | **7/7 PASS** | `0.214 s` | Guard feature flag, validate input, ánh xạ `scan_type`, từ chối `MANUAL`/`DELETED` |
| `SmartSnapScanTransactionFingerprintTest` | **3/3 PASS** | `0.262 s` | Canonical SHA-256 fingerprint ổn định |
| **Tổng cộng** | **15/15 PASS** | — | **ĐẠT 100%** |

> **Lưu ý MariaDB DDL:** MariaDB 10.4 thực hiện implicit commit sau từng câu lệnh DDL. Khi triển khai thật, không được giả định `START TRANSACTION` có thể rollback một phần `UP` nếu lệnh giữa chừng bị lỗi.

---

## 8. Production schema read-only verification

- **Đối tượng:** `127.0.0.1:3306/moneylens_db` (tài khoản `moneylens_app`, mật khẩu nạp trong bộ nhớ cục bộ và không in ra log/báo cáo).
- **Thời điểm thực thi:** `2026-12-05 17:42–17:43 +07:00`.
- **Chế độ bảo vệ:** `conn.setReadOnly(true)` + `START TRANSACTION READ ONLY` + `ROLLBACK`; chỉ chạy `smart-snap-tx-link.preflight.readonly.sql` và truy vấn đếm metadata/tổng hợp (không đọc dữ liệu định danh hay nội dung giao dịch).

### Kết quả đối chiếu trực tiếp từ `moneylens_db`

| Chỉ tiêu | Giá trị thực tế trên `moneylens_db` | Trạng thái |
|---|---|---|
| MariaDB version | `10.4.32-MariaDB` | **KHỚP** |
| Active database | `moneylens_db` | **KHỚP** |
| Integrity flags | `fk_checks=1`, `unique_checks=1`, `check_checks=1` | **KHỚP** |
| `@@SESSION.sql_mode` | `IGNORE_SPACE,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION` | **KHỚP** |
| Tổng số bảng (`BASE TABLE`) | **24 bảng** (100% `InnoDB`) | **KHỚP** |
| Tổng số khóa ngoại (`FOREIGN KEY`) | **36 FK** | **KHỚP** |
| Cấu trúc `snaps` | Đúng **10 cột**: `snap_id`, `user_id`, `image_url (VARCHAR(1000) NULL)`, `barcode_value`, `scan_type (ENUM('PRODUCT','RECEIPT','BASKET','BARCODE') NOT NULL)`, `status (ENUM DEFAULT 'PENDING')`, `captured_at`, `confirmed_at`, `created_at`, `updated_at` | **KHỚP** |
| Cột `NOT NULL` ngoài dự kiến trên `snaps` | `0 rows` | **PASS** |
| Triggers trên `snaps` | `0 rows` | **PASS** |
| FK của `snaps` & tham chiếu tới `snaps` | `snaps.fk_snaps_user -> users(user_id) (CASCADE/RESTRICT)`; `ai_analyses`, `scan_items` (`CASCADE/RESTRICT`); `money_memories`, `transactions.fk_transactions_snap` (`SET NULL/RESTRICT`) | **PASS** |
| Index trên `snaps` | `PRIMARY`, `idx_snaps_user`, `idx_snaps_status`, `idx_snaps_user_status`, `idx_snaps_captured_at` | **PASS** |
| Index tiên quyết trên `transactions` | `uq_transactions_user_tx (user_id, transaction_id)` tồn tại (`NON_UNIQUE=0`) | **PASS** |
| Hai bảng SS-02P đã tồn tại chưa? | `0 rows` (chưa tồn tại) | **PASS** |
| Hai cột mới trên `snaps` (`client_uuid`, `image_storage_mode`) | `0 rows` (chưa tồn tại) | **PASS** |
| Tổng số bản ghi `snaps` | `0` | **PASS** |
| `snaps` mồ côi `user_id` | `0` | **PASS** |
| `transactions` có `source_snap_id` / mồ côi / trùng | `0` / `0` / `0` | **PASS** |

---

## 9. Backup readiness

Kiểm tra chỉ đọc trên thư mục backup riêng (`D:\MoneyLens-private-backups` và bản sao phục hồi tại `C:\Users\Tran Huynh Chi\MoneyLens-private-recovery-copy-*`), tuyệt đối không sửa, ghi đè hay tạo mới backup trong SS-02P.3.

### Kết quả kiểm tra 5 tiêu chí bắt buộc

1. **File backup có tồn tại không? — CÓ:**
   - Bản backup MariaDB gần nhất: `D:\MoneyLens-private-backups\moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d\` (`moneylens.sql` = `43,149 bytes`, `data-baseline.sql` = `7,185 bytes`, `manifest.json`, `moneylens.sql.sha256`, `restore-verification.receipt.json`).
   - Bản sao thứ hai (ACL-protected) còn tồn tại tại: `C:\Users\Tran Huynh Chi\MoneyLens-private-recovery-copy-4cc0d9893afc406c8804e5a1b7b236a5`.
2. **Thời điểm tạo — QUÁ CŨ (~72 GIỜ):**
   - `startedUtc`: `2026-12-02T10:34:47.4555068Z`
   - `completedUtc`: `2026-12-02T10:34:52.3222573Z`
   - Không có bản backup nào mới hơn giữa `2026-12-02` và `2026-12-05`.
3. **SHA-256 có khớp manifest không? — KHỚP:**
   - `moneylens.sql`: tính lại thực tế = `E1F1BAB8181498BBE9A7924B760F938FC7F133BE248396DA717865D97054CB91` → khớp tuyệt đối với `manifest.json`, `moneylens.sql.sha256`, `restore-verification.receipt.json` và bản sao trên `C:`.
   - `data-baseline.sql`: tính lại thực tế = `B9306C41FF8360859721556CA3B56196908D504C81D9C9E2A4484CF60B9AA480` → khớp tuyệt đối với `manifest.json` và `restore-verification.receipt.json`.
4. **Có đủ schema và dữ liệu cần thiết hiện tại không? — KHÔNG ĐẠT (PHÁT HIỆN DATA DRIFT):**
   - Schema khớp cấu trúc (24 bảng, 36 FK).
   - **Dữ liệu đã thay đổi sau thời điểm tạo backup (`2026-12-02T10:34:52Z`):**
     - Biên bản backup `2026-12-02` ghi nhận tổng dữ liệu toàn DB: `totalRows = 23`.
     - Kiểm tra tổng hợp chỉ đọc trên `moneylens_db` lúc `2026-12-05 17:43 +07:00` cho thấy riêng 4 bảng sau đã có **33 bản ghi** (tăng tối thiểu `+10` bản ghi sau thời điểm backup):
       - `users`: `2` bản ghi (`MAX(updated_at) = 2026-12-01 00:27:35`)
       - `categories`: `20` bản ghi
       - `pending_registrations`: `3` bản ghi (**`MAX(created_at) = 2026-12-03 10:51:17.862602`**)
       - `password_resets`: `8` bản ghi (**`MAX(created_at) = 2026-12-05 11:59:16.488506`**)
     - Như vậy, nếu phải restore bản backup `2026-12-02`, toàn bộ dữ liệu phát sinh từ `2026-12-03` đến `2026-12-05` sẽ bị mất.
5. **Có bằng chứng kiểm tra restore cô lập không? — CÓ NHƯNG KHÔNG ĐỦ CHUẨN PRODUCTION:**
   - `restore-verification.receipt.json` (`verifiedUtc = 2026-12-02T13:18:40Z`) xác nhận restore cô lập khớp `24/24` bảng và `0` sai lệch DDL, nhưng **chính biên bản ghi rõ các giới hạn loại trừ triển khai production**:
     - `verificationScope`: `"local-development-only"`
     - `productionDisasterRecoveryAccepted`: `false`
     - `physicalDiskIndependent`: `false` (`samePhysicalSsdAsOriginal: true`, `C:` và `D:` nằm trên cùng một SSD vật lý)
     - `encryption`: `"EFS unavailable for one or more files; ACL-protected copy, encryption not claimed"` (`efsFailures: 6`)
     - `exactRestoreDurationSeconds`: `null`, `rpoSeconds`: `null`, `rtoSeconds`: `null`

### Kết luận mục Backup readiness: **`FAIL` (CHƯA ĐẠT CHO TRIỂN KHAI PRODUCTION)**
Không đủ độ mới (đã phát sinh dữ liệu mới tới `2026-12-05 11:59:16`) và biên bản hiện có chỉ mang phạm vi `local-development-only`. Bắt buộc tạo mới và xác minh restore cô lập một bản backup sát thời điểm cửa sổ bảo trì trước khi phê duyệt chạy migration.

---

## 10. Feature flag verification

- **Cấu hình thực tế (`backend/src/main/resources/application.properties`, dòng 104):**
  ```properties
  moneylens.smartsnap.scan-transactions.enabled=false
  ```
  *(Đồng thời `moneylens.smartsnap.credits.enabled=false` và `moneylens.transactions.idempotency-enabled=false` vẫn giữ nguyên `false`.)*
- **Phân tích mã nguồn tương thích khi feature flag tắt:**
  - `SmartSnapScanTransactionConfig` chỉ bật `@EnableConfigurationProperties(SmartSnapScanTransactionProperties.class)`, không chạy bất kỳ lệnh DDL hay truy vấn DB nào khi khởi động Spring Context.
  - `SmartSnapScanTransactionService.confirmScanTransaction(...)` kiểm tra `if (!properties.enabled())` ngay đầu hàm và trả `503 Service Unavailable` (`SMART_SNAP_SCAN_TX_DISABLED`) trước khi gọi bất kỳ method nào của `SmartSnapScanTransactionRepository`.
- **Bằng chứng kiểm thử tích hợp (Group E — `SmartSnapScanTransactionMariaDbIntegrationTest`):**
  - Đã kiểm chứng khởi chạy một `SpringApplication` độc lập trên cơ sở dữ liệu **đã chạy DOWN (không hề có 2 bảng và 2 cột SS-02P)** với `moneylens.smartsnap.scan-transactions.enabled=false`:
    - Ứng dụng khởi động thành công không lỗi.
    - `POST /api/transactions` (luồng MANUAL hiện hữu) hoạt động bình thường (`201 Created`).
    - `POST /api/v1/smart-snap/confirm-scan-transaction` trả đúng `503` với `errorCode = SMART_SNAP_SCAN_TX_DISABLED`.
- **Kết luận mục Feature flag & tương thích ứng dụng:** **`PASS`**.

---

## 11. Risk Assessment

| # | Rủi ro | Mức độ | Ảnh hưởng | Biện pháp giảm thiểu |
|---|---|---|---|---|
| 1 | Triển khai migration khi backup gần nhất đã cũ 3 ngày (`2026-12-02`) và DB đã có dữ liệu mới tới `2026-12-05` | **CAO (ACTIVE BLOCKER)** | Mất dữ liệu phát sinh sau `2026-12-02` nếu cần khôi phục sau sự cố | Chặn triển khai cho tới khi tạo backup mới sát giờ bảo trì, kiểm tra SHA-256 và xác minh restore cô lập khớp số dòng hiện tại |
| 2 | MariaDB 10.4 implicit commit trên DDL nếu câu lệnh giữa chừng lỗi | **TRUNG BÌNH** | Schema ở trạng thái bán phần (`ALTER TABLE snaps` đã commit nhưng bảng sau chưa tạo) | Tạm dừng toàn bộ writer trong cửa sổ bảo trì; luôn có bản backup mới đã verify restore để phục hồi nguyên trạng |
| 3 | Chạy `DOWN` sau khi đã phát sinh giao dịch scan thực tế | **TRUNG BÌNH** | Xóa vĩnh viễn dữ liệu idempotency, bảng link 1-1 và `client_uuid` trên `snaps` | Giữ `moneylens.smartsnap.scan-transactions.enabled=false` trong suốt quá trình migration & postflight; không coi `DOWN` là rollback không mất dữ liệu sau khi mở traffic |
| 4 | Khóa metadata (`MDL`) khi chạy `ALTER TABLE snaps` | **THẤP** | Chặn ngắn truy vấn vào `snaps` nếu có kết nối dài | Hiện `snaps` có `0` bản ghi và feature flag tắt; dừng backend writer trước khi chạy DDL |
| 5 | Khác biệt collation giữa `transactions` (`utf8mb4_general_ci`) và `snaps` / 2 bảng SS-02P (`utf8mb4_unicode_ci`) | **THẤP** | Tiềm ẩn lỗi nếu FK dùng cột chuỗi | Toàn bộ cột khóa ngoại là `BIGINT(20)` nên không chịu ảnh hưởng collation; đã kiểm chứng thực tế trên QA MariaDB `10.4.32` |
| 6 | Git working tree đang có 234 mục chưa commit | **THẤP – TRUNG BÌNH** | Khó truy vết phiên bản chính xác khi triển khai | Nên commit/tag bản phát hành sạch trước khi thực hiện đợt triển khai production sau này |

---

## 12. Remaining Blockers

1. **BLOCKER BẮT BUỘC — Backup Readiness (`FAIL`):**
   - Bản backup `moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d` đã lỗi thời so với trạng thái live của `moneylens_db` (có dữ liệu mới tới `2026-12-05 11:59:16`) và chỉ có biên bản `local-development-only` (`productionDisasterRecoveryAccepted: false`, chưa đo RPO/RTO, cùng SSD vật lý).
   - **Điều kiện để gỡ blocker (thực hiện trong nhiệm vụ riêng được phê duyệt):**
     1. Tạm dừng ứng dụng/writer ghi vào `moneylens_db`.
     2. Chạy tạo bản backup mới bằng `backend/docs/migrations/readiness/backup-moneylens.manual.ps1` và lưu bản sao độc lập.
     3. Xác minh SHA-256 và chạy restore cô lập trên container MariaDB `10.4.32`, đối chiếu khớp `24/24` bảng, `36/36` FK, đầy đủ số dòng hiện tại (`users`, `categories`, `password_resets`, `pending_registrations`, v.v.) và ghi nhận thời lượng restore thực tế.
     4. Xác nhận lại `smart-snap-tx-link.preflight.readonly.sql` ngay trước cửa sổ chạy `UP`.

*(Không có blocker nào về DDL, schema, khóa ngoại, kiểm thử QA hay feature flag.)*

---

## 13. Final Verdict

**`BLOCKED — DO NOT DEPLOY`**

- **Lý do duy nhất:** Cổng **Backup readiness** chưa đạt (`FAIL`) do bản backup hiện có từ `2026-12-02T10:34:52Z` đã lỗi thời so với dữ liệu thực tế trên `moneylens_db` (có bản ghi mới ngày `2026-12-03` và `2026-12-05`) và biên bản restore chỉ mang phạm vi `local-development-only`.
- **Trạng thái kỹ thuật SS-02P DDL & Backend:** Toàn bộ 9/10 hạng mục kỹ thuật khác (Schema compatibility, QA UP, QA DOWN, QA UP→DOWN→UP, FK/Index/CHECK, Data preservation, Production read-only audit, Feature flag disabled, Git safety) đều đã đạt **`PASS`**.
- **Trạng thái dừng an toàn:**
  - `moneylens_db` được giữ nguyên trạng 100% (chỉ chạy truy vấn đọc).
  - `moneylens.smartsnap.scan-transactions.enabled=false` được giữ nguyên.
  - Không tự triển khai migration, không tạo/sửa backup, không chuyển sang SS-02.
  - Đang chờ người dùng xem xét báo cáo và phê duyệt bước tiếp theo (tạo & xác minh backup mới trước khi cấp phép thực thi migration).
