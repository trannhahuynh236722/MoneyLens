# Finance Production Database Migration Readiness Runbook (MVP-05E0)

Tài liệu đánh giá mức độ sẵn sàng và quy trình kiểm soát cho việc áp dụng các migration SQL sang database local/production `moneylens_db` (`127.0.0.1:3306`, MariaDB `10.4.32`).

> **TRẠNG THÁI HIỆN TẠI: DEFERRED — CHƯA PHÊ DUYỆT THỰC THI TRÊN `moneylens_db`.**
> Trong phạm vi `MVP-05E0`, **tuyệt đối không** thực thi bất kỳ lệnh DDL/DML nào lên `moneylens_db` (`127.0.0.1:3306`), không sửa file SQL đề xuất đã chốt ở `MVP-05D4Q`, và giữ `moneylens.transactions.idempotency-enabled=false`.

---

## 1. Chuỗi phụ thuộc Migration đã kiểm chứng (Verified Dependency Chain)

Toàn bộ các file SQL đề xuất hiện đang đặt an toàn trong block comment `/* ... */` dưới `backend/docs/migrations/` (chỉ chạy trong Testcontainers QA bằng cách trích xuất block comment).

### 1.1 Thứ tự thực thi bắt buộc (Topological Order)

| Thứ tự | Nhóm | Artifact `UP` (`*.up.sql.proposed`) | Artifact `PREFLIGHT` (`*.preflight.readonly.sql`) | Phụ thuộc tiên quyết (`FK` / `UNIQUE INDEX`) | Tác động lên bảng hiện hữu |
| --- | --- | --- | --- | --- | --- |
| **0 (Auth, nếu chưa có)** | Session Foundation | [`session-foundation.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/session-foundation/session-foundation.up.sql.proposed) | [`users.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/session-foundation/users.preflight.readonly.sql) | `users(user_id)` | `ALTER TABLE users ADD COLUMN auth_version...`; tạo `auth_sessions`, `auth_refresh_tokens`. |
| **1** | Wallets | [`wallets.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/wallets/wallets.up.sql.proposed) | [`wallets.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/wallets/wallets.preflight.readonly.sql) | `users(user_id)` | Chỉ tạo bảng mới `wallets` (không sửa bảng cũ). |
| **2** | Tx–Wallet Assignments | [`transaction-wallet-assignments.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed) | [`transaction-wallet-assignments.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.preflight.readonly.sql) | `users`, `transactions`, `wallets` (bước 1) | **`ALTER TABLE transactions ADD UNIQUE KEY uq_transactions_user_tx`** & **`ALTER TABLE wallets ADD UNIQUE KEY uq_wallets_user_wallet`**; tạo `transaction_wallet_assignments`. |
| **3** | Wallet Transfers | [`wallet-transfers.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed) | [`wallet-transfers.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/wallet-transfers/wallet-transfers.preflight.readonly.sql) | `users`, `wallets` + `uq_wallets_user_wallet` (bước 2!) | Chỉ tạo bảng mới `wallet_transfers`. *(Lỗi `FK` nếu chạy trước bước 2 — đã xác nhận ở `FinalFinanceQaGateMariaDbIntegrationTest`).* |
| **4** | Monthly Budgets | [`monthly-budgets.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/monthly-budgets/monthly-budgets.up.sql.proposed) | [`monthly-budgets.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/monthly-budgets/monthly-budgets.preflight.readonly.sql) | `users`, `categories` | **`ALTER TABLE categories ADD COLUMN owner_scope_id GENERATED ... PERSISTENT, ADD UNIQUE KEY uq_categories_owner_cat`**; tạo `monthly_budgets`. |
| **5** | Savings Goals | [`savings-goals.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/savings-goals/savings-goals.up.sql.proposed) | [`savings-goals.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/savings-goals/savings-goals.preflight.readonly.sql) | `users(user_id)` | Chỉ tạo bảng mới `savings_goals`. |
| **6** | Savings Contributions | [`savings-contributions.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/savings-contributions/savings-contributions.up.sql.proposed) | [`savings-contributions.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/savings-contributions/savings-contributions.preflight.readonly.sql) | `users`, `wallets` (`uq_wallets_user_wallet` bước 2), `savings_goals` (bước 5) | **`ALTER TABLE savings_goals ADD UNIQUE KEY uq_sg_user_goal`**; tạo `savings_contributions`. *(Lỗi nếu chạy trước bước 2 hoặc 5).* |
| **7 (Optional)** | Category Preferences | [`user-category-preferences.up.sql.proposed`](file:///D:/doan2/backend/docs/migrations/category-preferences/user-category-preferences.up.sql.proposed) | [`category-preferences.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/category-preferences/category-preferences.preflight.readonly.sql) | `users`, `categories` | Tạo bảng tùy chọn `user_category_preferences` cho override danh mục hệ thống về sau. |
| **8 (Deferred riêng)** | Tx Idempotency | [`transaction_idempotency.production.sql.proposed`](file:///D:/doan2/backend/docs/migrations/readiness/transaction_idempotency.production.sql.proposed) | [`transaction_idempotency.preflight.readonly.sql`](file:///D:/doan2/backend/docs/migrations/readiness/transaction_idempotency.preflight.readonly.sql) | `users(user_id)` | Tạo `transaction_idempotency`. Chỉ hữu ích khi phối hợp bật `moneylens.transactions.idempotency-enabled=true` & Android gửi header `Idempotency-Key`. |

> **Cảnh báo thứ tự:** Không chạy bước `3` hoặc `6` trước bước `2` (thiếu `uq_wallets_user_wallet`); không chạy bước `6` trước bước `5` (thiếu `savings_goals`); không chạy `transaction_wallet_assignments` trước `wallets`. Chuỗi tuần tự `1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 7` (và `UP -> DOWN -> UP`) đã được xác minh lặp lại trong [`FinalFinanceQaGateMariaDbIntegrationTest`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/FinalFinanceQaGateMariaDbIntegrationTest.java).

---

## 2. Tương thích dữ liệu hiện có trên `moneylens_db`

Theo hồ sơ nền tảng đã ghi nhận ([`backend-01-foundation.md`](file:///D:/doan2/backend/docs/qa/backend-01-foundation.md), [`backup-verification.md`](file:///D:/doan2/backend/docs/migrations/readiness/backup-verification.md)), baseline người dùng từng báo cáo trên `moneylens_db`: `2 users`, `19 categories`, các bảng khác trống, server `10.4.32-MariaDB`, các switch `check_constraint_checks`, `foreign_key_checks`, `unique_checks` bật `ON`.

Các điểm tương thích dữ liệu khi áp dụng lên DB có sẵn dữ liệu:
1. **`users` (`2` dòng hiện hữu):**
   - `wallets`, `savings_goals`, `monthly_budgets`, `wallet_transfers` chỉ cần `users.user_id` dạng `BIGINT NOT NULL PRIMARY KEY` (khớp `user_key_gate`).
   - Lưu ý cột `users.account_status`: các câu truy vấn lock user trong Finance kiểm tra `users(user_id)` tồn tại; khi `SessionMode` bật đòi hỏi `users.auth_version` (từ `session-foundation`).
2. **`categories` (`19` dòng hiện hữu):**
   - Bước `4` (`monthly-budgets`) thêm cột sinh ảo lưu trữ **`owner_scope_id BIGINT GENERATED ALWAYS AS (COALESCE(user_id, 0)) PERSISTENT`** và `UNIQUE KEY uq_categories_owner_cat (owner_scope_id, category_id)`.
   - Vì `category_id` đã là PK duy nhất, `(owner_scope_id, category_id)` đảm bảo không bao giờ xung đột uniqueness trên `19` dòng cũ, đồng thời cho phép `monthly_budgets` ràng buộc FK cả System Category (`user_id IS NULL` -> `owner_scope_id = 0`) lẫn User Category (`owner_scope_id = user_id`).
   - Nếu có bất kỳ cột `categories.is_default` hoặc `is_active` nào không phải `0|1` hoặc dữ liệu cũ bất thường, `monthly-budgets.preflight.readonly.sql` sẽ phát hiện trước khi chạy `ALTER TABLE`.
3. **`transactions` (dữ liệu giao dịch hiện có nếu phát sinh sau baseline):**
   - Bước `2` thêm `UNIQUE KEY uq_transactions_user_tx (user_id, transaction_id)`. Vì `transaction_id` là PK, không bao giờ gây lỗi duplicate key trên bảng `transactions`.
   - Giao dịch cũ chưa gắn ví sẽ ở trạng thái *unassigned* (`assigned = false`); không tự động gán ví trong migration.
   - **Kiểm tra số lẻ `DECIMAL(15,2)`:** Nếu `transactions.amount` có dòng chứa phần thập phân khác `.00`, migration vẫn chạy bình thường, nhưng các API đọc số dư ví và tổng kết ngân sách sẽ trả `calculationStatus = UNAVAILABLE_FRACTIONAL_AMOUNT` an toàn (không làm sai số).
4. **Tính tương thích khi `client_uuid` nullable:**
   - `wallets.client_uuid`, `savings_goals.client_uuid`, `savings_contributions.client_uuid` đều cho phép `NULL` (khi bản ghi không gửi từ client mới hoặc được insert trực tiếp). Trên MariaDB/InnoDB, nhiều dòng có `client_uuid IS NULL` cùng một `user_id` vẫn hợp lệ với `UNIQUE KEY (user_id, client_uuid)`.
5. **Tương tác xóa tài khoản (`DELETE FROM users`):**
   - `FinalFinanceQaGateMariaDbIntegrationTest` đã xác nhận quan hệ khóa ngoại `ON DELETE RESTRICT` giữa `transaction_wallet_assignments`/`wallet_transfers`/`savings_contributions` -> `wallets` (và `monthly_budgets` -> `categories`, `savings_contributions` -> `savings_goals`) với `users` `ON DELETE CASCADE`: muốn xóa vật lý user đang có dữ liệu con có `RESTRICT`, phải xóa từ bảng con hoặc dùng soft-delete `account_status = 'DELETED'`.

---

## 3. Quy trình Backup, Preflight & Rehearsal Bắt buộc (Trước khi xin phê duyệt DDL)

Không chạy DDL trực tiếp lên `moneylens_db` nếu chưa hoàn tất đủ 5 bước sau với quyền xác nhận riêng từ người dùng:

1. **Tạm dừng toàn bộ writer & chạy Backup thủ công:**
   - Tắt Backend `8081`, dừng mọi script/event/writer lên `moneylens_db`.
   - Chạy script backup đã kiểm định [`backup-moneylens.manual.ps1`](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1) lưu ra thư mục NTFS ngoài repo Git (nhập mật khẩu qua prompt ẩn `--password`), kiểm tra exit code `0`, ACL, và SHA-256 của `moneylens.sql` + `data-baseline.sql`.
2. **Diễn tập Restore cô lập (Isolated Restore Rehearsal):**
   - Dùng [`restore-moneylens-isolated.manual.ps1`](file:///D:/doan2/backend/docs/migrations/readiness/restore-moneylens-isolated.manual.ps1) để restore bản backup vào container Docker `mariadb:10.4.32` cô lập hoàn toàn (`network=none`, `tmpfs`, schema `moneylens_restore_<nonce>`), đối chiếu SHA-256 dữ liệu (`data-baseline.sql`) và chạy [`backup-verification.readonly.sql`](file:///D:/doan2/backend/docs/migrations/readiness/backup-verification.readonly.sql).
   - *(Lưu ý kỹ thuật đã xác minh ở [`backup-verification.md`](file:///D:/doan2/backend/docs/migrations/readiness/backup-verification.md): chạy trước `test-restore-streaming.ps1` nếu thay đổi script vận chuyển).*
3. **Chạy toàn bộ Preflight Read-Only trên `moneylens_db`:**
   - Mở phiên `mysql.exe` thủ công (nhập password ẩn), mọi preflight phải bọc hoặc chạy với `START TRANSACTION READ ONLY;` và `ROLLBACK;` (tất cả 7 file `*.preflight.readonly.sql` + `users.preflight.readonly.sql` + `transaction_idempotency.preflight.readonly.sql`):
     - Xác nhận `DATABASE() = 'moneylens_db'`, server `10.4.32-MariaDB`, `InnoDB`, `check_constraint_checks = foreign_key_checks = unique_checks = 1`.
     - Xác nhận không có tên bảng/index/constraint trùng lặp ngoài dự kiến và không có dữ liệu vi phạm CHECK trước khi `CREATE`/`ALTER`.
4. **Thực thi Migration trên bản Restore cô lập trước (Dry-Run):**
   - Chạy chuỗi DDL `1 -> 7` (và `0` nếu cần) trên container `moneylens_restore_<nonce>` trước để đo thời gian, kiểm tra `SHOW CREATE TABLE` và postflight.
5. **Xin phê duyệt rõ ràng cửa sổ bảo trì & thực thi chính thức trên `moneylens_db`:**
   - Chỉ khi các bước 1–4 đạt 100% và người dùng phê duyệt rõ ràng danh sách file + hash + thời điểm thực thi.

---

## 4. Cảnh báo MariaDB 10.4 DDL Implicit Commit & Giới hạn Rollback (`DOWN`)

1. **Implicit Commit:** Trên MariaDB `10.4.32`, mọi câu lệnh `CREATE TABLE`, `ALTER TABLE`, `DROP TABLE`, `DROP INDEX` đều **tự động commit transaction ngầm định** trước và sau khi chạy (`BEGIN` / `ROLLBACK` **không thể** hoàn tác DDL nếu bị lỗi giữa chừng!).
2. **Xử lý lỗi giữa chừng (Partial Failure Recovery):**
   - Nếu một script thất bại ở câu thứ $k$: **DỪNG NGAY LẬP TỨC** — tuyệt đối không chạy lại mù quáng hoặc tự ý `DROP TABLE`.
   - Kết nối ở chế độ **read-only**, chạy `SHOW TABLES;` và `SHOW CREATE TABLE ...;` cho bảng đang dở để biết câu lệnh nào đã commit.
   - Nếu chỉ các bảng rỗng mới tạo bị thiếu index/lỗi, xử lý theo từng bảng đã xác nhận hoặc phục hồi từ bản full backup trước bảo trì.
3. **Giới hạn của các file `*.down.sql.proposed`:**
   - Các file `DOWN` (`wallet-transfers.down.sql.proposed`, `monthly-budgets.down.sql.proposed`, `savings-goals.down.sql.proposed`, `savings-contributions.down.sql.proposed`, `wallets.down.sql.proposed`, `transaction-wallet-assignments.down.sql.proposed`, `user-category-preferences.down.sql.proposed`) đều sử dụng `DROP TABLE IF EXISTS ...` và `ALTER TABLE ... DROP INDEX/COLUMN`.
   - **Nếu DB đã nhận dữ liệu người dùng thật sau khi rollout:** chạy `DOWN` sẽ **xóa vĩnh viễn toàn bộ ví, gán ví, lịch sử chuyển ví, ngân sách, mục tiêu tiết kiệm và đóng góp**. Đồng thời nếu chạy `DOWN` sai thứ tự ngược (ví dụ chạy `wallets.down.sql.proposed` trước khi drop `transaction_wallet_assignments`, `wallet_transfers`, `savings_contributions`), MariaDB sẽ chặn bởi `FK RESTRICT`.
   - **Thứ tự `DOWN` bắt buộc (ngược lại chuỗi `UP`, chỉ dùng khi chưa có dữ liệu cần giữ hoặc đã backup):**
     `7 (category-preferences) -> 6 (savings-contributions) -> 5 (savings-goals) -> 4 (monthly-budgets) -> 3 (wallet-transfers) -> 2 (transaction-wallet-assignments) -> 1 (wallets)`.

---

## 5. Postflight Read-Only Checklist (Sau khi Migration được phê duyệt và hoàn tất)

Chạy kiểm tra `START TRANSACTION READ ONLY;` -> `ROLLBACK;` sau migration:
1. `SHOW TABLES;` đủ toàn bộ bảng mới (`wallets`, `transaction_wallet_assignments`, `wallet_transfers`, `monthly_budgets`, `savings_goals`, `savings_contributions`, tùy chọn `user_category_preferences`).
2. `SHOW CREATE TABLE` từng bảng và 2 bảng gốc `categories`, `transactions` xác nhận:
   - Engine `InnoDB`, charset `utf8mb4_unicode_ci` (riêng `client_uuid` và `budget_month`/`scope_key` là `ascii_bin`).
   - Có đủ `uq_transactions_user_tx`, `uq_wallets_user_wallet`, `owner_scope_id` + `uq_categories_owner_cat`, `uq_sg_user_goal`.
   - Toàn bộ `CHECK` và `FOREIGN KEY` đã đăng ký và biến hệ thống `check_constraint_checks=1`, `foreign_key_checks=1`, `unique_checks=1`.
3. Kiểm tra toàn vẹn số dòng gốc (`COUNT(*)` trên `users`, `categories`, `transactions` bằng đúng giá trị preflight trước bảo trì, không mất hay biến đổi dòng cũ).
4. Chỉ sau khi Postflight PASS mới bật Backend mới; tiếp tục giữ `moneylens.transactions.idempotency-enabled=false` trừ khi có phê duyệt tách riêng cho `transaction_idempotency`.
