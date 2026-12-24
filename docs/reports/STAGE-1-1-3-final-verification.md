# Báo cáo kiểm chứng cuối cùng — MINI TASK 1.1.3: Final Verification & Git Preservation

**Ngày thực hiện:** 2026-12-03  
**Phạm vi:** Hoàn tất kiểm chứng cuối cùng cho TASK 1.1.2 trước khi nghiệm thu Giai đoạn 1.1 trên 3 hạng mục:
1. Thu hẹp điều kiện nhận diện stale `SocketException` trong [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt).
2. Xác minh GET-only retry trên tình huống stale keep-alive thực tế trên `emulator-5554` + Local Backend cổng `8081` + `adb reverse`.
3. Đối chiếu chính xác Git working tree trước và sau mini-task (`git status --porcelain=v1 -uall` và `HEAD`).

**Chưa chuyển sang Giai đoạn 1.2 (Remote Finance Wallet CRUD)** — dừng chờ người dùng xem xét và phê duyệt.

---

## 1. Root cause và thay đổi chính xác

### Hiện trạng trước mini-task 1.1.3
- Trong [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt), hàm `isRetryableStaleGetException(error: Throwable)` trước đây chỉ loại trừ `InterruptedIOException`, `UnknownHostException`, `SSLException`, `ConnectException`, `NoRouteToHostException`, `PortUnreachableException`, `BindException`, nhưng sau đó trả `true` cho **mọi** `SocketException` còn lại (`if (error is EOFException || error is SocketException) return true`).
- Điều đó đồng nghĩa một `SocketException` không thuộc nhóm stale keep-alive (ví dụ: `"Network is unreachable"`, `"Host is unreachable"`, `"Connection refused"`, `"Permission denied"`, hoặc `SocketException()` không có thông điệp stale) vẫn có thể bị coi nhầm là stale socket và retry trên `GET`.

### Thay đổi chính xác trong `ApiClient.kt`
1. Thêm [`isStaleSocketMessage`](method://com.moneylens.app.data.remote.ApiClient#isStaleSocketMessage) kiểm tra chữ ký thông điệp stale socket/peer-reset (không phân biệt hoa thường):
   - `"connection reset"`, `"econnreset"`
   - `"broken pipe"`, `"epipe"`
   - `"connection abort"`, `"connection was aborted"`, `"econnaborted"`
2. Thu hẹp [`isRetryableStaleGetException`](method://com.moneylens.app.data.remote.ApiClient#isRetryableStaleGetException):
   - Trả `false` ngay cho `InterruptedIOException`, `UnknownHostException`, `SSLException`, `ConnectException`, `NoRouteToHostException`, `PortUnreachableException`, `BindException`.
   - Trả `true` cho `EOFException`.
   - Với `SocketException`: **chỉ** trả `true` nếu `isStaleSocketMessage(error.message)` đúng, hoặc có `cause` thỏa mãn đệ quy cùng điều kiện loại trừ (loại trừ `SocketException("Network is unreachable")`, `"Host is unreachable"`, `"Connection refused"`, `"Permission denied"`, message rỗng, hoặc wrapper bọc `ConnectException`).
3. Giữ nguyên tuyệt đối chính sách non-GET mutation: `POST`, `PUT`, `PATCH`, `DELETE` đi thẳng `return@addInterceptor timedChain.proceed(originalRequest)` **đúng 1 lần**, không fallback `127.0.0.1` -> `10.0.2.2`, không retry khi gặp bất kỳ `IOException` / `ConnectException`.
4. Kiểm tra IDE Diagnostics (`studio_analyze_file`): `0 errors` trên cả `ApiClient.kt` và `ApiClientGetRetryPolicyTest.kt`.

---

## 2. Các test mới và kết quả

File: [`D:\doan2\app\src\test\java\com\moneylens\app\ApiClientGetRetryPolicyTest.kt`](file:///D:/doan2/app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt)

### Test mới bổ sung trong Mini-Task 1.1.3
1. **`getRequest_doesNotRetryOnNonStaleSocketExceptions`:**
   - Kiểm chứng 9 trường hợp `SocketException` **không** thuộc nhóm stale socket đều chỉ thực hiện đúng **`1` attempt** và ném lại lỗi (tuyệt đối không retry):
     - `NoRouteToHostException("No route to host")`
     - `PortUnreachableException("ICMP Port Unreachable")`
     - `BindException("Address already in use")`
     - `SocketException("Network is unreachable")`
     - `SocketException("Host is unreachable")`
     - `SocketException("Connection refused")`
     - `SocketException("Permission denied")`
     - `SocketException()` (message `null`)
     - `SocketException("Read failed")` bọc `cause = ConnectException("Refused")`
2. **`getRequest_retriesOnceOnStaleSocketExceptions_andSucceeds`:**
   - Kiểm chứng 4 trường hợp stale `SocketException` thực sự (`"Connection reset"`, `"recvfrom failed: ECONNRESET (Connection reset by peer)"`, `"sendto failed: EPIPE (Broken pipe)"`, `"Software caused connection abort"`) đều retry tối đa **`1` lần** (`2` attempts) và trả về `200 OK`.

### Kết quả chạy Unit Tests (`:app:testDebugUnitTest`)
Lệnh đã chạy:
```text
:app:testDebugUnitTest
  --tests "com.moneylens.app.ApiClientGetRetryPolicyTest"
  --tests "com.moneylens.app.RemoteFinanceCategoryRepositoryTest"
  --tests "com.moneylens.app.RemoteFinanceCategoriesViewModelTest"
  --tests "com.moneylens.app.RemoteMonthlyBudgetsViewModelTest"
  --tests "com.moneylens.app.AuthGoogleSignInTest"
  --tests "com.moneylens.app.AuthOtpRegistrationTest"
  --tests "com.moneylens.app.AuthPasswordResetTest"
  --tests "com.moneylens.app.AuthRegistrationAndLogoutTest"
  --tests "com.moneylens.app.AuthSessionLifecycleTest"
  --tests "com.moneylens.app.AuthValidationTest"
  --tests "com.moneylens.app.UnconfiguredAuthRepositoryTest"
```
- **Tổng kết quả:** **`131 passed, 0 skipped, 0 failed`** (`Build finished successfully.`) — **PASS**.
- **`TEST-com.moneylens.app.ApiClientGetRetryPolicyTest.xml`:** **`15 passed, 0 skipped, 0 failed`** (`tests="15" errors="0"`).
- **Remote Finance Category suites** (`RemoteFinanceCategoryRepositoryTest`, `RemoteFinanceCategoriesViewModelTest`, `RemoteMonthlyBudgetsViewModelTest`) và **toàn bộ 7 suite Auth/Session** (gồm `AuthPasswordResetTest`, `AuthSessionLifecycleTest`, `AuthGoogleSignInTest`, ...) đều **PASS** hoàn toàn.

---

## 3. Kết quả GET stale retry E2E (phân tích & đo thực nghiệm trên `emulator-5554`)

### A. Đo thời gian idle keep-alive thực tế của Local Backend (`127.0.0.1:8081`) và `adb reverse`
1. **Đo trực tiếp trên `127.0.0.1:8081` (TCP keep-alive probe):**
   - Local Backend (Spring Boot / embedded Tomcat) trả về header:
     - `Keep-Alive: timeout=60`
     - `Connection: keep-alive`
   - Đọc byte thứ hai trên socket sau phản hồi đầu tiên ghi nhận `SECOND_READ_BYTES=0` (server đóng TCP socket) tại `62375 ms` (tức **`~60.58 giây`** sau phản hồi đầu `1792 ms`), khớp chính xác với mặc định `keepAliveTimeout = 60s` của Tomcat.
2. **Đo trực tiếp qua `adb reverse` (`host-12 tcp:8081 tcp:8081`) từ bên trong `emulator-5554` (`nc 127.0.0.1 8081`):**
   - **Mốc 25 giây idle:** Request `GET` #1 lúc `13:26:30 GMT` (`HTTP/1.1 401`, `Keep-Alive: timeout=60`) → chờ `sleep 25` → Request `GET` #2 lúc `13:26:55 GMT` trên **cùng kết nối TCP** trả về **`HTTP/1.1 401`** bình thường. Chứng minh `adb reverse` và Local Backend **không** đóng kết nối ở khoảng `20–25 giây`.
   - **Mốc 65 giây idle:** Request `GET` #1 lúc `13:27:13 GMT` (`HTTP/1.1 401`, `Keep-Alive: timeout=60`) → chờ `sleep 65` → Request `GET` #2 không nhận được phản hồi vì Tomcat đã đóng kết nối ở mốc `~60 giây`.

### B. Phân biệt rõ hai tình huống trên `emulator-5554` với `ApiClient.kt` hiện tại
Trong [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt), `ConnectionPool` được cấu hình:
- `CONNECTION_POOL_KEEP_ALIVE_SECONDS = 30L` (**30 giây**).

Do đó, khi giữ nguyên Local Backend (`Keep-Alive: timeout=60`) và `adb reverse` (`host-12 tcp:8081 tcp:8081`):
- **Tình huống 1 — `GET` dùng lại kết nối còn sống (idle `20–25s`) hoặc tự mở connection mới sau khi pool hết hạn `30s` (idle `>= 30s`) và thành công bình thường:**
  - Khi chờ `20–25s`, cả phía server (`60s`), `adb reverse` (`> 25s`), và client pool (`30s`) đều còn giữ socket mở → không phát sinh stale socket.
  - Khi chờ `>= 30s`, OkHttp `ConnectionPool` chủ động evict socket khỏi pool tại mốc `30s` **trước khi** Tomcat đóng ở mốc `60s` → `GET` kế tiếp **mở connection mới** và thành công ngay từ attempt 1 (đã quan sát trực tiếp trong TASK 1.1.2 trên màn hình `Máy chủ` sau idle > 30s).
- **Tình huống 2 — `GET` thực sự gặp stale socket trong pool (server đã đóng trước khi client evict), retry 1 lần và thành công trực tiếp trên live Local Backend 8081:**
  - **Trạng thái: `BLOCKED`** trên môi trường E2E live hiện tại.
  - **Nguyên nhân kỹ thuật chính xác:** Thời gian timeout thực tế của Local Backend/tunnel là **60 giây** (đã đo `60.58s`, kiểm chứng `25s` còn sống và `65s` đã đóng qua `adb reverse`), trong khi `CONNECTION_POOL_KEEP_ALIVE_SECONDS = 30L` của `ApiClient` luôn evict socket ở **30 giây**. Vì không được phép chỉnh sửa cấu hình Local Backend (`server.tomcat.keep-alive-timeout`) và không được kéo dài `ConnectionPool` TTL vượt quá `60s`, ứng dụng thực tế không rơi vào trạng thái *"client vẫn giữ socket trong pool khi server `8081` đã đóng socket"* để kích hoạt nhánh stale-socket retry trong E2E live. (Ghi chú: các lỗi `step 270`/`348` trước đây xảy ra khi `ConnectionPool` còn dùng TTL mặc định 5 phút = `300s` > `60s` của Tomcat).
  - **Kiểm chứng thay thế ở mức socket thật (JVM):** Hành vi `GET` giữ socket trong `ConnectionPool` sau khi server đóng idle keep-alive socket, gặp `EOFException` / stale `SocketException`, gọi `connectionPool.evictAll()`, retry đúng 1 lần và thành công `200 OK` đã được kiểm chứng xác định trong `ApiClientGetRetryPolicyTest` (`getRequest_recoversWhenIdleKeepAliveConnectionIsClosedAfterPriorRequest`, `getRequest_retriesOnceOnStaleSocketDrop_andSucceeds`, `getRequest_retriesOnceOnSocketExceptionReset_andSucceeds`, `getRequest_retriesOnceOnStaleSocketExceptions_andSucceeds`).

### C. Kiểm tra APK 1.1.3 triển khai trên `emulator-5554`
- Đã deploy Debug APK mới build (`studio_deploy`, giữ nguyên dữ liệu ứng dụng, không `pm clear`).
- Kiểm tra trực tiếp trên emulator (`studio_ui_state`) và `logcat`: ứng dụng chạy ổn định, `0` crash / exception, màn hình `Danh mục chi tiêu` → tab `Trên thiết bị` vẫn giữ nguyên `8 danh mục chi tiêu` (`Ăn uống: 1 giao dịch · Mặc định`).

---

## 4. Bằng chứng mutation không retry

1. **Code inspection ([`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt#L168-L180)):**
   - `.retryOnConnectionFailure(false)` được đặt ở `OkHttpClient.Builder`.
   - Trong interceptor:
     ```kotlin
     if (!originalRequest.method.equals("GET", ignoreCase = true)) {
         return@addInterceptor timedChain.proceed(originalRequest)
     }
     ```
   - Mọi `POST`, `PUT`, `PATCH`, `DELETE` bỏ qua hoàn toàn cả `proceedWithGetEmulatorHostFallback()` lẫn vòng lặp `while` catch `IOException`.
2. **Unit test verification ([`ApiClientGetRetryPolicyTest.kt`](file:///D:/doan2/app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt)):**
   - `mutations_neverAutoRetryOnSocketDrop`: kiểm tra `POST`, `PUT`, `PATCH`, `DELETE` trước scripted TCP `ServerSocket` đóng socket tức thì (`isDebug=false, isEmulator=false`) → cả 4 method thực hiện đúng **`1` attempt** và ném `IOException`.
   - `mutations_inDebugEmulatorConfig_neverFallbackToHostAliasAndNeverRetry`: kiểm tra `POST`, `PUT`, `PATCH`, `DELETE` với cấu hình `isDebug=true, isEmulator=true` nhắm tới `http://127.0.0.1:8081/api/v1/finance/categories` qua cả 3 loại lỗi `ConnectException`, `EOFException`, `SocketException("Connection reset")` (12 tổ hợp) → **100% chỉ ghi nhận `observedHosts == ["127.0.0.1"]`**, tuyệt đối không fallback `10.0.2.2`, tuyệt đối không retry.

---

## 5. Kết quả build

- **Lệnh:** `:app:assembleDebug`
- **Kết quả:** **`Build finished successfully.`** — **PASS**.

---

## 6. Git snapshot trước/sau và đối chiếu đường dẫn

- **HEAD trước khi chỉnh sửa:** `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`
- **HEAD sau khi hoàn tất:** `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` *(khớp 100%, không commit/push/reset/checkout/restore/clean)*
- **Snapshot trước mini-task 1.1.3 (`git status --porcelain=v1 -uall`):** `470` dòng (toàn bộ modified/added/untracked từ các phiên trước + file của TASK 1.1.1/1.1.2).
- **Đối chiếu từng đường dẫn trước tạo báo cáo (`Compare-Object`):**
  - `BEFORE_COUNT = 470`, `AFTER_COUNT = 470`, **`EXACT_MATCH_ALL_PATHS=TRUE`** (không mất, không ghi đè, không xóa bất kỳ đường dẫn nào trong 470 entries trước đó).
- **Tổng hợp file được phép chỉnh sửa / thêm mới trong mini-task 1.1.3:**
  1. Chỉnh sửa: `app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt` *(đã nằm trong danh sách `AM` trước đó)*
  2. Chỉnh sửa: `app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt` *(đã nằm trong danh sách `??` trước đó)*
  3. Thêm mới: `docs/reports/STAGE-1-1-3-final-verification.md` *(báo cáo này; sau khi tạo file tổng số dòng `git status --porcelain=v1 -uall` là `471`)*

---

## 7. Tổng hợp PASS / FAIL / BLOCKED / PENDING

| Hạng mục | Trạng thái | Ghi chú |
|---|---|---|
| Thu hẹp nhận diện stale `SocketException` trong `ApiClient.kt` | **PASS** | Chỉ retry `EOFException` và `SocketException` mang dấu hiệu stale/reset; loại trừ toàn bộ non-stale `SocketException` và lỗi không retry |
| Non-GET mutations (`POST`, `PUT`, `PATCH`, `DELETE`) gọi đúng 1 lần & không fallback `10.0.2.2` | **PASS** | Đã kiểm chứng cả code và 16 case/tổ hợp trong `ApiClientGetRetryPolicyTest` |
| `ApiClientGetRetryPolicyTest` (15/15) + Category + Auth/Session tests (131/131) | **PASS** | `131 passed, 0 skipped, 0 failed` |
| `:app:assembleDebug` | **PASS** | `Build finished successfully.` |
| Đo thời gian idle keep-alive thực tế trên Backend `8081` & `adb reverse` | **PASS** | Server đóng tại `~60.58s` (`Keep-Alive: timeout=60`); qua `adb reverse` `25s` vẫn sống, `65s` đã đóng |
| Tái hiện live E2E trên `emulator-5554` đúng kịch bản *"pool còn giữ socket khi server 8081 đã đóng → GET stale retry 1 lần"* | **BLOCKED** | Bị chặn bởi giới hạn môi trường không sửa Backend: Tomcat `Keep-Alive: timeout=60` (`60s`) > OkHttp `CONNECTION_POOL_KEEP_ALIVE_SECONDS = 30L` (`30s`) và `adb reverse` giữ socket > `25s`, nên pool evict tại `30s` trước khi server đóng tại `60s`. Hành vi retry khi server đóng socket trước pool TTL đã được chứng minh bằng `ApiClientGetRetryPolicyTest`. |
| Đối chiếu Git working tree trước/sau mini-task 1.1.3 | **PASS** | `HEAD` và toàn bộ 470 đường dẫn trước đó khớp 100%, chỉ thêm báo cáo `STAGE-1-1-3-final-verification.md` |
| Giai đoạn 1.2 — Remote Finance Wallet CRUD | **PENDING** | Dừng theo quy tắc, chờ phê duyệt của người dùng |

---

## 8. Xác nhận bảo toàn Database, Backend và dữ liệu Local

- **MariaDB & dữ liệu thật:** Không truy vấn, không chạy migration, không sửa/xóa dữ liệu, không đổi cấu hình hay mật khẩu DB.
- **Local Backend & QA Backend:** Không sửa mã nguồn/cấu hình Local Backend cổng `8081`, giữ nguyên QA Docker container.
- **ADB reverse:** `adb -s emulator-5554 reverse --list` xác nhận `host-12 tcp:8081 tcp:8081` nguyên vẹn.
- **Dữ liệu Local (`TransactionStore`, `FinanceStore`):** Không chỉnh sửa; xác nhận trên emulator tab `Trên thiết bị` vẫn giữ nguyên `8 danh mục chi tiêu` (`Ăn uống: 1 giao dịch · Mặc định`).
- **Bảo mật:** Không ghi nhận password, access token, hoặc refresh token trong báo cáo hay log.
