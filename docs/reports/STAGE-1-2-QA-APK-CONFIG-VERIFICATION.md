# Báo cáo xác minh cấu hình QA APK — Stage 1.2

**Thời điểm kiểm tra:** `2026-12-04 11:38 +07:00`  
**Workspace:** `D:\doan2`  
**Trạng thái kết luận:** **`PASS`** — APK đang cài trên `MoneyLens_QA_Device` (`emulator-5554`) khớp tuyệt đối từng byte với bản build QA trỏ `http://127.0.0.1:8082/`, sẵn sàng chờ phê duyệt trước khi chạy Wallet E2E.

---

## 1. Cấu hình Gradle & Thứ tự ưu tiên `API_BASE_URL`

Kiểm chứng từ [`app/build.gradle.kts`](file:///D:/doan2/app/build.gradle.kts), [`gradle.properties`](file:///D:/doan2/gradle.properties), [`local.properties`](file:///D:/doan2/local.properties), và [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt):

1. **Thứ tự ưu tiên (Precedence) cho build `debug`:**
   - **Mức 1 (Cao nhất):** Gradle property `-Pmoneylens.debugApiBaseUrl=...` (hoặc `ORG_GRADLE_PROJECT_moneylens.debugApiBaseUrl` / `gradle.properties` nếu được khai báo; hiện tại [`gradle.properties`](file:///D:/doan2/gradle.properties) không đặt thuộc tính này).
   - **Mức 2:** Giá trị `moneylens.debugApiBaseUrl` trong [`local.properties`](file:///D:/doan2/local.properties) (hiện giữ nguyên `http://127.0.0.1:8081/` — **không bị sửa đổi**).
   - **Mức 3 (Mặc định):** `"http://127.0.0.1:8081/"` trong [`app/build.gradle.kts`](file:///D:/doan2/app/build.gradle.kts).
2. **Sinh `BuildConfig` & tiêu thụ trong ứng dụng:**
   - [`app/build.gradle.kts`](file:///D:/doan2/app/build.gradle.kts) ghi giá trị đã phân giải vào `BuildConfig.API_BASE_URL`.
   - [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt) gán `private const val BASE_URL = BuildConfig.API_BASE_URL` (compile-time constant được inline vào `Retrofit.Builder().baseUrl(BASE_URL)`). Không có điểm override `API_BASE_URL` nào khác trong mã nguồn `app/src/main`.
   - Lưu ý hành vi debug trên emulator: [`proceedWithGetEmulatorHostFallback`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt#L117-L148) chỉ fallback `127.0.0.1` → `10.0.2.2` **cho riêng `GET`** khi `127.0.0.1` gặp `ConnectException`; mọi mutation (`POST`/`PUT`/`PATCH`/`DELETE`) chạy duy nhất một lần tới đúng host `127.0.0.1:8082`.
3. **Merged resources & Network Security Config:**
   - `res/xml/debug_network_security_config.xml` trong APK đã hợp nhất cho phép cleartext (`cleartextTrafficPermitted="true"`) với `10.0.2.2`, `127.0.0.1`, và `localhost`, chặn cleartext toàn cục mặc định.

---

## 2. Xác minh Artifact đã build (`app-debug.apk`)

- **Đường dẫn:** `D:\doan2\app\build\outputs\apk\debug\app-debug.apk`
- **Dung lượng / Thời điểm:** `125,269,055` bytes — `2026-12-04 10:59:52`
- **SHA-256 (built APK):** `AF111A1424F3FF5E41B9894F474A03E202BFDBEE351E8C77DC76C2F698A2097E`
- **Metadata ([`output-metadata.json`](file:///D:/doan2/app/build/outputs/apk/debug/output-metadata.json)):** `applicationId = com.moneylens.app`, `variantName = debug`, `versionCode = 1`, `versionName = 1.0`, `minSdkVersionForDexing = 29`.
- **Kiểm chứng mã biên dịch (Compiled output — không chỉ đọc lệnh Gradle):**
  - [`BuildConfig.java`](file:///D:/doan2/app/build/generated/source/buildConfig/debug/com/moneylens/app/BuildConfig.java) & `BuildConfig.class` (`javap -constants -p`):
    - `public static final java.lang.String API_BASE_URL = "http://127.0.0.1:8082/";`
    - `public static final java.lang.String REGISTRATION_MODE = "OTP";`
  - **DEX bên trong `app-debug.apk` (`dexdump` + quét nhị phân toàn bộ `classes*.dex`):**
    - `classes14.dex` (`Lcom/moneylens/app/BuildConfig;`): `PUBLIC STATIC FINAL` = `"http://127.0.0.1:8082/"`.
    - `classes10.dex` (`Lcom/moneylens/app/data/remote/ApiClient;`): `PRIVATE STATIC FINAL` = `"http://127.0.0.1:8082/"` và trong `ApiClient.retrofit_delegate$lambda$3:()Lretrofit2/Retrofit;` có lệnh `const-string v0, "http://127.0.0.1:8082/"`.
    - Không có bất kỳ file `.dex` nào trong APK chứa chuỗi `"http://127.0.0.1:8081/"` (`has8081=False`).

---

## 3. Xác minh Ứng dụng đã cài trên Emulator

- **Target Emulator:** `emulator-5554` — AVD **`MoneyLens_QA_Device`** (`sdk_gphone16k_x86_64`, `transport_id:1`).
- **ADB Reverse (`adb -s emulator-5554 reverse --list`):** `host-15 tcp:8082 tcp:8082`.
- **Thông tin gói đã cài (`dumpsys package com.moneylens.app` & `pm path`):**
  - Package name: `com.moneylens.app`
  - Installed APK path: `/data/app/~~bLgl5hsbCC4K3sp6LhJAHw==/com.moneylens.app-zFxVZFjZlekBZ2YztrM5SA==/base.apk`
  - Version: `versionCode=1`, `versionName=1.0`, `minSdk=29`, `targetSdk=36`
  - `firstInstallTime`: `2026-12-01 23:34:54` | `lastUpdateTime`: `2026-12-04 11:04:15`
- **Tính toàn vẹn APK (SHA-256):**
  - Device `base.apk`: `af111a1424f3ff5e41b9894f474a03e202bfdbee351e8c77dc76c2f698a2097e`
  - Built `app-debug.apk`: `AF111A1424F3FF5E41B9894F474A03E202BFDBEE351E8C77DC76C2F698A2097E`
  - **Kết quả:** Khớp tuyệt đối 100% (`MATCH`) — không cần rebuild hay cài lại.

---

## 4. Xác minh QA Backend & Xác thực QA Tổng hợp (Synthetic Auth Readiness)

- **QA Backend Runtime đang chạy:**
  - PID `5164` (`java.exe`) lắng nghe trên `0.0.0.0:8082` và `[::]:8082` với `-Dmoneylens.qa.server.port=8082`, main class `com.moneylens.backend.qa.QaFinanceServerRunner`.
  - Docker container đang chạy: `89bd0c51edc6` (`mariadb:10.4.32`, `Up 49 minutes`, port mapped `0.0.0.0:56061->3306/tcp`) + `c25340066589` (`testcontainers/ryuk:0.14.0`).
  - Kiểm tra HTTP read-only `GET http://127.0.0.1:8082/api/v1/finance/wallets` (không token): trả về `401`.
- **Tài khoản QA tổng hợp được seed (chỉ dùng cho môi trường QA cô lập):**
  - Nguồn: [`FinanceQaSchemaSupport.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/FinanceQaSchemaSupport.java#L21-L24) (`seedSyntheticAccountsAndCategories`).
  - User `101` (`ACTIVE`, `LOCAL`): `qa.finance101@example.com` / `QaFinance101!`
  - User `202` (`ACTIVE`, `LOCAL`): `qa.finance202@example.com` / `QaFinance202!`
- **Chế độ Email, OAuth & Secrets của QA:**
  - [`QaFinanceServerRunner.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java#L66-L78): dùng `moneylens.email.provider=qa-in-memory`, `moneylens.email.qa-enabled=true` (không gửi SMTP thật), tắt Google Sign-In (`moneylens.auth.google.enabled=false`), dùng material ký QA nội bộ tách biệt hoàn toàn khỏi secret cá nhân.
  - Lưu ý UI [`AuthConfiguration.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/auth/AuthConfiguration.kt): `REGISTRATION_MODE=OTP` trong `BuildConfig` chỉ điều khiển luồng đăng ký tài khoản mới; đăng nhập bằng 2 tài khoản synthetic đã seed `ACTIVE` qua `POST /api/auth/login` không cần gửi email OTP và không liên quan tài khoản cá nhân thật.

---

## 5. Bảo toàn môi trường & Kết luận

- [`local.properties`](file:///D:/doan2/local.properties): giữ nguyên (`moneylens.debugApiBaseUrl=http://127.0.0.1:8081/`).
- Không chạy `pm clear`, không `uninstall`, không mutation Database, không sửa Backend/Android source.
- **Git:** `HEAD` = `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`, `474` entries trước khi tạo file báo cáo này (`475` sau khi thêm báo cáo).

**Kết luận:** **`PASS`** — Đã xác minh đầy đủ APK QA `http://127.0.0.1:8082/` khớp hoàn toàn trên `MoneyLens_QA_Device` (`emulator-5554`), QA Backend `8082` + MariaDB QA (`56061`) sẵn sàng, tài khoản synthetic QA sẵn sàng. **Đang dừng và chờ phê duyệt của bạn trước khi tiến hành Wallet E2E.**
