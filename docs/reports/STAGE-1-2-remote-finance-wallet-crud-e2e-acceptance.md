# Báo cáo nghiệm thu E2E Stage 1.2 — Remote Finance Wallet CRUD

**Thời điểm kiểm tra:** `2026-12-04 10:01–10:18 +07:00`  
**Workspace:** `D:\doan2`  
**Kết luận:** **`BLOCKED`** — Dừng trước mọi thao tác build/cài APK và trước mọi mutation (TASK A & TASK B chưa thỏa điều kiện môi trường đang hoạt động).

---

## 1. Tóm tắt nguyên nhân `BLOCKED`

Mặc dù bằng chứng khởi động trước đó ghi nhận QA Backend từng chạy ở PID `26480` với JDBC URL `jdbc:mariadb://localhost:49851/moneylens_qa_8a51138633f64c8da45190bf96d6dffb`, tại thời điểm thực thi **TASK A — Xác minh QA Runtime**:
1. **QA Backend (`8082`) KHÔNG còn chạy:**
   - PID `26480` không tồn tại (`tasklist /FI "PID eq 26480"` trả về `INFO: No tasks are running which match the specified criteria.`).
   - Cổng `8082` không có tiến trình lắng nghe (`netstat -ano` trống; `GET http://127.0.0.1:8082/api/v1/finance/wallets` trả lỗi `Unable to connect to the remote server`).
   - Tiến trình `java.exe` duy nhất đang chạy là PID `14296` (`GradleDaemon 9.3.1`).
2. **Container MariaDB QA (`mariadb:10.4.32`) KHÔNG còn hoạt động:**
   - `docker ps` trống (0 container đang chạy).
   - Cổng `49851` không lắng nghe.
   - `docker ps -a` không còn container `moneylens_qa_8a51138633f64c8da45190bf96d6dffb` (đã bị Testcontainers/Ryuk dọn khi tiến trình QA Backend trước đó kết thúc).
3. **Android Emulator (`emulator-5554`) KHÔNG đang chạy:**
   - `adb devices -l` trả về danh sách trống (`adb -s emulator-5554 reverse --list` báo `error: device 'emulator-5554' not found`).
   - Trên máy có 2 AVD cấu hình là `MoneyLens_QA_Device` và `Pixel_6_Pro`, nhưng chưa có AVD nào được khởi động.

Theo nguyên tắc bắt buộc của quy trình: *"Nếu không thể chứng minh môi trường cô lập, dừng trước mọi mutation"* và *"Không khởi động lại QA Backend / Không dừng tiến trình do người dùng quản lý"*, phiên kiểm thử đã **dừng ngay tại TASK A**, không build/cài APK lên thiết bị, không khởi chạy emulator/backend tự ý và không đánh dấu PASS cho bất kỳ test E2E nào chưa chạy.

---

## 2. QA Runtime & Bằng chứng cô lập Database (TASK A)

| Hạng mục xác minh | Kỳ vọng | Thực tế quan sát tại `2026-12-04 10:01` | Kết quả |
|---|---|---|---|
| QA Backend cổng `8082` (`QaFinanceServerRunner`) | Đang chạy (tham chiếu PID `26480`) | Không lắng nghe cổng `8082`; PID `26480` không tồn tại; `java.exe` chỉ có `GradleDaemon` (PID `14296`) | **FAIL / NOT RUNNING** |
| Container MariaDB QA (`mariadb:10.4.32`) | Đang `Up`, schema `moneylens_qa_<32hex>`, port `!= 3306` | Docker daemon phản hồi được nhưng `docker ps` trống; port `49851` không lắng nghe | **FAIL / NOT RUNNING** |
| Guarded DataSource & cô lập khỏi `moneylens_db` | Không nối `127.0.0.1:3306` | Không có kết nối QA nào tới `3306` (XAMPP `mysqld` PID `6764` chạy trên `3306`; Backend `8081` cũng không chạy) | **UNVERIFIABLE (QA offline)** |
| Email QA in-memory (`qa-in-memory`) | Không gửi SMTP thật | Đã xác minh ở cấu hình tĩnh [`QaFinanceServerRunner.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java); runtime hiện không chạy | **NOT RUNNING** |

---

## 3. APK Base URL & Emulator Serial (TASK B)

- **Emulator / ADB hiện tại:** Không có thiết bị nào online (`adb devices -l` trống; `emulator-5554` không kết nối).
- **AVD sẵn có trên máy:** `MoneyLens_QA_Device`, `Pixel_6_Pro` (chưa boot).
- **APK & `BuildConfig` hiện tại trên đĩa (chưa thay đổi):**
  - [`BuildConfig.java`](file:///D:/doan2/app/build/generated/source/buildConfig/debug/com/moneylens/app/BuildConfig.java): `API_BASE_URL = "http://127.0.0.1:8081/"`, `REGISTRATION_MODE = "OTP"`.
  - [`local.properties`](file:///D:/doan2/local.properties): `moneylens.debugApiBaseUrl=http://127.0.0.1:8081/` (giữ nguyên không sửa).
- **APK QA (`http://127.0.0.1:8082/`) & `adb reverse tcp:8082`:** Chưa thực hiện vì dừng trước bước build/cài đặt do TASK A chưa đạt và `emulator-5554` chưa chạy.

---

## 4. Kết quả Test Case TC01 – TC08

> Toàn bộ TC01–TC08 chưa được thực thi trên emulator vì QA Backend `8082` và `emulator-5554` đều không chạy tại thời điểm kiểm tra.

| Mã TC | Tên kịch bản | Trạng thái | Ghi chú / Bằng chứng |
|---|---|---|---|
| **TC01** | Danh sách ví (tab Máy chủ, tổng số dư, Empty) | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |
| **TC02** | Tạo ví (`QA_STAGE_1_2_<unique_suffix>`, Ngân hàng, `500000` VND, 1 lần bấm) | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |
| **TC03** | Chi tiết và chỉnh sửa (`750000` VND, không sửa trực tiếp số dư hiện tại) | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |
| **TC04** | Đặt ví mặc định & persistence sau refresh | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |
| **TC05** | Archive và Restore (kèm điều kiện ví mặc định / ví cuối) | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |
| **TC06** | Conflict `409` và chống gửi trùng | **BLOCKED** | Chưa chạy trên emulator (120/120 unit test trước đó đã PASS) |
| **TC07** | Local Isolation (tab Trên thiết bị, `FinanceStore`/`TransactionStore`) | **BLOCKED** | Chưa kiểm chứng E2E trên emulator; chưa chạm dữ liệu app trên thiết bị |
| **TC08** | Account Isolation (đăng xuất QA1, đăng nhập QA2) | **BLOCKED** | Chưa chạy do QA Backend `8082` và `emulator-5554` offline |

---

## 5. Giá trị số dư, Persistence & Chống mutation trùng

- **Giá trị số dư thực tế (E2E):** Chưa ghi nhận được vì chưa có giao dịch/ví E2E nào được chạy trên emulator.
- **Bằng chứng persistence sau refresh (E2E):** Chưa ghi nhận được (`BLOCKED`).
- **Bằng chứng chống mutation trùng (E2E):** Chưa ghi nhận được trên emulator (`BLOCKED`). Bằng chứng unit test từ lần nghiệm thu code trước (`120/120` targeted Android unit tests PASS) giữ nguyên, không chạy lại.

---

## 6. Local Data Preservation & Git Preservation

- **Local Data Preservation (`FinanceStore` / `TransactionStore` & `moneylens_db`):**
  - Không build/cài APK, không chạy `pm clear`, không `uninstall`, không gọi API ghi vào `moneylens_db` (`3306`) hay `8081`.
  - [`local.properties`](file:///D:/doan2/local.properties) giữ nguyên `moneylens.debugApiBaseUrl=http://127.0.0.1:8081/`.
- **Git Preservation:**
  - `HEAD` trước và sau: `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` (không đổi).
  - Working tree (`git status --porcelain=v1 -uall`): `473` entries trước khi tạo báo cáo này (sau khi tạo file báo cáo mới này tăng lên `474` entries), không có file mã nguồn hay cấu hình nào bị sửa; không chạy `git reset`, `git clean`, `git checkout`, `git restore`, `git commit`, hay `git push`.

---

## 7. Trạng thái môi trường sau kiểm thử

- **Port `8081` (Local Backend):** Không chạy.
- **Port `8082` (QA Backend):** Không chạy.
- **Port `3306` (XAMPP MariaDB):** Đang lắng nghe (PID `6764`, không chạm vào).
- **Docker Engine:** Đang hoạt động (`docker ps -a` phản hồi bình thường), `0` container đang chạy.
- **ADB / Emulator:** `0` thiết bị đang kết nối.

---

## 8. Hạng mục còn PENDING & Điều kiện chạy lại E2E

### Hạng mục PENDING
1. Khởi chạy và giữ tiến trình **QA Backend `8082`** sống suốt phiên E2E (`D:\doan2\backend\start-qa.ps1` hoặc Run Configuration `MoneyLens QA Backend`).
2. Khởi chạy emulator QA **`MoneyLens_QA_Device`** (trên `emulator-5554`, đảm bảo không dùng `Pixel_6_Pro` nếu đang có dữ liệu thật hoặc kiểm tra đã đăng xuất sạch).
3. Thực hiện lại **TASK A → TASK B → TASK C (TC01–TC08) → TASK D** khi cả `8082`, container `mariadb:10.4.32`, và `emulator-5554` đều đang online đồng thời.

### Kết luận cuối cùng
**`BLOCKED`** — Chưa đủ điều kiện môi trường QA runtime đang hoạt động để thực thi E2E; dừng tại đây và chờ bạn khởi động lại `start-qa.ps1` + emulator QA hoặc phản hồi hướng xử lý trước khi tiếp tục (chưa chuyển sang Stage 1.3).
