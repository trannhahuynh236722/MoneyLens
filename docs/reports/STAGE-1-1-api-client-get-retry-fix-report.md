# Báo cáo khắc phục lỗi kết nối thoáng qua cho request GET — `ApiClient.kt`

**Ngày thực hiện:** 2026-12-03  
**Phạm vi:** Chỉ xử lý lỗi stale keep-alive connection cho request **GET** trong `ApiClient.kt`; giữ nguyên chính sách **tuyệt đối không tự động retry** đối với `POST`, `PUT`, `PATCH`, `DELETE`. Không chạm tới MariaDB, dữ liệu thật, Backend hoặc 203 thay đổi Git đang tồn tại.

---

## 1. Mục tiêu

- Loại bỏ hiện tượng `NetworkError` (`"Lỗi kết nối mạng"`) thoáng qua khi ứng dụng thực hiện `GET` trên kết nối HTTP/1.1 keep-alive nhàn rỗi đã bị server hoặc `adb reverse` đóng trước đó (được phát hiện trong quá trình E2E Giai đoạn 1.1 tại `step 270` và `step 348`).
- Giữ nguyên nguyên tắc an toàn: **chỉ `GET`** (idempotent, chưa bị hủy, không phải lỗi timeout đọc `InterruptedIOException`) mới được phép phục hồi tối đa **1 lần** trên kết nối mới; **tuyệt đối không tự động retry `POST`, `PUT`, `PATCH`, `DELETE`**.

---

## 2. Root cause hoặc hiện trạng trước khi sửa

- Trong `D:\doan2\app\src\main\java\com\moneylens\app\data\remote\ApiClient.kt`:
  - `buildHttpClient()` đặt `.retryOnConnectionFailure(false)` trên toàn bộ `OkHttpClient` dùng chung và sử dụng `ConnectionPool` keep-alive mặc định (5 phút).
  - Khi một kết nối keep-alive nhàn rỗi qua `adb reverse` (`tcp:8081`) hoặc Tomcat bị đóng từ phía server/tunnel sau khoảng idle ~15–30s, request `GET` kế tiếp tái sử dụng socket cũ trong pool sẽ ném `IOException` (`EOFException` / `SocketException`) và không được OkHttp tự khôi phục, dẫn đến hiển thị `"Lỗi kết nối mạng"` cho đến khi người dùng bấm `"Thử lại"`.

---

## 3. File đã chỉnh sửa / thêm mới

1. **Chỉnh sửa:** `app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt`
2. **Thêm mới (Unit Test):** `app/src/test/java/com/moneylens/app/ApiClientGetRetryPolicyTest.kt`
3. **Thêm mới (Báo cáo):** `docs/reports/STAGE-1-1-api-client-get-retry-fix-report.md`

---

## 4. Những thay đổi thực hiện

Trong `ApiClient.buildHttpClient(...)`:
1. Cấu hình `ConnectionPool(maxIdleConnections = 5, keepAliveDuration = 30, TimeUnit.SECONDS)` rõ ràng để giảm vòng đời giữ kết nối nhàn rỗi quá lâu.
2. Giữ nguyên `.retryOnConnectionFailure(false)` ở tầng `OkHttpClient.Builder` để OkHttp **không bao giờ** tự động retry ở tầng transport cho các mutation (`POST`, `PUT`, `PATCH`, `DELETE`).
3. Tách logic điều hướng host debug emulator (`127.0.0.1` -> `10.0.2.2` khi `ConnectException`) vào hàm riêng `proceedWithEmulatorHostFallback(...)`.
4. Áp dụng chính sách phục hồi **chỉ dành riêng cho `GET`**:
   - Nếu `method != "GET"` (`POST`, `PUT`, `PATCH`, `DELETE`, ...): gọi trực tiếp `proceedWithEmulatorHostFallback(...)` đúng **1 lần**, **tuyệt đối không catch/retry `IOException`**.
   - Nếu `method == "GET"`: khi gặp `IOException`, chỉ retry **tối đa 1 lần** (`MAX_GET_TRANSIENT_RETRIES = 1`) sau khi gọi `connectionPool.evictAll()`, với điều kiện nghiêm ngặt:
     - `!timedChain.call().isCanceled()` (không retry nếu coroutine/call đã hủy khi logout hoặc chuyển tài khoản).
     - `e !is InterruptedIOException` (không nhân đôi thời gian chờ nếu đã hết `readTimeout`).

---

## 5. Test đã chạy và kết quả

- **Lệnh unit test đã chạy:**
  ```
  :app:testDebugUnitTest --tests "com.moneylens.app.ApiClientGetRetryPolicyTest" --tests "com.moneylens.app.RemoteFinanceCategoryRepositoryTest" --tests "com.moneylens.app.RemoteFinanceCategoriesViewModelTest" --tests "com.moneylens.app.RemoteMonthlyBudgetsViewModelTest"
  ```
- **Kết quả:** **47 passed, 0 skipped, 0 failed** (**PASS**).
- **Chi tiết 7 test case mới trong `ApiClientGetRetryPolicyTest`:**
  1. `getRequest_retriesOnceOnStaleSocketDrop_andSucceeds`: **PASS** (`2` attempts, trả về `200 OK`).
  2. `getRequest_recoversWhenIdleKeepAliveConnectionIsClosedAfterPriorRequest`: **PASS** (tái lập kịch bản socket keep-alive sau request trước bị server đóng, `GET` kế tiếp tự phục hồi trả `200 OK`).
  3. `getRequest_stopsAfterSingleRetry_whenSocketDropsPersistently`: **PASS** (dừng sau đúng `2` attempts, ném `IOException`).
  4. `getRequest_doesNotRetryOnReadTimeout`: **PASS** (`1` attempt, không retry khi `InterruptedIOException`).
  5. `getRequest_doesNotRetryWhenCallIsCanceled`: **PASS** (`1` attempt, không retry khi call đã cancel).
  6. `getRequest_doesNotRetryOnHttpErrorStatus`: **PASS** (`1` attempt, trả thẳng mã `500` không retry).
  7. `mutations_neverAutoRetryOnSocketDrop`: **PASS** (`POST`, `PUT`, `PATCH`, `DELETE` đều chỉ gửi đúng `1` attempt và ném `IOException`, tuyệt đối không retry).
- **IDE Diagnostics (`studio_analyze_file`):** `0 errors` trên cả `ApiClient.kt` và `ApiClientGetRetryPolicyTest.kt`.

---

## 6. Build result

- **Lệnh build:** `:app:assembleDebug`
- **Kết quả:** **BUILD SUCCESS** (`Build finished successfully.`) — **PASS**.

---

## 7. Bảo toàn hệ thống & Git working tree

- **MariaDB & dữ liệu thật:** Không truy vấn, không chạy migration, không sửa/xóa dữ liệu thật trên máy chủ hay Local (`TransactionStore`, `FinanceStore`).
- **Git working tree:** Toàn bộ **203** thay đổi Git trước đó (`git status --short`) được bảo toàn nguyên vẹn (không `reset`, không `checkout`, không `restore`, không `clean`, không commit/push). Sau thay đổi chỉ có `ApiClient.kt` (đã nằm trong danh sách modified sẵn có), thêm mới `ApiClientGetRetryPolicyTest.kt` và file báo cáo này.

---

## 8. Những phần PASS, FAIL và PENDING

- **PASS:**
  - Sửa lỗi stale keep-alive cho riêng `GET` trong `ApiClient.kt`.
  - Xác minh `POST`/`PUT`/`PATCH`/`DELETE` tuyệt đối không tự động retry (`mutations_neverAutoRetryOnSocketDrop`).
  - **47/47** unit tests liên quan PASS.
  - `:app:assembleDebug` BUILD SUCCESS.
  - Bảo toàn MariaDB, dữ liệu thật và 203 thay đổi Git đang tồn tại.
- **FAIL:**
  - Không có.
- **PENDING:**
  - Cài đặt lại debug APK mới build lên emulator và xác nhận lại thực tế trên thiết bị nếu cần (trong phiên trước emulator đang ở trạng thái đã đăng xuất cuối TC-06).
  - Chưa chuyển sang **Giai đoạn 1.2 — Remote Finance Wallet CRUD**, chờ xác nhận nghiệm thu từ bạn.
