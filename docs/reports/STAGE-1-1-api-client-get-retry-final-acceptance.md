# Báo cáo nghiệm thu cuối cùng — TASK 1.1.2: Strict GET-Only Retry Policy & Final Validation

**Ngày thực hiện:** 2026-12-03  
**Phạm vi:** Hoàn thiện chính sách phục hồi kết nối chỉ dành riêng cho `GET` trong [`ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt), mở rộng regression tests trong [`ApiClientGetRetryPolicyTest.kt`](file:///D:/doan2/app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt), chạy unit tests + `:app:assembleDebug` và nghiệm thu E2E trên `emulator-5554` kết nối Local Backend cổng `8081`.  
**Chưa chuyển sang Giai đoạn 1.2** (chờ phê duyệt của người dùng).

---

## 1. Mục tiêu & Nguyên tắc áp dụng

- Đảm bảo tuyệt đối mọi non-GET mutation (`POST`, `PUT`, `PATCH`, `DELETE`) thực hiện `chain.proceed()` **đúng một lần** cho mỗi request:
  - Không tự động retry khi gặp `IOException`, `EOFException`, `SocketException`, hoặc `ConnectException`.
  - Không fallback sang `10.0.2.2` kể cả trong cấu hình debug emulator (`isDebug = true, isEmulator = true`).
- Thu hẹp chính sách phục hồi cho riêng `GET`:
  - Emulator host fallback (`127.0.0.1` / `localhost` -> `10.0.2.2` khi `ConnectException`) chỉ áp dụng cho `GET`.
  - Retry tối đa **1 lần** (`MAX_GET_TRANSIENT_RETRIES = 1`) sau `connectionPool.evictAll()` **chỉ** khi gặp lỗi stale socket phù hợp (`EOFException` hoặc `SocketException` do kết nối cũ bị đóng/reset) và request chưa bị hủy (`!timedChain.call().isCanceled()`).
  - **Không retry** đối với `InterruptedIOException` (read timeout), `UnknownHostException`, `SSLException`, `ConnectException`, `NoRouteToHostException`, `PortUnreachableException`, `BindException`, request bị hủy, hoặc các HTTP status lỗi (`401`, `403`, `404`, `409`, `500`).
- Bảo toàn tuyệt đối MariaDB, dữ liệu thật, `TransactionStore`, `FinanceStore`, Local Backend, cấu hình `adb reverse` và toàn bộ 203 thay đổi Git có sẵn trước TASK 1.1.1/1.1.2.

---

## 2. Thay đổi trong `ApiClient.kt`

File: [`D:\doan2\app\src\main\java\com\moneylens\app\data\remote\ApiClient.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt)

1. **Hàm lọc lỗi stale socket cho GET — [`isRetryableStaleGetException`](method://com.moneylens.app.data.remote.ApiClient#isRetryableStaleGetException):**
   - Trả về `false` ngay lập tức cho `InterruptedIOException`, `UnknownHostException`, `SSLException`, `ConnectException`, `NoRouteToHostException`, `PortUnreachableException`, `BindException` (lưu ý `ConnectException`, `NoRouteToHostException`, `PortUnreachableException`, `BindException` đều là lớp con của `SocketException` nên được loại trừ trước khi kiểm tra `SocketException`).
   - Trả về `true` chỉ khi lỗi là `EOFException` hoặc `SocketException` (hoặc có `cause` thỏa mãn cùng điều kiện loại trừ).
2. **Tách nhánh emulator host fallback chỉ cho GET — [`proceedWithGetEmulatorHostFallback`](method://com.moneylens.app.data.remote.ApiClient#proceedWithGetEmulatorHostFallback):**
   - Chỉ áp dụng chuyển đổi `127.0.0.1` / `localhost` -> `10.0.2.2` khi request có method `GET` và chạy trên debug emulator (`isDebug && isEmulator`).
3. **Cô lập tuyệt đối non-GET mutations trong [`buildHttpClient`](method://com.moneylens.app.data.remote.ApiClient#buildHttpClient):**
   - Giữ `.retryOnConnectionFailure(false)` ở tầng `OkHttpClient.Builder`.
   - Kiểm tra ngay đầu interceptor: nếu `!originalRequest.method.equals("GET", ignoreCase = true)`, gọi trực tiếp `return@addInterceptor timedChain.proceed(originalRequest)` — thực thi đúng **1 lần**, không fallback host alias và không catch/retry `IOException`.
   - Với `GET`, dùng vòng lặp có giới hạn `MAX_GET_TRANSIENT_RETRIES = 1`, chỉ `connectionPool.evictAll()` và thử lại tối đa 1 lần khi `!timedChain.call().isCanceled() && isRetryableStaleGetException(e)`.
4. **IDE Inspection (`studio_analyze_file`):** `0 errors` trên cả `ApiClient.kt` và `ApiClientGetRetryPolicyTest.kt`.

---

## 3. Danh sách test đã thêm / cập nhật trong `ApiClientGetRetryPolicyTest.kt`

File: [`D:\doan2\app\src\test\java\com\moneylens\app\ApiClientGetRetryPolicyTest.kt`](file:///D:/doan2/app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt) — **13 test cases** (giữ 7 test từ TASK 1.1.1 và bổ sung 6 test mới cho TASK 1.1.2):

| STT | Tên test case | Kịch bản kiểm chứng | Số lần `proceed`/attempt kỳ vọng & thực tế |
|---|---|---|---|
| 1 | `getRequest_retriesOnceOnStaleSocketDrop_andSucceeds` | `GET` gặp socket drop (`EOFException`) ở lần 1, phục hồi lần 2 | `2` attempts -> `200 OK` |
| 2 | `getRequest_recoversWhenIdleKeepAliveConnectionIsClosedAfterPriorRequest` | `POST` dùng keep-alive trước, server đóng socket khi idle, `GET` kế tiếp tự phục hồi | Tổng `2..3` attempts -> `200 OK` |
| 3 | `getRequest_stopsAfterSingleRetry_whenSocketDropsPersistently` | `GET` rớt socket liên tục ở cả 2 lần | Dừng đúng `2` attempts, ném `IOException` |
| 4 | `getRequest_retriesOnceOnSocketExceptionReset_andSucceeds` *(mới)* | `GET` gặp `SocketException("Connection reset")` ở lần 1 | `2` attempts -> `200 OK` |
| 5 | `getRequest_doesNotRetryOnReadTimeout` | `GET` gặp `InterruptedIOException` (read timeout) | `1` attempt, ném `InterruptedIOException` |
| 6 | `getRequest_doesNotRetryWhenCallIsCanceled` | `GET` bị `call.cancel()` trước khi socket đóng | `1` attempt, ném `IOException` |
| 7 | `getRequest_doesNotRetryOnHttpErrorStatus` | `GET` nhận HTTP `500` | `1` attempt, trả mã `500` |
| 8 | `getRequest_doesNotRetryOnUnknownHostException` *(mới)* | `GET` gặp `UnknownHostException` (kể cả `isDebug=true, isEmulator=true`) | `1` attempt, ném `UnknownHostException` |
| 9 | `getRequest_doesNotRetryOnSslException` *(mới)* | `GET` gặp `SSLException` (kể cả `isDebug=true, isEmulator=true`) | `1` attempt, ném `SSLException` |
| 10 | `getRequest_doesNotRetryOnConnectException` *(mới)* | `GET` gặp `ConnectException` (`isDebug=false,isEmulator=false`: `1` attempt; `isDebug=true,isEmulator=true`: chỉ thử `127.0.0.1` -> `10.0.2.2`, không retry stale-GET khi `10.0.2.2` cũng `ConnectException`) | `1` attempt (direct) / `["127.0.0.1", "10.0.2.2"]` (emulator fallback 1 lần) |
| 11 | `getRequest_allowsEmulatorHostAliasFallbackOnlyForGet` *(mới)* | `GET` trên `isDebug=true, isEmulator=true` khi `127.0.0.1` gặp `ConnectException` chuyển sang `10.0.2.2` | `["127.0.0.1", "10.0.2.2"]` -> `200 OK` |
| 12 | `mutations_neverAutoRetryOnSocketDrop` | `POST`, `PUT`, `PATCH`, `DELETE` gặp socket drop trên server TCP (`isDebug=false, isEmulator=false`) | Mỗi method đúng `1` attempt, ném `IOException` |
| 13 | `mutations_inDebugEmulatorConfig_neverFallbackToHostAliasAndNeverRetry` *(mới)* | `POST`, `PUT`, `PATCH`, `DELETE` với `isDebug=true, isEmulator=true` gặp `ConnectException`, `EOFException`, `SocketException` trên `127.0.0.1` | Tất cả 12 tổ hợp chỉ gọi `["127.0.0.1"]` đúng `1` lần, không fallback `10.0.2.2`, không retry |

---

## 4. Kết quả Unit Tests

Lệnh đã chạy qua Gradle (`:app:testDebugUnitTest`):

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

- **Tổng kết quả:** **`129 passed, 0 skipped, 0 failed`** (`Build finished successfully.`) — **PASS**.
- **Chi tiết XML `TEST-com.moneylens.app.ApiClientGetRetryPolicyTest.xml`:** `tests="13" skipped="0" failures="0" errors="0"` (**PASS**).
- Các suite Category (`RemoteFinanceCategoryRepositoryTest`, `RemoteFinanceCategoriesViewModelTest`, `RemoteMonthlyBudgetsViewModelTest`) và toàn bộ 7 suite Auth & Session (bao gồm `AuthPasswordResetTest#apiClient_EmulatorDebugFallbackSwitchesTo10_0_2_2OnConnectExceptionOnly`) đều **PASS** hoàn toàn.

---

## 5. Kết quả `:app:assembleDebug`

- **Lệnh:** `:app:assembleDebug`
- **Kết quả:** **`Build finished successfully.`** — **PASS**.

---

## 6. Kết quả kiểm thử E2E trên `emulator-5554`

- **Môi trường & Triển khai:**
  - Thiết bị: `emulator-5554` (`sdk_gphone16k_x86_64`).
  - ADB reverse: `adb -s emulator-5554 reverse --list` -> `host-12 tcp:8081 tcp:8081` (nguyên vẹn).
  - Deploy APK mới nhất lên `emulator-5554` bằng `studio_deploy` (`RUN`, giữ nguyên dữ liệu ứng dụng, **không** dùng `pm clear`).
  - Người dùng đăng nhập thủ công trực tiếp trên `emulator-5554` (không thu thập/ghi nhận mật khẩu hay token).
- **Kịch bản E2E đã thực hiện:**
  1. **Mở tab `Máy chủ` (`Tài khoản` -> `Danh mục chi tiêu` -> `Máy chủ`):** Tải `GET` thành công ngay lần đầu, hiển thị **`14 danh mục chi tiêu trên máy chủ`** (`Ăn uống`, `Di chuyển`, `Mua sắm`, `Giải trí`, `Nhà ở`, ...), **không xuất hiện `"Lỗi kết nối mạng"`**.
  2. **Chờ idle quá thời hạn `keepAliveDuration` (30s):** Thực hiện chờ `Start-Sleep -Seconds 36` (`wallTimeMs = 37519`, tổng thời gian idle thực tế ~2 phút 25 giây từ `19:58:39` đến `20:01:04`), sau đó bấm **`Làm mới`**:
     - Danh sách làm mới thành công ngay lập tức, vẫn hiển thị đầy đủ **`14 danh mục chi tiêu trên máy chủ`**, **không xuất hiện `"Lỗi kết nối mạng"`**.
  3. **Chuyển sub-tab `Thu nhập` trên `Máy chủ`:** Tải sạch sẽ **`6 danh mục thu nhập trên máy chủ`** (`Lương`, `Thưởng`, `Kinh doanh`, `Quà tặng`).
  4. **Kiểm tra dữ liệu Local (`Trên thiết bị`):** Vẫn nguyên vẹn **`8 danh mục chi tiêu`** (trong đó `Ăn uống` giữ nguyên `1 giao dịch · Mặc định`), `Home` vẫn giữ nguyên số dư/chi tiêu `25.000đ`.
  5. **Logcat (`com.moneylens.app`):** Kiểm tra 50 dòng log mới nhất xác nhận **0 crash, 0 unhandled exception, 0 rò rỉ access/refresh token**.

---

## 7. Xác nhận bảo toàn MariaDB, dữ liệu thật, Backend và Git working tree

- **MariaDB & dữ liệu thật:** Không truy vấn trực tiếp, không chạy migration, không sửa/xóa dữ liệu thật trên Backend hay Local (`TransactionStore`, `FinanceStore`), không thay đổi cấu hình/mật khẩu DB, giữ nguyên QA Docker container.
- **Backend & ADB reverse:** Không chỉnh sửa mã nguồn Backend; giữ nguyên Local Backend cổng `8081` và rule `host-12 tcp:8081 tcp:8081`.
- **Git working tree (`git status --short`):**
  - Baseline trước chỉnh sửa TASK 1.1.2: `204` dòng (gồm 203 thay đổi trước đó + `ApiClientGetRetryPolicyTest.kt`).
  - Sau khi hoàn thành code, test và E2E: vẫn giữ đúng `204` dòng (chỉ cập nhật `ApiClient.kt` và `ApiClientGetRetryPolicyTest.kt`, cộng thêm báo cáo này trong `docs/reports/`). Không chạy `git reset`, `git clean`, `git checkout`, `git restore`, `commit` hay `push`.

---

## 8. Tổng hợp PASS / FAIL / PENDING

- **PASS:**
  - `ApiClient.kt` áp dụng nghiêm ngặt: non-GET (`POST`, `PUT`, `PATCH`, `DELETE`) gọi `chain.proceed()` đúng 1 lần, không fallback `10.0.2.2`, không auto-retry.
  - `GET` chỉ fallback host debug emulator khi cần và chỉ retry tối đa 1 lần cho lỗi stale socket (`EOFException` / `SocketException` ngoại trừ `ConnectException` và các lỗi không retry).
  - `13/13` tests trong `ApiClientGetRetryPolicyTest` **PASS**.
  - `129/129` unit tests (ApiClient + Category + Auth & Session) **PASS**.
  - `:app:assembleDebug` **PASS** (`Build finished successfully.`).
  - E2E trên `emulator-5554` (mở tab `Máy chủ`, chờ idle > 30s rồi bấm `Làm mới`, chuyển `Thu nhập`, đối chiếu tab `Trên thiết bị`, kiểm tra logcat) **PASS**.
  - Bảo toàn MariaDB, dữ liệu thật, Backend, `adb reverse` và 203 thay đổi Git ban đầu **PASS**.
- **FAIL:**
  - Không có.
- **PENDING:**
  - Chưa triển khai **Giai đoạn 1.2 — Remote Finance Wallet CRUD**, chờ xác nhận từ người dùng.

---

## 9. Khuyến nghị bước tiếp theo

- Giai đoạn 1.1 (bao gồm xử lý triệt để lỗi stale connection cho `GET` và bảo vệ nghiêm ngặt mutation trong `ApiClient.kt`) đã đạt tiêu chuẩn nghiệm thu.
- Đề xuất: Sau khi bạn xem xét và xác nhận báo cáo này, mới bắt đầu chuyển sang **Giai đoạn 1.2 — Remote Finance Wallet CRUD** (trước tiên kiểm tra Controller/Service/Repository/DTO và database schema thực tế của Wallet theo đúng quy trình).
