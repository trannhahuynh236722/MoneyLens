# Isolated Finance + Auth QA Environment Guide (MVP-05E0)

Tài liệu vận hành môi trường QA độc lập cho cả **Auth/Session/Email** và **8 module Finance + Transactions**, bảo đảm **cô lập tuyệt đối** khỏi database thật `moneylens_db` (`127.0.0.1:3306`), Backend thật trên cổng `8081`, và thiết bị cá nhân `Pixel_6_Pro`.

---

## 1. Kiến trúc & Bất biến An toàn (Safety Invariants)

1. **Cô lập Cổng & Process Backend:**
   - Backend QA chạy trên cổng **`8082`** (hoặc `RANDOM_PORT` trong test tự động) — **tuyệt đối từ chối cổng `8081`**.
   - Runner [`QaFinanceServerRunner`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java) và [`QaSessionServerRunner`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaSessionServerRunner.java) chỉ nằm trong `backend/src/test/java/` (không đóng gói vào production JAR).
2. **Cô lập Cơ sở dữ liệu (`MariaDB 10.4.32` Testcontainers):**
   - Hình ảnh Docker bắt buộc: `mariadb:10.4.32` (`QaMariaDbSupport.IMAGE`), không bind host database volume (`withReuse(false)`).
   - Cổng JDBC động từ Testcontainers (hoặc cổng `3307` nếu chạy container thủ công) — [`QaMariaDbSupport`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaMariaDbSupport.java) **chặn cứng cổng `3306`**, chỉ chấp nhận loopback (`127.0.0.1`/`localhost`/`::1`) và tên schema khớp `^moneylens_(qa|ddl)_[0-9a-f]{32}$`.
   - Trước mỗi kết nối JDBC, `SessionQaDataSource` xác minh lại server `10.4.32-MariaDB`, tên catalog khớp, `@@SESSION.sql_mode = 'NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION'`, và `foreign_key_checks = unique_checks = check_constraint_checks = 1`.
   - Default test classpath ([`src/test/resources/application.properties`](file:///D:/doan2/backend/src/test/resources/application.properties)) dùng [`NoDatabaseDataSource`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/NoDatabaseDataSource.java) để ngăn mọi unit test chạm DB thật.
3. **Cô lập Email, OAuth & Secrets:**
   - **Email:** `moneylens.email.provider=qa-in-memory`, `moneylens.email.qa-enabled=true` kích hoạt [`InMemoryEmailSender`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/email/qa/InMemoryEmailSender.java) sau khi [`QaEmailGuard`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/email/qa/QaEmailGuard.java) kiểm tra không phải profile `prod`/`production`/`live` và catalog khớp `moneylens_qa_*`. **Không gọi SMTP ngoài.**
   - **Google Sign-In:** Đặt `moneylens.auth.google.enabled=false` trong QA server (nếu cần test endpoint Google, sử dụng `Mock` verifier ở mức test như `AuthGoogleSignInTest`, không gọi Google certs ngoài khi test tự động).
   - **QA Backdoor Prohibition:** Không có endpoint `/api/internal/qa/**` (đã xác minh qua [`QaHarnessSecurityCloseoutTest`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaHarnessSecurityCloseoutTest.java)).
   - **JWT Secret QA:** Chỉ dùng chuỗi Base64 tổng hợp `AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=`, issuer `moneylens-backend`, `access-token-minutes=30`, `session-qa-enabled=true`.
   - **Error Hygiene:** `server.error.include-message=never`, `spring.web.error.include-message=never`, `spring.web.error.include-stacktrace=never`.

> **Lưu ý về script cũ [`run-qa-backend.bat`](file:///D:/doan2/backend/run-qa-backend.bat):** Script này khởi chạy production JAR (`moneylens-backend-0.0.1-SNAPSHOT.jar`), không chứa `SessionQaDataSource` trong classpath nên không bật được `SessionMode=true` và yêu cầu DB/password thủ công. Đối với QA tích hợp Auth + Finance tự động/bán tự động, sử dụng `FinanceQaServerSmokeMariaDbTest` hoặc `QaFinanceServerRunner` bên dưới.

---

## 2. Cấu trúc Schema & Tài khoản QA được khởi tạo tự động

[`FinanceQaSchemaSupport`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/FinanceQaSchemaSupport.java) áp dụng tuần tự các script DDL trên container QA mới:

1. [`qa/auth-users-contract.sql`](file:///D:/doan2/backend/src/test/resources/qa/auth-users-contract.sql) (`users`)
2. [`qa/session-login-schema.sql`](file:///D:/doan2/backend/src/test/resources/qa/session-login-schema.sql) (`users.auth_version`, `auth_sessions`, `auth_refresh_tokens`)
3. [`qa/email-otp-contract.sql`](file:///D:/doan2/backend/src/test/resources/qa/email-otp-contract.sql) (`pending_registrations`)
4. [`qa/password-reset-contract.sql`](file:///D:/doan2/backend/src/test/resources/qa/password-reset-contract.sql) (`password_resets`)
5. Bảng lõi `snaps`, `categories`, `transactions` (khớp [`qa/mariadb-schema.sql`](file:///D:/doan2/backend/src/test/resources/qa/mariadb-schema.sql))
6. Toàn bộ **7 migration Finance đề xuất** theo đúng thứ tự phụ thuộc:
   - `wallets` -> `transaction-wallet-assignments` -> `wallet-transfers` -> `monthly-budgets` -> `savings-goals` -> `savings-contributions` -> `user-category-preferences`
7. [`qa/transaction-idempotency.sql`](file:///D:/doan2/backend/src/test/resources/qa/transaction-idempotency.sql) (`transaction_idempotency`)

### Tài khoản & Dữ liệu mẫu (Synthetic Seed Only)
| `user_id` | Email QA | Mật khẩu QA | Provider / Status | Dữ liệu seed |
| --- | --- | --- | --- | --- |
| `101` | `qa.finance101@example.com` | `QaFinance101!` | `LOCAL` / `ACTIVE` | Category `11` (`QA own expense`, default), `13` (`inactive`), `14` (`QA own income`) |
| `202` | `qa.finance202@example.com` | `QaFinance202!` | `LOCAL` / `ACTIVE` | Category `12` (`QA other expense`, default), `15` (`QA other income`) |
| `NULL` (System) | — | — | System Category | Category `10` (`QA shared expense`, `EXPENSE`, active) |

---

## 3. Khởi chạy & Kiểm thử Smoke Môi trường QA

### Cách 1: Chạy Smoke Test HTTP Full-Stack tự động (Tự khởi tạo + Tự hủy Container)
Từ `D:\doan2\backend` (PowerShell, JDK 21):
```powershell
.\mvnw.cmd -o -B test "-Dtest=QaSafetyTest,QaHarnessSecurityCloseoutTest,FinanceQaServerSmokeMariaDbTest" "-Dmoneylens.finance.qa.smoke=true" "-Djvm=C:\Users\Tran Huynh Chi\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2\bin\java.exe"
```
Test [`FinanceQaServerSmokeMariaDbTest`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/FinanceQaServerSmokeMariaDbTest.java) thực hiện HTTP thực qua `RANDOM_PORT`:
- `401` khi thiếu Bearer token;
- `POST /api/auth/login` + `POST /api/auth/refresh` (xoay vòng token);
- `GET/POST /api/v1/finance/categories`, `POST /wallets`, `POST /api/transactions`, `PUT .../wallet`, `GET /wallets/balances`, `POST /wallet-transfers`, `POST /budgets` + `GET /budgets/summary`, `POST /savings-goals` + `POST .../contributions`;
- Kiểm tra cách ly chéo User `202` truy cập tài nguyên User `101` trả `404`;
- `POST /api/auth/logout` và xác nhận `401` sau thu hồi.
- Container `mariadb:10.4.32` được Testcontainers/Ryuk tự động dừng và xóa sau khi kết thúc.

### Cách 2: Khởi chạy Live QA Server trên cổng `8082` để test thủ công / với Emulator QA (`MVP-05E1+`)
[`QaFinanceServerRunner`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java) tự tạo `MariaDBContainer("mariadb:10.4.32")`, chạy toàn bộ migration + seed user `101`/`202`, lắng nghe HTTP trên cổng `8082`, và tự dọn container khi nhấn `Ctrl+C`:
```powershell
# Từ D:\doan2\backend (sau khi mvnw test-compile)
.\mvnw.cmd -o -q test-compile
$jdk21 = "C:\Users\Tran Huynh Chi\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2\bin\java.exe"
# Chạy bằng classpath test + main (hoặc chạy trực tiếp QaFinanceServerRunner từ Android Studio Run Configuration với Working Directory = D:\doan2\backend)
```
*(Ghi chú: Đảm bảo các biến `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_PROFILES_ACTIVE` **không** được set trong shell; `QaFinanceServerRunner` sẽ tự từ chối khởi động nếu phát hiện các biến này.)*

---

## 4. Kết nối Emulator / Thiết bị QA (`MoneyLens_QA_Device` — KHÔNG BAO GIỜ DÙNG `Pixel_6_Pro`)

- **Cảnh báo bắt buộc:** Tuyệt đối **không** gắn hoặc chạy lệnh QA/debug với thiết bị cá nhân `Pixel_6_Pro`. Chỉ thao tác với emulator/thiết bị QA (ví dụ `MoneyLens_QA_Device` hoặc AVD `emulator-5554`).
- **Reverse port ADB tới QA Backend `8082`:**
  ```powershell
  adb -s <QA_DEVICE_SERIAL> reverse tcp:8082 tcp:8082
  ```
- **Cấu hình Base URL trên Android build QA (`local.properties` hoặc Gradle property tạm thời khi test `MVP-05E1+`):**
  - Dùng `http://127.0.0.1:8082/` (qua `adb reverse`) hoặc `http://10.0.2.2:8082/` (Emulator trực tiếp tới host). Cả hai host `127.0.0.1` và `10.0.2.2` đã được cho phép cleartext trong [`debug_network_security_config.xml`](file:///D:/doan2/app/src/debug/res/xml/debug_network_security_config.xml).
  - Sau khi hoàn tất phiên QA, kiểm tra dọn container:
    ```powershell
    docker ps -a
    ```
    Chỉ xác nhận không còn container `mariadb:10.4.32` hay `testcontainers/ryuk` nào mới sinh ra còn sót lại đang chạy (`Up`). Không chạy `docker system prune` hay xóa container của dịch vụ khác.
