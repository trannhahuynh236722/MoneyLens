# BÁO CÁO ĐIỀU TRA LỖI BACKUP — SS-02P.3B DEBUG TASK
## BACKUP FAILURE INVESTIGATION (`backup-moneylens.manual.ps1`)

- **Dự án:** MoneyLens — Smart Snap AI V2
- **Thời điểm điều tra:** `2026-12-05 19:00 +07:00`
- **Workspace:** `D:\doan2`
- **Chế độ thực hiện:** Điều tra chỉ đọc (không chạy lại backup, không chạy `mysqldump`, không sửa script, không xóa file partial, không đụng vào `moneylens_db`).
- **Kết luận:** **`ROOT CAUSE CONFIRMED`**

---

## 1. Tóm tắt sự cố

Lệnh chạy thủ công [backup-moneylens.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1) với tham số:
- `-BackupRoot 'D:\MoneyLens-private-backups'`
- `-DatabaseUser 'moneylens_app'`
- `-XamppBin 'C:\xampp-new2\mysql\bin'`
- `-WritersAndDdlPaused`

đã vượt qua **Password prompt 1** (kiểm tra metadata qua `mysql.exe`), tạo thư mục backup mới, sau đó thất bại ở **Password prompt 2** (full database export qua `mysqldump.exe`) và ném lỗi tại dòng 72:

> `Backup failed. Partial export remains private and MUST NOT be treated as recoverable; inspect errors locally without sharing payloads.`

---

## 2. Nguyên nhân gốc rễ (Root Cause)

**`ROOT CAUSE CONFIRMED` — Thiếu quyền `EVENT` trên `moneylens_db` đối với tài khoản `'moneylens_app'@'localhost'` khi `mysqldump.exe` thực thi tham số `--events`.**

- Nội dung log lỗi thực tế trong `dump-errors.private.log` (`133 bytes`):
  ```text
  mysqldump.exe: Couldn't execute 'show events': Access denied for user 'moneylens_app'@'localhost' to database 'moneylens_db' (1044)
  ```
- Kết quả kiểm tra chỉ đọc trên `information_schema.USER_PRIVILEGES` và `information_schema.SCHEMA_PRIVILEGES` xác nhận `'moneylens_app'@'localhost'` hiện chỉ có các quyền DML tối thiểu (`least-privilege`):
  - Cấp toàn cục: `USAGE` (`IS_GRANTABLE = NO`)
  - Cấp schema `moneylens_db`: chỉ có `SELECT`, `INSERT`, `UPDATE`, `DELETE` (`IS_GRANTABLE = NO`)
  - **Không có** quyền `EVENT` (cũng như không có `TRIGGER`, `SHOW VIEW`, `LOCK TABLES`).
- Khi dòng 69 của `backup-moneylens.manual.ps1` truyền `--routines --events --triggers` cho `mysqldump.exe`, sau khi dump xong cấu trúc và dữ liệu các bảng vào `moneylens.sql.partial`, `mysqldump.exe` gọi `SHOW EVENTS` trên `moneylens_db` và bị MariaDB `10.4.32` từ chối với **Error 1044 (`Access denied`)**.
- Nguyên nhân **không phải** do sai mật khẩu (Prompt 1 và phần dump bảng của Prompt 2 đều đã xác thực thành công), **không phải** do sai phiên bản binary XAMPP, **không phải** do lỗi pipe/encoding PowerShell, và **không phải** do thiếu dung lượng ổ đĩa hay lỗi ACL.

---

## 3. Kết quả chẩn đoán bắt buộc

| Hạng mục kiểm tra | Kết quả xác minh |
|---|---|
| **Thao tác thất bại chính xác** | Lệnh gọi `& $dump @dumpArgs` tại dòng 70 của `backup-moneylens.manual.ps1` (ném ngoại lệ tại dòng 72); cụ thể bên trong `mysqldump.exe` là câu lệnh `SHOW EVENTS` sinh ra từ tùy chọn `--events` (dòng 69). |
| **Native process exit code** | **Không được ghi trực tiếp vào log** (script không lưu `$LASTEXITCODE` ra file trước khi `throw`). Tuy nhiên, vì `moneylens.sql.partial` tồn tại và khác rỗng (`45,349 bytes > 0`), điều kiện duy nhất kích hoạt dòng 71–72 là **`$LASTEXITCODE -ne 0`**; theo log lỗi MariaDB `(1044)`, `mysqldump` kết thúc khác `0` ngay khi `SHOW EVENTS` bị từ chối. |
| **Thông báo lỗi đã làm sạch (sanitized)** | `mysqldump.exe: Couldn't execute 'show events': Access denied for user 'moneylens_app'@'localhost' to database 'moneylens_db' (1044)` *(đã kiểm tra toàn bộ log `133 bytes`, không chứa mật khẩu, hash, OTP, token hay dữ liệu giao dịch)*. |
| **Client binaries sử dụng ở Prompt 1 & 2** | **Đúng binary kỳ vọng.** Dòng 27–33 xác minh `C:\xampp-new2\mysql\bin\mysql.exe` (Prompt 1) và `C:\xampp-new2\mysql\bin\mysqldump.exe` (Prompt 2), cả hai đều là `10.4.32-MariaDB`. Prompt 1 (`SELECT VERSION/DATABASE/@@port` & kiểm tra non-InnoDB) đã thành công (`exit 0`). |
| **Lệnh native đầy đủ tại bước thất bại** | `C:\xampp-new2\mysql\bin\mysqldump.exe --no-defaults --protocol=TCP --host=127.0.0.1 --port=3306 --user=moneylens_app --password --default-character-set=utf8mb4 --single-transaction --quick --skip-lock-tables --routines --events --triggers --hex-blob --default-character-set=utf8mb4 --skip-add-drop-table --log-error=<run>\dump-errors.private.log --result-file=<run>\moneylens.sql.partial moneylens_db` |
| **Cơ chế bắt output/error/exit code** | SQL xuất trực tiếp ra file nhị phân qua `--result-file=$partial` (không qua pipe text PowerShell); stderr của `mysqldump.exe` ghi ra `--log-error=$dumpErrors`; kiểm tra thành công bằng `$LASTEXITCODE -ne 0`, sự tồn tại và kích thước `> 0` của `$partial`. |
| **Thư mục backup lỗi mới nhất & artifact** | `D:\MoneyLens-private-backups\moneylens-backup-20261205T115049608Z-a243205cc3d64bbb9d98a58394e83d89`<br>• `moneylens.sql.partial`: `45,349 bytes`, tạo `18:50:49.759 +07:00`, sửa lần cuối `18:50:57.808 +07:00` (KHÔNG hoàn chỉnh, chưa đổi tên thành `moneylens.sql`)<br>• `dump-errors.private.log`: `133 bytes`, tạo `18:50:57.351 +07:00`, sửa lần cuối `18:50:57.808 +07:00`<br>• `manifest.json`, `moneylens.sql`, `moneylens.sql.sha256`, `data-baseline.sql`: **không tồn tại**<br>• ACL thư mục: `Protected=True`, chỉ cho phép `NT AUTHORITY\SYSTEM` và `Tran Huynh Chi` (`FullControl`). |
| **Bản xuất partial có chưa hoàn chỉnh không?** | **CÓ — CHƯA HOÀN CHỈNH.** Quá trình dump bị ngắt tại `SHOW EVENTS`, chưa qua `Move-Item` thành `moneylens.sql`, chưa xuất `data-baseline.sql` (Prompt 3) và chưa sinh `manifest.json` / `.sha256`. Tuyệt đối không sử dụng file `.partial` này để phục hồi. |
| **Dung lượng đĩa đích `D:\`** | **Đủ dung lượng.** Ổ `D:\` định dạng `NTFS`, còn trống `62,936,780,800 bytes` (`58.61 GB`). |
| **Thay đổi trên `moneylens_db` nguồn** | **KHÔNG phát hiện thay đổi.** Kiểm tra chỉ đọc (`START TRANSACTION READ ONLY ... ROLLBACK`) xác nhận: `24` bảng `InnoDB`, `0` routines, `0` triggers, `0` events; số dòng giữ nguyên như trước khi chạy backup (`users=2`, `categories=20`, `wallets=0`, `transactions=0`, `snaps=0`, `password_resets=8`, `pending_registrations=3`). Backend `8081` và Apache vẫn đang dừng; chỉ `mysqld.exe` (`PID 5004`) đang chạy. |
| **Trạng thái Root Cause** | **`CONFIRMED`** |

---

## 4. Đề xuất khắc phục nhỏ nhất và an toàn nhất (Chưa thực thi)

> **Không sửa `backup-moneylens.manual.ps1` ở thời điểm hiện tại.** Tài liệu [backup-verification.md](file:///D:/doan2/backend/docs/migrations/readiness/backup-verification.md#L10-L13) và line `48` quy định rõ tài khoản backup phải đọc/export đầy đủ `tables/views, triggers, routines and events` và mọi sửa đổi script sẽ làm mất hiệu lực SHA-256 đã kiểm duyệt (`66EAAEAA780C070CF26CC12C53D641099D636BD6C3A6E2929A8E4C7005D07430`). Do đó **không bỏ `--events`** khỏi script.

### Phương án A — Khuyến nghị (Không sửa script, giữ nguyên least-privilege cho `moneylens_app`)
`backup-moneylens.manual.ps1` đã tham số hóa `-DatabaseUser` (không hardcode `moneylens_app`). Vì vậy có thể giữ nguyên quyền tối thiểu (`SELECT, INSERT, UPDATE, DELETE`) cho tài khoản runtime `moneylens_app` và chạy backup bằng một tài khoản có quyền dump metadata (ví dụ tạo một tài khoản backup chỉ đọc chuyên biệt hoặc dùng `root` cục bộ nếu đã cấu hình mật khẩu):

```sql
-- Tùy chọn khuyến nghị nếu tạo tài khoản backup chỉ đọc tách biệt khỏi app runtime:
GRANT SELECT, SHOW VIEW, TRIGGER, EVENT, LOCK TABLES ON moneylens_db.* TO 'moneylens_backup'@'127.0.0.1' IDENTIFIED BY '<mật-khẩu-riêng>';
GRANT SELECT, SHOW VIEW, TRIGGER, EVENT, LOCK TABLES ON moneylens_db.* TO 'moneylens_backup'@'localhost' IDENTIFIED BY '<mật-khẩu-riêng>';
```

Sau đó gọi lại đúng script gốc với `-DatabaseUser 'moneylens_backup'` (hoặc tài khoản admin cục bộ hiện có).

### Phương án B — Nhỏ nhất nếu chủ sở hữu muốn tiếp tục chạy bằng `moneylens_app`
Chỉ cấp bổ sung quyền `EVENT` (cùng `SHOW VIEW`, `TRIGGER` để đủ điều kiện `mysqldump --routines --events --triggers` trên các đối tượng thuộc `moneylens_db`) cho `'moneylens_app'@'localhost'` và `'moneylens_app'@'127.0.0.1'` — tuyệt đối không cấp quyền DDL hay quyền toàn cục:

```sql
GRANT EVENT, TRIGGER, SHOW VIEW ON moneylens_db.* TO 'moneylens_app'@'localhost';
GRANT EVENT, TRIGGER, SHOW VIEW ON moneylens_db.* TO 'moneylens_app'@'127.0.0.1';
```

*(Lưu ý: sau khi cấp quyền này, cần lưu ý cho các lần chạy `reset-moneylens-app-password.ps1` về sau rằng baseline `SHOW GRANTS` của `moneylens_app` đã bao gồm thêm các quyền này.)*

---

## 5. Điểm dừng & bước chờ phê duyệt

- Chưa sửa script [backup-moneylens.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1).
- Chưa chạy lại backup hoặc `mysqldump`.
- Giữ nguyên thư mục partial `moneylens-backup-20261205T115049608Z-a243205cc3d64bbb9d98a58394e83d89` và toàn bộ các bản backup ngày `2026-12-01` / `2026-12-02`.
- Giữ nguyên `mysqld.exe` đang chạy trên cổng `3306`; chưa bật Backend/Apache; chưa chạy migration UP/DOWN; chưa bật feature flag.
- Đang chờ bạn chọn Phương án A hoặc Phương án B và xác nhận cho phép thử lại backup.
