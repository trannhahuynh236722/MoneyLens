# Báo cáo QA Gate — Preflight An toàn Database cho E2E Stage 1.2

**Thời điểm kiểm tra:** `2026-12-03 21:55 +07:00`  
**Workspace:** `D:\doan2`  
**Mục tiêu:** Xác minh chính xác Database đích của Backend và cấu hình kết nối Android Emulator trước khi thực hiện bất kỳ thao tác CRUD E2E nào cho **Stage 1.2 — Remote Finance Wallet CRUD**.

---

## Bảng tóm tắt nhanh

| Backend | Port | Database đích | Trạng thái tiến trình | Có an toàn để test CRUD? |
|---|---|---|---|---|
| Local | `8081` | `jdbc:mariadb://127.0.0.1:3306/moneylens_db` (XAMPP MariaDB PID `5236`) | Đang chạy (PID `19932`) | **KHÔNG (UNSAFE — DB thật)** |
| QA | `8082` | Ephemeral Testcontainers `mariadb:10.4.32` (`moneylens_qa_<32hex>`, chặn cổng `3306`) | **Chưa chạy** (Docker Desktop chưa bật) | **CHƯA SẴN SÀNG (Offline / Blocked)** |

---

## 1. Cấu hình Backend 8081 (Local Backend)

Kiểm chứng từ các tệp cấu hình (mọi secret đều được che/không ghi vào báo cáo):
- [`backend/src/main/resources/application.properties`](file:///D:/doan2/backend/src/main/resources/application.properties):
  - `server.port=8081`
  - `spring.config.import=optional:file:.env[.properties],optional:file:./backend/.env[.properties],optional:file:./application-local.properties,optional:file:./backend/application-local.properties`
  - `spring.datasource.url=jdbc:mariadb://127.0.0.1:3306/moneylens_db`
  - `spring.datasource.username=moneylens_app`
  - `spring.datasource.password=${MONEYLENS_DB_PASSWORD}`
  - `spring.sql.init.mode=never`
- [`backend/start-local.ps1`](file:///D:/doan2/backend/start-local.ps1):
  - Cố định `$FixedLocalPort = 8081`.
  - Bắt buộc MariaDB trên cổng `3306` phải đang lắng nghe và có thư mục `data\moneylens_db` trên đĩa.
  - Chặn mọi biến môi trường ghi đè datasource (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_PROFILES_ACTIVE`, v.v.) và chạy `com.moneylens.backend.MoneylensBackendApplication --server.port=8081`.
- `backend/.env` và `backend/application-local.properties`:
  - Đều tồn tại trên máy.
  - Trong `backend/.env`, `MONEYLENS_DB_PASSWORD` và `MONEYLENS_JWT_SECRET` đang là chuỗi placeholder khớp [`.env.example`](file:///D:/doan2/.env.example) (`replace_with_mariadb_app_password`, `replace_with_base64_encoded_jwt_secret`); `MAIL_PROVIDER=smtp`.
  - `backend/application-local.properties` cấu hình `moneylens.auth.registration.mode=otp_required`, `moneylens.auth.otp.require-verified-registration=true`, và đọc mật khẩu/secret qua biến môi trường (đã ẩn toàn bộ secret).
- Biến môi trường hệ thống:
  - `[Process]` và `[User]` có `MONEYLENS_JWT_SECRET` (đã ẩn giá trị). Không có `SPRING_DATASOURCE_*` hay `SPRING_PROFILES_ACTIVE` đang được thiết lập.

---

## 2. Cấu hình Backend 8082 (QA Backend)

Kiểm chứng từ cấu hình & mã nguồn QA:
- [`backend/start-qa.ps1`](file:///D:/doan2/backend/start-qa.ps1):
  - Cổng mặc định `8082` (từ chối tuyệt đối cổng `8081`).
  - Kiểm tra Docker Engine sẵn sàng và khả năng chạy image `mariadb:10.4.32`.
  - Chặn khởi động nếu phát hiện bất kỳ biến môi trường ghi đè DB/Spring nào (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_PROFILES_ACTIVE`, `MONEYLENS_DB_PASSWORD`, v.v.).
  - Xóa các biến secret cá nhân kế thừa từ User/Process (`MONEYLENS_JWT_SECRET`, `MONEYLENS_OTP_SECRET`, `MONEYLENS_PASSWORD_RESET_SECRET`, `MONEYLENS_SMTP_*`, `MONEYLENS_GOOGLE_CLIENT_ID`) khỏi tiến trình con trước khi khởi chạy JVM.
  - Chạy [`QaFinanceServerRunner`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java).
- [`QaFinanceServerRunner.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java) & [`QaMariaDbSupport.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaMariaDbSupport.java):
  - Tự tạo container Docker `mariadb:10.4.32` tạm thời (`withReuse(false)`), cổng JDBC động từ Testcontainers (**từ chối cứng cổng `3306`**), schema ngẫu nhiên `moneylens_qa_<32hex>`, tự xóa khi dừng tiến trình.
  - Tự chạy schema DDL + migration + seed tài khoản tổng hợp (`qa.finance101@example.com`, `qa.finance202@example.com`).
  - Dùng `moneylens.email.provider=qa-in-memory`, `moneylens.email.qa-enabled=true`, `moneylens.auth.google.enabled=false`.
- [`backend/src/test/resources/application.properties`](file:///D:/doan2/backend/src/test/resources/application.properties):
  - Classpath test mặc định dùng `NoDatabaseDataSource` (`jdbc:moneylens-qa-disabled:`) để ngăn unit test chạm DB thật.

---

## 3. Database đích của từng Backend

- **Backend `8081` (Local):** Kết nối tới **MariaDB XAMPP `127.0.0.1:3306`**, database **`moneylens_db`**, user **`moneylens_app`**. Đây là database thật lưu dữ liệu ứng dụng tại local.
- **Backend `8082` (QA via `start-qa.ps1`):** Khi được khởi động bằng `start-qa.ps1` / `QaFinanceServerRunner`, chỉ kết nối tới **Testcontainers `mariadb:10.4.32`** trên cổng động `!= 3306` với schema cô lập **`moneylens_qa_<32hex>`**. *(Lưu ý: `backend/target/qa-backend.log` cũ ngày `2026-11-26` ghi nhận script cũ từng chạy JAR production trên cổng `8082`, nhưng hiện tại không có tiến trình nào chạy trên `8082`.)*

---

## 4. Kết quả xác minh thực tế (Tiến trình, Port, TCP, SQL Read-Only, Docker)

1. **Port `8081` (ĐANG CHẠY):**
   - `netstat -ano`: `0.0.0.0:8081 LISTENING`, **PID `19932`**.
   - `Get-Process`: `java.exe` (`eclipse_adoptium-21-amd64-windows.2`), khởi động lúc `12/3/2026 1:12:48 PM`.
   - `jcmd 19932 VM.command_line`:
     - Lệnh: `com.moneylens.backend.MoneylensBackendApplication --server.port=8081`
     - `user.dir`: `D:\doan2\backend`
     - Classpath: `D:\doan2\backend\target\classes` + Maven dependencies (không chứa test/QA classes).
   - Các kết nối TCP của PID `19932`: **10 kết nối `ESTABLISHED` tới `127.0.0.1:3306`** (pool HikariCP nối trực tiếp tới MariaDB cổng `3306`).
   - Kiểm tra HTTP read-only `GET http://127.0.0.1:8081/api/v1/finance/wallets` (không token): trả về `401`.

2. **Port `3306` — MariaDB (ĐANG CHẠY):**
   - `netstat -ano`: `0.0.0.0:3306 LISTENING`, **PID `5236`**.
   - `Get-Process`: `c:\xampp-new2\mysql\bin\mysqld.exe`, khởi động lúc `12/3/2026 12:50:35 PM`.
   - Trên đĩa `c:\xampp-new2\mysql\data\` có thư mục schema `moneylens_db` (cùng nhiều schema local khác).
   - Truy vấn read-only `SELECT DATABASE(), CURRENT_USER(), @@hostname, @@port;` qua `mysql.exe` sử dụng giá trị trong `backend/.env` trả về `ERROR 1045 (28000): Access denied for user 'moneylens_app'@'localhost'` do `backend/.env` đang giữ chuỗi placeholder (còn PID `19932` đã nhận mật khẩu thật trong môi trường tiến trình riêng lúc khởi chạy). Tuy không mở được phiên `mysql.exe` mới bằng `.env`, **bằng chứng từ `application.properties`, `user.dir=D:\doan2\backend`, classpath `target\classes` và 10 socket `ESTABLISHED` của PID `19932` -> `127.0.0.1:3306` khẳng định chắc chắn Backend `8081` đang nối vào MariaDB `127.0.0.1:3306` / `moneylens_db`.**

3. **Port `8082` (KHÔNG CHẠY):**
   - `netstat -ano`: không có tiến trình nào lắng nghe trên cổng `8082` (hay `3307`).

4. **Docker Engine:**
   - Tệp thực thi có tại `C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe` (không nằm trong `PATH` mặc định), nhưng **Docker Desktop daemon hiện KHÔNG chạy** (`open //./pipe/dockerDesktopLinuxEngine: The system cannot find the file specified`). Do đó chưa thể kiểm tra container hoặc khởi chạy QA Backend `8082` ngay lúc này.

---

## 5. Đánh giá an toàn dữ liệu

- **Local Backend `8081`: `UNSAFE`**  
  Đang kết nối trực tiếp tới `moneylens_db` trên `127.0.0.1:3306` (`mysqld.exe` PID `5236`). Mọi thao tác CRUD E2E (tạo/sửa/lưu trữ/khôi phục/đặt mặc định ví) trên cổng `8081` sẽ ghi trực tiếp vào dữ liệu thật. **Tuyệt đối không sử dụng cổng `8081` cho kiểm thử CRUD.**
- **QA Backend `8082`: `SAFE` theo thiết kế, nhưng `BLOCKED` ở trạng thái hiện tại**  
  `start-qa.ps1` + `QaFinanceServerRunner` cô lập hoàn toàn DB bằng Testcontainers `mariadb:10.4.32` (`moneylens_qa_<32hex>`, chặn `3306`), nhưng **hiện chưa chạy** vì Docker Desktop chưa khởi động và cổng `8082` chưa mở.

---

## 6. Kiểm tra Android Emulator & Cấu hình kết nối đề xuất

### Trạng thái hiện tại của Emulator & APK
- **ADB devices (`adb devices -l`):** `emulator-5554` (`sdk_gphone16k_x86_64`, `transport_id:2`) — thiết bị emulator QA hợp lệ (không phải `Pixel_6_Pro`).
- **ADB reverse hiện tại (`adb reverse --list`):** `host-12 tcp:8081 tcp:8081` (đang forward tới **Local Backend `8081` — UNSAFE**).
- **Cấu hình [`local.properties`](file:///D:/doan2/local.properties):** `moneylens.debugApiBaseUrl=http://127.0.0.1:8081/`, `moneylens.auth.registrationMode=OTP`.
- **Debug `BuildConfig.java` hiện tại:** `API_BASE_URL = "http://127.0.0.1:8081/"`, `REGISTRATION_MODE = "OTP"`.
- **Debug APK đã build:** `D:\doan2\app\build\outputs\apk\debug\app-debug.apk` (`125,255,101` bytes, build `12/3/2026 9:22:30 PM`) — **đang trỏ cứng `8081`**.
- **Cleartext network security:** [`debug_network_security_config.xml`](file:///D:/doan2/app/src/debug/res/xml/debug_network_security_config.xml) đã cho phép `http://127.0.0.1` và `http://10.0.2.2`.

### Cấu hình kết nối QA đề xuất (chỉ thực hiện sau khi được phê duyệt)
Không cần sửa code hay thay đổi vĩnh viễn [`local.properties`](file:///D:/doan2/local.properties) (vì [`app/build.gradle.kts`](file:///D:/doan2/app/build.gradle.kts) ưu tiên Gradle property `-Pmoneylens.debugApiBaseUrl` trước `local.properties` và task `adbReverseBackend` tự đọc port từ Gradle property này):
1. Mở **Docker Desktop** và chờ Engine sẵn sàng.
2. Khởi chạy **QA Backend** trên cổng **`8082`** bằng `D:\doan2\backend\start-qa.ps1` (hoặc Run Configuration `MoneyLens QA Backend`), xác nhận log xuất hiện `Tomcat started on port 8082` và schema `moneylens_qa_<32hex>`.
3. Chuyển ADB reverse trên `emulator-5554` từ `8081` sang `8082`:
   ```powershell
   adb -s emulator-5554 reverse --remove tcp:8081
   adb -s emulator-5554 reverse tcp:8082 tcp:8082
   ```
4. Build & cài đặt APK debug trỏ `http://127.0.0.1:8082/`:
   ```powershell
   .\gradlew :app:installDebug "-Pmoneylens.debugApiBaseUrl=http://127.0.0.1:8082/"
   ```
   *(Lưu ý: Nếu chạy `start-qa.ps1`, các tài khoản seed mặc định là `qa.finance101@example.com` / `QaFinance101!` và `qa.finance202@example.com` / `QaFinance202!`; `QaFinanceServerRunner` dùng `qa-in-memory` email và tắt Google Sign-In.)*

---

## 7. Những rủi ro còn tồn tại

1. **Rủi ro chạm nhầm DB thật nếu chạy E2E ngay bây giờ:** Cả APK hiện tại (`http://127.0.0.1:8081/`), `local.properties`, `adb reverse` (`tcp:8081`) và server đang sống (`PID 19932` -> `127.0.0.1:3306/moneylens_db`) đều đang trỏ vào DB thật.
2. **Docker Desktop đang tắt:** Không thể khởi chạy `start-qa.ps1` / `QaFinanceServerRunner` (`mariadb:10.4.32`) cho tới khi người dùng bật Docker Desktop.
3. **Biến User Env `MONEYLENS_JWT_SECRET`:** Nếu khởi chạy `QaFinanceServerRunner` thủ công ngoài `start-qa.ps1`, Spring Boot có thể ưu tiên biến môi trường OS `MONEYLENS_JWT_SECRET` hơn `app.setDefaultProperties(...)` trong Java. Cần luôn chạy qua `start-qa.ps1` (script tự clear biến này trong process con).
4. **Cần rebuild APK & thay ADB reverse sau khi QA xong:** Khi chuyển build QA sang `8082`, nhớ khôi phục `adb reverse` nếu quay lại phát triển thông thường với `local.properties`.

---

## 8. Bảo toàn Git & Kết luận

- **Git `HEAD`:** `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` (không thay đổi).
- **Git working tree (`git status --porcelain=v1 -uall`):** `472` entries trước khi tạo báo cáo này (` M`: 49, `AM`: 13, `A `: 2, `??`: 408) — không dùng `git reset`/`clean`/`checkout`/`restore`, không chỉnh sửa mã nguồn hay cấu hình. *(Lưu ý: `git status` chỉ phản ánh trạng thái đường dẫn/chỉ mục, không thay thế đối chiếu nội dung từng byte nếu không có snapshot nội dung gốc.)*
- **Phân loại an toàn Database hiện tại:**
  - Local Backend `8081`: **`UNSAFE`**
  - QA Backend `8082`: **`UNKNOWN / OFFLINE`** tại thời điểm kiểm tra (chưa chạy vì Docker Desktop chưa bật; khi chạy đúng qua `start-qa.ps1` mới đạt **`SAFE`**).

**Trạng thái kết thúc:** **`BLOCKED — cần xử lý môi trường trước`**  
*(Cần bật Docker Desktop, khởi chạy QA Backend `8082` qua `start-qa.ps1`, đổi `adb reverse` sang `8082`, và cài lại `:app:installDebug` với `-Pmoneylens.debugApiBaseUrl=http://127.0.0.1:8082/` trước khi thực hiện E2E CRUD. Đang dừng và chờ phê duyệt của bạn.)*
