# BÁO CÁO NGHIỆM THU — SS-02P.3B.2 / 2A / 2B / 2C: DEDICATED BACKUP ACCOUNT & RECOVERY VERIFICATION

**Ngày thực hiện:** `2026-12-05`  
**Workspace:** `D:\doan2`  
**Target database:** `moneylens_db` (MariaDB `10.4.32`, `C:\xampp-new2\mysql\bin\mysqld.exe`)  
**Historical Verdicts (`2A / 2B`):** `BLOCKED` *(đã giữ nguyên lịch sử tại các Mục 1–10)*  
**Current Final Verdict (`SS-02P.3B.2C`):** **`BACKUP-AND-RESTORE-PASS`** *(Bản backup ngày `2026-12-05` hợp lệ, nguyên vẹn, trùng khớp tuyệt đối với source `moneylens_db` hiện tại và đã phục hồi thành công trong Docker MariaDB `10.4.32` cô lập; xem chi tiết phạm vi Local Migration Recovery vs Production DR tại Mục 11.)*

---

## 1. Root Cause
- Trong đợt kiểm tra `SS-02P.3B`, lệnh `backup-moneylens.manual.ps1` (với tài khoản `moneylens_app`) thất bại khi `mysqldump.exe` gọi `SHOW EVENTS` vì `moneylens_app` chỉ có `SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*` và không có quyền `EVENT` (cũng như `SHOW VIEW`, `TRIGGER`, `SELECT ON mysql.proc` cho các cờ `--routines`, `--triggers`, `--events`).
- Thư mục partial export cũ còn nguyên vẹn tại `D:\MoneyLens-private-backups\moneylens-backup-20261205T115049608Z-a243205cc3d64bbb9d98a58394e83d89` (không bị xóa hay tái sử dụng).

---

## 2. Kết quả kiểm tra Docker (TASK SS-02P.3B.2A — Phần A)

1. **PATH hiện tại:** `docker` không nằm trong biến `PATH` hệ thống (`PATH_DOCKER=` rỗng), đó là lý do lệnh `docker` trần trước đó báo không tìm thấy.
2. **Docker executable thực tế:** Đã tìm thấy tại:
   `C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe`
   - **Version:** `Docker version 29.7.2, build a7dcaa6`
3. **Docker Desktop processes:** Đang chạy (`Docker Desktop`, `com.docker.backend`, `com.docker.build`, `docker-agent`).
4. **Docker Contexts:**
   - `default` → `npipe:////./pipe/docker_engine`
   - `desktop-linux *` (active) → `npipe:////./pipe/dockerDesktopLinuxEngine`
5. **Docker Engine status:** **RUNNING & HEALTHY** (`ServerVersion=29.7.2`, `Context=docker-desktop`). Không cài đặt lại, không prune hay xóa bất kỳ container/image nào.
6. **Tương thích với script restore:** `restore-moneylens-isolated.manual.ps1` dùng `Resolve-MoneyLensDockerExecutable` và `docker context inspect` (yêu cầu endpoint `npipe:`/`unix:`) → hoàn toàn tương thích.

---

## 3. MariaDB Root Authentication Readiness (TASK SS-02P.3B.2A — Phần B)

Kiểm tra read-only trên `127.0.0.1:3306` (`C:\xampp-new2\mysql\bin\mysql.exe`):
- **`USER()` / `CURRENT_USER()`:** `root@localhost` / `root@localhost` (`skip_name_resolve = 0`).
- **Root accounts trong `mysql.user`:** `root@localhost`, `root@127.0.0.1`, `root@::1` — `plugin` mặc định rỗng (`mysql_native_password`), `password_expired = N`, `authentication_string = EMPTY` (XAMPP local development root mặc định).
- **Existing grants (`root@localhost`):** `GRANT ALL PRIVILEGES ON *.* TO 'root'@'localhost' WITH GRANT OPTION` và `GRANT PROXY ON ''@'%' TO 'root'@'localhost' WITH GRANT OPTION`.
- **Kết luận:** Sẵn sàng thực hiện `CREATE USER` và `GRANT` cho `'moneylens_backup'@'localhost'` bằng cơ chế xác thực hiện có (không reset mật khẩu root, không đụng `moneylens_app`).

---

## 4. SQL Creation Plan & Exact Required GRANT (TASK SS-02P.3B.2A — Phần C)

- **Tài khoản & Host:** `'moneylens_backup'@'localhost'` (không dùng `%`).
- **Authentication plugin:** `mysql_native_password` (tương thích 100% MariaDB `10.4.32`).
- **Cú pháp tạo user (chạy khi được phê duyệt):**
  ```sql
  CREATE USER 'moneylens_backup'@'localhost'
      IDENTIFIED VIA mysql_native_password USING PASSWORD('<hidden_strong_password>');
  ```
- **Exact Required GRANT (tối thiểu, không `ALL PRIVILEGES`, không `GRANT OPTION`, không ghi dữ liệu, không `LOCK TABLES` vì script dùng `--skip-lock-tables`):**

| Trạng thái | GRANT / REVOKE |
|---|---|
| **Thường trực (chỉ đọc)** | `GRANT SELECT, SHOW VIEW ON moneylens_db.* TO 'moneylens_backup'@'localhost';`<br>`GRANT SELECT ON mysql.proc TO 'moneylens_backup'@'localhost';` |
| **Tạm thời lúc backup** | `GRANT TRIGGER, EVENT ON moneylens_db.* TO 'moneylens_backup'@'localhost';` |
| **Thu hồi ngay sau backup** *(kể cả khi lỗi)* | `REVOKE TRIGGER, EVENT ON moneylens_db.* FROM 'moneylens_backup'@'localhost';` |

---

## 5. Backup Script Compatibility (TASK SS-02P.3B.2A — Phần D)

Đã rà soát trực tiếp [backup-moneylens.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1):
- Chấp nhận `-DatabaseUser 'moneylens_backup'` (khớp regex `^[A-Za-z0-9_]+$`).
- Dùng `--password` (hidden native prompt 3 lần: metadata check, full export, data-baseline).
- Cấm tuyệt đối biến `MYSQL_PWD` và không truyền password qua process arguments.
- Giữ nguyên `--routines`, `--events`, `--triggers`, `--single-transaction`, `--quick`, `--skip-lock-tables`, `--hex-blob`, `--default-character-set=utf8mb4`.
- **Lưu ý vận hành:** Script không tự cấp/thu hồi `TRIGGER, EVENT`; do đó lệnh gọi backup phải được bọc trong `try { GRANT ... } finally { REVOKE ... }` để đảm bảo thu hồi quyền tạm thời kể cả khi export thất bại.

---

## 6. Quyền của `moneylens_app` trước và sau
**Nguyên trạng 100%:**
- `'moneylens_app'@'localhost'`: `GRANT USAGE ON *.*` + `GRANT SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*` (`mysql_native_password`).
- `'moneylens_app'@'127.0.0.1'`: `GRANT USAGE ON *.*` + `GRANT SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*` (`mysql_native_password`).

---

## 7. Trạng thái Backup & Restore hiện tại
- **Account creation (`moneylens_backup`):** Chưa thực thi (đúng yêu cầu Mục F của `SS-02P.3B.2A`).
- **Backup mới (`exitCode`, `SHA-256`, `manifest`):** Chưa thực thi (chờ phê duyệt & chạy bước tương tác).
- **Restore cô lập (`Docker`):** Chưa thực thi (đã xác nhận Docker `29.7.2` sẵn sàng, chờ có backup mới).
- **Source table inventory (`moneylens_db`):** `24` bảng `InnoDB`, `0` views, `0` triggers, `0` routines, `0` events; `SHOW PROCESSLIST` sạch (không có writer).
- **Backup cũ được bảo toàn:** `moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d` và các thư mục khác giữ nguyên.

---

## 8. Các lệnh tương tác tối thiểu cần chủ dự án thực hiện (sau khi phê duyệt)

1. **Bước 1 — Tạo `'moneylens_backup'@'localhost'` (hidden prompt 2 lần, xóa biến nhớ sau khi chạy):**
```powershell
$p1 = Read-Host 'Nhap mat khau moi cho moneylens_backup (an)' -AsSecureString
$p2 = Read-Host 'Xac nhan lai mat khau (an)' -AsSecureString
$b1 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($p1)
$b2 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($p2)
try {
    $s1 = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b1)
    $s2 = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b2)
    if ($s1 -cne $s2 -or $s1.Length -lt 16) { throw 'Mat khau khong khop hoac duoi 16 ky tu.' }
    $esc = $s1.Replace('\', '\\').Replace("'", "''")
    $sql = @"
CREATE USER 'moneylens_backup'@'localhost' IDENTIFIED VIA mysql_native_password USING PASSWORD('$esc');
GRANT SELECT, SHOW VIEW ON moneylens_db.* TO 'moneylens_backup'@'localhost';
GRANT SELECT ON mysql.proc TO 'moneylens_backup'@'localhost';
FLUSH PRIVILEGES;
SHOW GRANTS FOR 'moneylens_backup'@'localhost';
"@
    $sql | & 'C:\xampp-new2\mysql\bin\mysql.exe' --no-defaults --protocol=TCP --host=127.0.0.1 --port=3306 -u root
} finally {
    $s1 = $null; $s2 = $null; $esc = $null; $sql = $null
    if ($b1 -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b1) }
    if ($b2 -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b2) }
    $p1.Dispose(); $p2.Dispose()
}
```

2. **Bước 2 — Cấp `TRIGGER, EVENT` tạm thời, chạy `backup-moneylens.manual.ps1`, và luôn `REVOKE` trong `finally`:**
```powershell
$mysql = 'C:\xampp-new2\mysql\bin\mysql.exe'
$rootArgs = @('--no-defaults','--protocol=TCP','--host=127.0.0.1','--port=3306','-u','root')
try {
    & $mysql @rootArgs -e "GRANT TRIGGER, EVENT ON moneylens_db.* TO 'moneylens_backup'@'localhost'; FLUSH PRIVILEGES;"
    & 'D:\doan2\backend\docs\migrations\readiness\backup-moneylens.manual.ps1' `
      -BackupRoot 'D:\MoneyLens-private-backups' `
      -DatabaseUser 'moneylens_backup' `
      -XamppBin 'C:\xampp-new2\mysql\bin' `
      -WritersAndDdlPaused
} finally {
    & $mysql @rootArgs -e "REVOKE TRIGGER, EVENT ON moneylens_db.* FROM 'moneylens_backup'@'localhost'; FLUSH PRIVILEGES; SHOW GRANTS FOR 'moneylens_backup'@'localhost';"
}
```

3. **Bước 3 — Chạy restore cô lập trên Docker `mariadb:10.4.32`** *(thay `<BACKUP_DIR>` và `<SHA256>` từ kết quả Bước 2)*:
```powershell
& 'D:\doan2\backend\docs\migrations\readiness\restore-moneylens-isolated.manual.ps1' `
  -BackupDirectory '<BACKUP_DIR>' `
  -ExpectedSha256 '<SHA256>' `
  -RunIsolatedRestore
```

---

## 9. Trạng thái hệ thống & Git
- **MariaDB (`mysqld.exe`, PID `5004`):** RUNNING trên cổng `3306`.
- **MoneyLens Backend (`8081`) & Apache (`80`, `443`):** STOPPED.
- **Git:** HEAD `6fa0c67`, giữ nguyên toàn bộ các thay đổi chưa commit (`234` mục trước nhiệm vụ); không chạy bất kỳ lệnh Git thay đổi nào.

---

## 10. Cập nhật thực thi SS-02P.3B.2B (`2026-12-05 20:15–20:22 +07:00`)

### 10.1. Preflight xác minh lại môi trường (PASS)
- **Tiến trình & cổng:** Chỉ có `mysqld.exe` (`PID 5004`, `C:\xampp-new2\mysql\bin\mysqld.exe`) đang lắng nghe cổng `3306`; Backend (`8081`) và Apache (`80`/`443`) đang `STOPPED`.
- **`SHOW PROCESSLIST`:** Sạch, không có kết nối ghi từ ứng dụng/job/DDL ngoài phiên kiểm tra chỉ đọc của `root`.
- **Kho dữ liệu `moneylens_db`:** MariaDB `10.4.32-MariaDB`, `24` bảng `InnoDB`, `0` views, `0` stored routines, `0` triggers, `0` events.
- **Tài khoản hiện tại:**
  - `'moneylens_backup'@'localhost'` **chưa tồn tại**.
  - `'moneylens_app'@'localhost'` và `'moneylens_app'@'127.0.0.1'` vẫn giữ nguyên 100% quyền tối thiểu (`SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*`, plugin `mysql_native_password`).
  - `'root'@'localhost'` xác thực bình thường qua `--protocol=TCP --host=127.0.0.1 --port=3306`.
- **Dung lượng ổ `D:\`:** Còn trống `58.61 GB` (`62,936,756,224 bytes`).
- **Docker preflight:** Executable `C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe` (`Docker 29.7.2`, context `desktop-linux`, engine `linux/x86_64` RUNNING, image `mariadb:10.4.32` sẵn có `sha256:ee75c0457ab19e1b0a28516fad8066f8dafaac0421b1f05f8852b5c7a819b629`).
- **Xác minh toàn bộ script & helper (`SHA-256` khớp nguyên bản):**
  - `backup-moneylens.manual.ps1`: `66EAAEAA780C070CF26CC12C53D641099D636BD6C3A6E2929A8E4C7005D07430`
  - `restore-moneylens-isolated.manual.ps1`: `47DC1CE89AB0D4E3E03B204583A4CCB264D1E74AB414A31B68110345B329F360` (đã đọc toàn bộ 267 dòng: cưỡng chế `network=none`, `tmpfs` cho `/var/lib/mysql` & `/tmp`, không bind mount, không publish port, schema `moneylens_restore_<nonce>`, `--event-scheduler=OFF`, đối chiếu `dataBaselineSha256`)
  - `restore-streaming.transport.ps1`: `9A2BACD96110A759859C2325E59B9F2849FA35352B8F7C61A04A6E2DD64B7017`
  - `verify-moneylens-restore.manual.ps1`: `A0DCB97D147E6F3E001A798BD1E69818A988F2EA86A8F7C2176B32CD01C603B1`
  - `backup-verification.readonly.sql`: `908C1D86BA7829D95F79CD1279CBC14BABFFEAE3EE688CF818F777698A748010`
- **Git:** `branch = main`, `HEAD = 6fa0c67` (không thay đổi).

### 10.2. Lý do dừng đúng quy trình tại Phase C (Section 3.2)
- Theo **Section 3.2 (Password security)** của `SS-02P.3B.2B`:
  - Mật khẩu cho `'moneylens_backup'@'localhost'` (tối thiểu 16 ký tự) **bắt buộc nhập qua hidden prompt, xác nhận hai lần, không dùng plaintext, không truyền qua tham số dòng lệnh hay `MYSQL_PWD`**, và script [backup-moneylens.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1) cũng yêu cầu **3 lần nhập mật khẩu ẩn trực tiếp qua `--password`**.
  - Quy tắc bắt buộc: *"Nếu môi trường Agent không hỗ trợ hidden interactive input, dừng và yêu cầu chủ dự án nhập mật khẩu trực tiếp trong PowerShell. Không thay thế bằng plaintext."*
- Môi trường shell của Agent không cho phép người dùng nhập trực tiếp bàn phím ẩn (`Read-Host -AsSecureString` / `--password`) mà không đi qua log/tham số tool. Do đó Agent **dừng sạch trước khi tạo user**, chưa tạo `moneylens_backup`, chưa chạy backup mới và chưa chạy restore.

### 10.3. Kết luận cập nhật (SS-02P.3B.2B)
- **FINAL VERDICT:** **`BLOCKED`** *(Dừng ở Phase C — chờ chủ dự án chạy trực tiếp bước nhập mật khẩu ẩn trong PowerShell để tạo `moneylens_backup` và chạy `backup-moneylens.manual.ps1`; ngay sau khi có thư mục backup mới, Agent có thể chạy tiếp toàn bộ Phase F, G, H tự động mà không cần mật khẩu).*
- **Các mục chưa thực hiện (NOT VERIFIED):** Account creation, Authentication plugin thực tế sau tạo, Permanent/Temporary/Revoke grants thực tế, Backup directory/exit code/SHA-256/Manifest mới, Isolated Docker restore & duration & row-count/schema comparison mới.

---

## 11. Cập nhật thực thi SS-02P.3B.2C — Final Backup Verification & Isolated Recovery (`2026-12-05 20:59–21:34 +07:00`)

Sau khi chủ dự án hoàn tất tạo tài khoản `'moneylens_backup'@'localhost'`, cấp `TRIGGER, EVENT` tạm thời, xuất backup thành công (`Export complete.`) và thu hồi `TRIGGER, EVENT` (`TEMPORARY PRIVILEGES REVOKED: PASS`), Agent đã thực hiện đầy đủ các bước xác minh chỉ đọc, phục hồi cô lập trên Docker và đối chiếu toàn vẹn dữ liệu.

### 11.1. Preflight & tính toàn vẹn script readiness (PASS)
- **Tiến trình & cổng:**
  - `mysqld.exe` (`PID 5004`, `C:\xampp-new2\mysql\bin\mysqld.exe`, `10.4.32-MariaDB`) đang chạy và lắng nghe cổng `3306`.
  - MoneyLens Backend (`8081`) và Apache (`80`, `443`) đang `STOPPED`.
  - `SHOW PROCESSLIST` sạch, không có kết nối ghi từ ứng dụng/DDL/job nền.
- **Docker:** `Docker version 29.7.2` (`C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe`), context `desktop-linux` (`linux/x86_64`), image `mariadb:10.4.32` (`sha256:ee75c0457ab19e1b0a28516fad8066f8dafaac0421b1f05f8852b5c7a819b629`).
- **SHA-256 toàn bộ script/SQL readiness (khớp nguyên bản 6/6):**
  - [backup-moneylens.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/backup-moneylens.manual.ps1): `66EAAEAA780C070CF26CC12C53D641099D636BD6C3A6E2929A8E4C7005D07430`
  - [restore-moneylens-isolated.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/restore-moneylens-isolated.manual.ps1): `47DC1CE89AB0D4E3E03B204583A4CCB264D1E74AB414A31B68110345B329F360`
  - [restore-streaming.transport.ps1](file:///D:/doan2/backend/docs/migrations/readiness/restore-streaming.transport.ps1): `9A2BACD96110A759859C2325E59B9F2849FA35352B8F7C61A04A6E2DD64B7017`
  - [verify-moneylens-restore.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/verify-moneylens-restore.manual.ps1): `A0DCB97D147E6F3E001A798BD1E69818A988F2EA86A8F7C2176B32CD01C603B1`
  - [backup-verification.readonly.sql](file:///D:/doan2/backend/docs/migrations/readiness/backup-verification.readonly.sql): `908C1D86BA7829D95F79CD1279CBC14BABFFEAE3EE688CF818F777698A748010`
  - [complete-moneylens-acceptance.readonly.ps1](file:///D:/doan2/backend/docs/migrations/readiness/complete-moneylens-acceptance.readonly.ps1): `39D3B538C74608509C033171E6A6F9EB07FF0EB4648FA9351BA54D067AC68BFF`

### 11.2. Phase F — Kiểm tra tính toàn vẹn backup mới (PASS)
- **Backup directory:** `D:\MoneyLens-private-backups\moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5`
- **Private evidence directory:** `D:\MoneyLens-private-backups\moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5\acceptance-evidence-20261205T142451627Z-ed3aa54209e94fb6af1dc7c33561a7be`
- **`moneylens.sql`:**
  - Dung lượng: `45,875 bytes` (tạo lúc `2026-12-05T20:55:59.8319256+07:00`).
  - SHA-256 thực tế: `63162F27A7DBD20835462EBB89601AC032B46DD2445A0DCA9DDB5C762B37FA57` — **khớp chính xác 100%** với giá trị kỳ vọng, sidecar `moneylens.sql.sha256` và `manifest.json`.
- **`data-baseline.sql`:**
  - Dung lượng: `12,350 bytes`.
  - SHA-256 thực tế: `EC0F8C9A5095EA848434FFC3CA77524C896CB564894D4E2D6C664FF27C9B7E48` — **khớp chính xác 100%** với `manifest.dataBaselineSha256`.
- **`dump-errors.private.log`:** `0 bytes`; không tồn tại file `.partial`.
- **`manifest.json`:** `sourceDatabase = "moneylens_db"`, `serverVersion = "10.4.32-MariaDB"`, `startedUtc = "2026-12-05T13:55:59.8084196Z"`, `completedUtc = "2026-12-05T13:56:08.6985279Z"`, `fullDatabase = true`, `includesRoutines = true`, `includesEvents = true`, `includesTriggers = true`, `writersAndDdlPaused = true`, `sourceSchemaSelectedByDump = false`.
- **Windows ACL:** `Owner = LAPTOP-NMC02OUO\Tran Huynh Chi`, `AreAccessRulesProtected = True`, chỉ cấp `Allow FullControl` cho `NT AUTHORITY\SYSTEM` và `LAPTOP-NMC02OUO\Tran Huynh Chi`.
- **Bảo toàn các backup & partial cũ:** Tất cả thư mục trước đó trong `D:\MoneyLens-private-backups` vẫn giữ nguyên vẹn không chỉnh sửa (`moneylens-backup-20261201T124700667Z-a563d7a038944244b415e4da5229d0d6`, `proxies_priv_corrupt_20261201`, `proxies-priv-repair-backup-20261201T132904809Z`, `moneylens-backup-20261202T085715128Z-pre-migration`, `moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d`, `moneylens-backup-20261205T115049608Z-a243205cc3d64bbb9d98a58394e83d89`).

### 11.3. Phase H — Bảo mật tài khoản `moneylens_backup` & `moneylens_app` (PASS)
- **`'moneylens_backup'@'localhost'`:**
  - `plugin = mysql_native_password`, `password_expired = N` *(không in hash mật khẩu trong báo cáo)*.
  - Quyền hiện có (`SHOW GRANTS`):
    - `GRANT USAGE ON *.* TO 'moneylens_backup'@'localhost'`
    - `GRANT SELECT, SHOW VIEW ON moneylens_db.* TO 'moneylens_backup'@'localhost'`
    - `GRANT SELECT ON mysql.proc TO 'moneylens_backup'@'localhost'`
  - **Xác nhận:** Không còn quyền `TRIGGER`, không còn quyền `EVENT`, không có `GRANT OPTION`, không có quyền ghi (`INSERT/UPDATE/DELETE/CREATE/ALTER/DROP`).
  - **Ghi chú hardening (từ Mục 8):** `GRANT SELECT ON mysql.proc` cho phép đọc metadata stored routine trên toàn bảng hệ thống `mysql.proc` (bao gồm cả schema khác ngoài `moneylens_db` nếu có); trong kỳ hardening tương lai có thể cân nhắc thu hẹp nếu kiến trúc thay đổi (không chỉnh sửa trong phạm vi nhiệm vụ hiện tại).
- **`'moneylens_app'@'localhost'` và `'moneylens_app'@'127.0.0.1'`:** Giữ nguyên 100% (`SELECT, INSERT, UPDATE, DELETE ON moneylens_db.*`, `mysql_native_password`, `password_expired = N`).

### 11.4. Phase G — Restore cô lập trên Docker `mariadb:10.4.32` (PASS)
- **Lệnh thực thi:** [restore-moneylens-isolated.manual.ps1](file:///D:/doan2/backend/docs/migrations/readiness/restore-moneylens-isolated.manual.ps1) với `-BackupDirectory 'D:\MoneyLens-private-backups\moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5' -ExpectedSha256 '63162F27A7DBD20835462EBB89601AC032B46DD2445A0DCA9DDB5C762B37FA57' -RunIsolatedRestore`.
- **Kết quả thực thi:** Hoàn tất thành công (exit code `0`, không throw lỗi).
- **Thời gian đo thực tế:** `2026-12-05T14:04:41.8764424Z` → `2026-12-05T14:05:06.8193045Z` (**`24.939 seconds`**).
- **Thông tin container cô lập (đang giữ nguyên trạng thái running để đối chiếu):**
  - Container Name: `moneylens-restore-be508a25b03746f29ad28c3e84a7951b`
  - Container ID: `932900eabf18a2779c87723b7fe97800577f02d8e5c0c52fa73a43e37ed7734c`
  - QA Schema: `moneylens_restore_be508a25b03746f29ad28c3e84a7951b`
  - Isolation (`docker inspect`): `Image = mariadb:10.4.32`, `NetworkMode = none`, `PersistentMounts = 0`, `Tmpfs = ['/tmp', '/var/lib/mysql']`, `PortBindings = 0`, `@@event_scheduler = OFF`, `moneylens_db` vắng mặt trên container, `State.Running = true`.
- **Checksum dữ liệu sau restore:** `restore-moneylens-isolated.manual.ps1` xác nhận deterministic data dump trên QA khớp `manifest.dataBaselineSha256` (`EC0F8C9A5095EA848434FFC3CA77524C896CB564894D4E2D6C664FF27C9B7E48`).

### 11.5. Đối chiếu Schema, Metadata, Row Counts, FKs & Độ tươi của Source (PASS)

| Hạng mục kiểm tra | Kết quả | Chi tiết xác minh |
|---|---|---|
| **1. `verify-moneylens-restore.manual.ps1`** | **PASS (`exit=0`)** | `13/13` section `MATCH`: `ServerIdentity (1)`, `SqlVariables (4)`, `TableInventory (24)`, `ColumnDefinitions (249)`, `Indexes (141)`, `KeyRelationships (102)`, `ForeignKeyRules (36)`, `CheckConstraints (43)`, `StoredRoutines (0)`, `Triggers (0)`, `Events (0)`, `ExactRowCounts (24)`, `OrphanRelationships (4)` |
| **2. QA Session `sql_mode` & Settings Preservation** | **PASS** | Căn chỉnh session QA `SET SESSION sql_mode='NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION'` khi chạy `backup-verification.readonly.sql`; kiểm tra trước/sau (`@@GLOBAL.sql_mode`, `@@SESSION.sql_mode`, `@@event_scheduler`) không thay đổi (`QA_SETTINGS_PRESERVED = True`) |
| **3. Stored Objects Inventory** | **PASS** | `0` views, `0` triggers, `0` stored routines, `0` events trên cả source và QA |
| **4. FK Mapping & Anti-Join Orphan Check** | **PASS** | `KEY_COLUMN_USAGE` khớp 100% (`FK_MAPPING_MATCH = True`); `36/36` FK groups (trong đó có `7` composite FKs) đều cho `orphan_count = 0` qua `NOT EXISTS` anti-join trên cả source và QA; 4 kiểm tra cơ bản (`transactions_user`, `transactions_category`, `transactions_snap`, `categories_user`) đều `0` |
| **5. QA Schema Boundary** | **PASS** | `unexpected_schema_count = 0`, `source_schema_count = 0` (`moneylens_db` không tồn tại trên container QA) |
| **6. Source Freshness (Live Deterministic Data SHA-256)** | **PASS** | `mysqldump.exe` live từ `moneylens_db` (trong bộ nhớ, không ghi file tạm, chuẩn hóa LF `--result-file`: `12,350 bytes`) cho SHA-256 = `EC0F8C9A5095EA848434FFC3CA77524C896CB564894D4E2D6C664FF27C9B7E48`, khớp 100% `manifest.dataBaselineSha256` → **chưa có bất kỳ sai lệch dữ liệu nào từ lúc backup (`2026-12-05T13:56:08Z`)** |

**Bảng đối chiếu Exact Row Counts (`24/24` bảng, tổng `33` bản ghi trên cả Source và QA):**

| Bảng | Source (`moneylens_db`) | QA (`moneylens_restore_be508...`) | Trạng thái |
|---|---:|---:|---|
| `categories` | `20` | `20` | `MATCH` |
| `password_resets` | `8` | `8` | `MATCH` |
| `pending_registrations` | `3` | `3` | `MATCH` |
| `users` | `2` | `2` | `MATCH` |
| 20 bảng còn lại (`ai_analyses`, `auth_refresh_tokens`, `auth_sessions`, `budget_categories`, `budgets`, `goal_contributions`, `money_memories`, `monthly_budgets`, `products`, `saving_goals`, `savings_contributions`, `savings_goals`, `scan_items`, `snaps`, `transaction_items`, `transaction_wallet_assignments`, `transactions`, `user_preferences`, `wallet_transfers`, `wallets`) | `0` | `0` | `MATCH` |
| **Tổng cộng (`24` bảng)** | **`33`** | **`33`** | **`MATCH`** |

### 11.6. Ràng buộc lưu trữ vật lý, Git & Phân biệt mức độ sẵn sàng
- **Kiểm tra ổ vật lý (`Get-Disk`, `Get-PSDrive`):** Máy chỉ gắn **1 ổ đĩa vật lý duy nhất** (`Disk 0` — `Micron MTFDKCD512TFK`, NVMe), chứa cả phân vùng `C:\` (`57.35 GB` trống) và `D:\` (`58.61 GB` trống). Chưa có bản sao lưu thứ 2 độc lập trên ổ đĩa/thiết bị vật lý khác.
  - **Ý nghĩa phân biệt:**
    - **Local Migration Backup & Recovery Readiness:** **ĐẠT (`BACKUP-AND-RESTORE-PASS`)** — bản backup `2026-12-05` hợp lệ, nguyên vẹn, trùng khớp source hiện tại và đã chứng minh phục hồi được toàn vẹn trong container MariaDB `10.4.32` cô lập (`24.939s`).
    - **Production Disaster-Recovery (DR) hoàn chỉnh:** **CHƯA ĐẠT** — không được xem bản backup lưu cùng ổ NVMe vật lý duy nhất với source database là giải pháp production DR hoàn chỉnh. Trước khi mở khóa/thực thi migration theo runbook nghiêm ngặt, khuyến nghị sao chép thêm 1 bản (và đối chiếu lại SHA-256) sang thiết bị lưu trữ vật lý hoặc máy chủ độc lập.
- **Trạng thái Git:** `branch = main`, `HEAD = 6fa0c67`; kiểm tra cục bộ đường dẫn báo cáo cho thấy `?? docs/reports/SS-02P-3B-2-backup-account-and-recovery-report.md` (không chạy `git status` toàn repo không giới hạn hoặc bất kỳ lệnh Git thay đổi nào).
- **Trạng thái dừng đúng phạm vi:** Không chạy `SS-02P.4` migration, không sửa schema/dữ liệu, không sửa `moneylens_app`, không reset mật khẩu, không bật Backend (`8081`) / Apache (`80/443`), không bật feature flag, giữ nguyên container restore cô lập và các backup cũ.

### 11.7. FINAL VERDICT (`SS-02P.3B.2C`)
- **FINAL VERDICT:** **`BACKUP-AND-RESTORE-PASS`**
  - *Tóm tắt:* Tài khoản `'moneylens_backup'@'localhost'` đạt chuẩn quyền tối thiểu sau thu hồi `TRIGGER, EVENT`; bản backup `moneylens-backup-20261205T135559787Z-cfb6343facf84f6ab67a702fd25a32f5` (`45,875 bytes`, SHA-256 `63162F27A7DBD20835462EBB89601AC032B46DD2445A0DCA9DDB5C762B37FA57`) nguyên vẹn và khớp 100% với `moneylens_db` hiện tại; phục hồi cô lập trên Docker MariaDB `10.4.32` hoàn tất trong `24.939 seconds` với `13/13` metadata sections, `24/24` bảng (`33/33` dòng) và `36/36` FK anti-joins đạt `0` orphan. *(Lưu ý tách biệt: đạt phục hồi cục bộ cho migration gate có phê duyệt riêng; chưa đạt production DR đầy đủ do lưu cùng ổ vật lý duy nhất `Disk 0`.)*


