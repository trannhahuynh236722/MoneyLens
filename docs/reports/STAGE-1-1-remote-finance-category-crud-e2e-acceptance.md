# Báo cáo nghiệm thu E2E — Giai đoạn 1.1: Remote Finance Category CRUD

**Ngày kiểm thử:** 2026-12-03  
**Phạm vi:** Kiểm thử và nghiệm thu E2E Giai đoạn 1.1 trên emulator kết nối Local Backend cổng `8081` (không chỉnh sửa source code, không thay đổi Backend/Database, không thực hiện Giai đoạn 1.2 hoặc 1.3).

---

## 1. Môi trường kiểm thử

- **Thiết bị / Emulator:** `emulator-5554` (`model:sdk_gphone16k_x86_64`, `device:emu64xa16k`) kết nối ổn định qua ADB.
- **Port forwarding:** `adb reverse --list` xác nhận `host-12 tcp:8081 tcp:8081` đang hoạt động.
- **Tài khoản kiểm thử:** Người dùng đăng nhập thủ công trực tiếp trên emulator (`huynh` / `nhahuynh01012004@gmail.com`). Không có access token, refresh token hoặc mật khẩu nào được ghi nhận trong báo cáo hay log.
- **Trạng thái sửa mã nguồn trong TASK 02:** `0` file mã nguồn bị chỉnh sửa.

---

## 2. Phiên bản APK

- **Đường dẫn APK:** `D:\doan2\app\build\outputs\apk\debug\app-debug.apk`
- **Kích thước & thời gian build:** `124,917,369` bytes (`12/3/2026 4:12:56 PM`)
- **Thông số gói ứng dụng:** `applicationId=com.moneylens.app`, `versionCode=1`, `versionName=1.0`, `minSdk=29`, `targetSdk=36`
- **Cài đặt lên emulator:** Cài đặt đè bằng `adb install -r` lúc `2026-12-03 16:21:43` (bảo toàn dữ liệu cục bộ, tuyệt đối không dùng `pm clear`).

---

## 3. Backend và Database đang sử dụng

- **Local Backend:** Đang chạy tại `127.0.0.1:8081` (`Test-NetConnection 127.0.0.1 -Port 8081` trả `TcpTestSucceeded = True`).
- **Kiểm tra endpoint thực tế:** `GET http://127.0.0.1:8081/api/v1/finance/categories` (chưa kèm token) trả `HTTP_STATUS=401` đúng chuẩn bảo mật.
- **Database:** MariaDB Local đã khôi phục từ bản backup xác minh 24/24 bảng trước đó; không chạy migration, không sửa schema, không thay đổi cấu hình hay mật khẩu Database; QA Docker container giữ nguyên không chạm tới.
- **Ghi chú dữ liệu test trên tài khoản máy chủ:** Trong quá trình E2E đã tạo và giữ ở trạng thái hoạt động danh mục test `QA_STAGE_1_1_1627_Edit` (`EXPENSE`, icon `car`, màu `#EEE6FF`); mọi danh mục có sẵn và dữ liệu giao dịch thật đều được giữ nguyên.

---

## 4. Danh sách test case

| Mã TC | Tên kịch bản | Phạm vi kiểm tra |
|---|---|---|
| **TC-01** | Xem danh mục hệ thống | Tab `Máy chủ`, phân biệt `Hệ thống` / `Cá nhân`, mở danh mục `SYSTEM` chỉ đọc (không sửa/lưu trữ) |
| **TC-02** | Tạo danh mục cá nhân | Tạo danh mục `EXPENSE` tên `QA_STAGE_1_1_1627`, chọn icon `bag` + màu số 2, lưu & `Làm mới` |
| **TC-03** | Chỉnh sửa danh mục | Mở `QA_STAGE_1_1_1627`, sửa thành `QA_STAGE_1_1_1627_Edit`, đổi icon `car` + màu số 4, lưu & `Làm mới` |
| **TC-04** | Lưu trữ và khôi phục | Lưu trữ danh mục QA -> xác nhận ẩn ở danh sách mặc định -> bật `Hiện danh mục đã lưu trữ` -> khôi phục -> tắt lọc & `Làm mới` |
| **TC-05** | Bảo vệ dữ liệu Local | Đối chiếu dữ liệu tab `Trên thiết bị` và màn hình `Home` trước kiểm thử, sau CRUD Remote và sau Đăng xuất |
| **TC-06** | Kiểm tra lỗi và cô lập phiên | Không tự động retry mutation khi mất mạng, chống double-submit, `Đăng xuất` xóa phiên Remote và chuyển tài khoản thứ hai |
| **TC-07** | Xác nhận xung đột 409 | Kiểm tra phản hồi HTTP `409` khi đổi tên/loại danh mục đã gắn giao dịch hoặc lưu trữ danh mục mặc định/cuối cùng |

---

## 5. Kết quả từng test: PASS / FAIL / BLOCKED / PENDING

| Mã TC | Trạng thái | Chi tiết kết quả quan sát |
|---|---|---|
| **TC-01** | **PASS** *(có ghi nhận lỗi mạng thoáng qua ở lần tải đầu)* | Tab `Máy chủ` ở lần mở đầu tiên sau đăng nhập gặp `"Lỗi kết nối mạng"` (`step 270`); bấm `"Thử lại"` tải thành công `"13 danh mục chi tiêu trên máy chủ"` (`step 280`). Nhấn `"Ăn uống"` (`Hệ thống · Chi tiêu · Mặc định`, icon khóa) mở hộp thoại `"Danh mục hệ thống (Chỉ đọc)"` chỉ có nút `"Đã hiểu"`, không có nút sửa/lưu trữ (`step 284`). |
| **TC-02** | **PASS** *(có ghi nhận lỗi mạng thoáng qua khi Làm mới)* | Mở sheet `"Thêm danh mục máy chủ"`, nhập `QA_STAGE_1_1_1627`, chọn icon `bag` và màu số 2 (`step 326`), bấm `"Lưu danh mục"`. Banner xanh `"Đã tạo danh mục \"QA_STAGE_1_1_1627\"."` (`step 330`), danh sách tăng lên `14 danh mục chi tiêu trên máy chủ` (`step 344`). Bấm `"Làm mới"` lần đầu gặp `"Lỗi kết nối mạng"` (`step 348`), bấm `"Thử lại"` tải lại đủ `14` danh mục và lọc `"QA_STAGE_1_1_"` vẫn thấy `QA_STAGE_1_1_1627` (`step 360`). |
| **TC-03** | **PASS** | Mở `QA_STAGE_1_1_1627` lên sheet `"Sửa danh mục máy chủ"` (`step 373`), sửa thành `QA_STAGE_1_1_1627_Edit`, đổi icon `car` và màu số 4 (`step 387`), bấm `"Lưu danh mục"`. Banner xanh `"Đã cập nhật danh mục \"QA_STAGE_1_1_1627_Edit\"."` (`step 391`). Bấm `"Làm mới"` thành công ngay không lỗi (`step 395`), danh mục vẫn giữ tên, icon `car` và màu số 4. |
| **TC-04** | **PASS** | Bấm nút `"Lưu trữ danh mục"` -> hộp thoại `"Xác nhận lưu trữ danh mục?"` (`step 399`) -> xác nhận -> banner `"Đã lưu trữ danh mục \"QA_STAGE_1_1_1627_Edit\"."`, tổng hoạt động giảm từ `14` về `13`, lọc `"QA_STAGE_1_1_"` hiển thị `"Không có danh mục máy chủ phù hợp."` (`step 403`). Bật `"Hiện danh mục đã lưu trữ"` -> hiển thị `"QA_STAGE_1_1_1627_Edit · Đã lưu trữ"` với badge `"Lưu trữ"` và nút `"Khôi phục danh mục"` (`step 407`). Bấm khôi phục -> hộp thoại `"Khôi phục danh mục?"` (`step 411`) -> xác nhận -> banner `"Đã khôi phục danh mục \"QA_STAGE_1_1_1627_Edit\"."`, tổng tăng lại `14` (`step 415`). Tắt `"Hiện danh mục đã lưu trữ"` và bấm `"Làm mới"` xác nhận danh mục hoạt động bình thường (`step 421`). |
| **TC-05** | **PASS** | Trước E2E: Home hiển thị `"25.000đ"` & `"Ăn uống"` (`03/12/2026`, `"-25.000đ"`); tab `Trên thiết bị` có `"8 danh mục chi tiêu"` (`Ăn uống: 1 giao dịch · Mặc định`, `Di chuyển`, `Mua sắm`, `Giải trí`, `Nhà ở`). Sau toàn bộ CRUD Remote (`step 425`, `step 440`) và sau Đăng xuất, toàn bộ số liệu Local và giao dịch giữ nguyên 100%. |
| **TC-06** | **PASS (Logout)** / **PENDING (Mất mạng mutation E2E & Chuyển tài khoản thứ hai E2E)** | • **Logout & cô lập phiên (PASS):** Đăng xuất tại màn `Tài khoản` (`step 446`, `step 450`) -> mở lại `Danh mục chi tiêu` tab `Máy chủ` thấy ngay trạng thái `"Yêu cầu đăng nhập"` (`step 466`), không rò rỉ danh mục tài khoản cũ; tab `Trên thiết bị` còn nguyên dữ liệu.<br>• **Chống gửi trùng request:** Đã kiểm chứng khóa `synchronized(mutationLock)` + kiểm tra `_mutationPhase.value is RemoteCategoryMutationPhase.Submitting` trong `RemoteFinanceCategoriesViewModel` và bộ unit test `RemoteFinanceCategoriesViewModelTest` (PASS).<br>• **Mất mạng khi mutation (E2E live): PENDING** — Do quy tắc không được tắt Local Backend `8081` hay thay đổi cấu hình môi trường, và `ApiClient` tự fallback `127.0.0.1` sang `10.0.2.2` trên emulator debug nên không thể cô lập mạng riêng cho mutation mà không dừng Backend. Hành vi không tự retry đã được xác nhận qua `ApiClient.retryOnConnectionFailure(false)`, quan sát thực tế trên `GET` (`step 270`, `step 348`) và `RemoteFinanceCategoryRepositoryTest` (PASS).<br>• **Chuyển tài khoản thứ hai (E2E live): PENDING** — Chưa có tài khoản kiểm thử thứ hai sẵn sàng để đăng nhập luân phiên trên emulator; cơ chế cô lập `SessionChanged` đã pass ở mức unit test. |
| **TC-07** | **PENDING (E2E dữ liệu thật)** / **PASS (Unit & Backend tests)** | Không sửa danh mục đang gắn giao dịch thật hoặc tạo giao dịch giả lên tài khoản người dùng để bảo toàn dữ liệu theo quy tắc TASK 02. Logic xử lý HTTP `409` đã được xác nhận qua **15/15** Backend tests (`CategoryServiceTest`, `CategoryControllerTest`) và **40/40** Android unit tests (`RemoteFinanceCategoryRepositoryTest`, `RemoteFinanceCategoriesViewModelTest`). |

---

## 6. Screenshot và bằng chứng

### Ảnh chụp màn hình thu thập từ `studio_ui_state`
*(Lưu tại `C:\Users\Tran Huynh Chi\.gemini\antigravity-acp\brain\b729bc8a-893b-4d4b-9af7-464e3667471b\.system_generated\steps\<step>\media_0.png`)*

- **Baseline Local trước E2E:** `steps/258/media_0.png` (Home `25.000đ`), `steps/266/media_0.png` (tab `Trên thiết bị`: `8 danh mục chi tiêu`).
- **TC-01:** `steps/270/media_0.png` (`Lỗi kết nối mạng` lần tải đầu), `steps/280/media_0.png` (`13 danh mục chi tiêu trên máy chủ`), `steps/284/media_0.png` (Dialog `Danh mục hệ thống (Chỉ đọc)`).
- **TC-02:** `steps/326/media_0.png` (Sheet tạo `QA_STAGE_1_1_1627`, icon `bag`, màu 2), `steps/330/media_0.png` & `steps/334/media_0.png` (Banner tạo thành công & thẻ danh mục), `steps/348/media_0.png` (`Lỗi kết nối mạng` khi `Làm mới`), `steps/354/media_0.png` & `steps/360/media_0.png` (`14 danh mục chi tiêu trên máy chủ` sau `Thử lại`).
- **TC-03:** `steps/373/media_0.png` & `steps/387/media_0.png` (Sheet sửa `QA_STAGE_1_1_1627_Edit`, icon `car`, màu 4), `steps/391/media_0.png` (Banner cập nhật thành công), `steps/395/media_0.png` (Giữ nguyên sau `Làm mới`, hiển thị đúng icon xe và nền tím nhạt `#EEE6FF`).
- **TC-04:** `steps/399/media_0.png` (Dialog xác nhận lưu trữ), `steps/403/media_0.png` (Danh sách ẩn còn `13`), `steps/407/media_0.png` (Hiển thị `QA_STAGE_1_1_1627_Edit · Đã lưu trữ`), `steps/411/media_0.png` (Dialog xác nhận khôi phục), `steps/415/media_0.png` & `steps/421/media_0.png` (Khôi phục thành công, `14` danh mục hoạt động sau `Làm mới`).
- **TC-05 & TC-06:** `steps/425/media_0.png` (`Trên thiết bị` giữ nguyên), `steps/440/media_0.png` (Home `25.000đ` giữ nguyên), `steps/446/media_0.png` & `steps/450/media_0.png` (Dialog Đăng xuất), `steps/466/media_0.png` (Tab `Máy chủ` sau đăng xuất hiển thị `Yêu cầu đăng nhập`).

### Bằng chứng HTTP & Logcat an toàn
- **HTTP check môi trường:** `GET http://127.0.0.1:8081/api/v1/finance/categories` không token trả `HTTP_STATUS=401`.
- **Logcat (`com.moneylens.app`):** Kiểm tra 150 dòng mới nhất trên `emulator-5554` cho thấy **0 crash, 0 unhandled exception, 0 ANR**; `ApiClient` không bật `HttpLoggingInterceptor` nên không ghi token/header ra logcat.

---

## 7. Các lỗi phát hiện

### Lỗi mức độ Nhỏ (Minor): `NetworkError` thoáng qua khi `GET /api/v1/finance/categories` trên kết nối keep-alive nhàn rỗi

- **Mô tả hiện tượng:**
  1. Lần tải đầu tiên khi chuyển sang tab `Máy chủ` sau đăng nhập (`step 270`) hiển thị `"Lỗi kết nối mạng"`, bấm `"Thử lại"` ngay sau đó thì thành công (`step 280`).
  2. Lần bấm `"Làm mới"` sau khi tạo danh mục (`step 348`, sau khoảng 15–20 giây không gửi request) hiển thị `"Lỗi kết nối mạng"`, bấm `"Thử lại"` ngay sau đó thì thành công (`step 354`).
  3. Các thao tác `POST` / `PUT` / `PATCH` và các lần `Làm mới` liền kề (`step 395`, `step 421`) đều thành công ngay lập tức.

- **Phân tích nguyên nhân gốc rễ (Root Cause — chỉ phân tích, chưa sửa code):**
  - Trong `D:\doan2\app\src\main\java\com\moneylens\app\data\remote\ApiClient.kt` (dòng 63), `buildHttpClient()` cấu hình `.retryOnConnectionFailure(false)` cho **toàn bộ** `OkHttpClient` dùng chung (bao gồm cả `GET` và `POST`/`PUT`/`PATCH`/`DELETE`), trong khi vẫn sử dụng `ConnectionPool` keep-alive mặc định của OkHttp.
  - Khi một kết nối HTTP/1.1 keep-alive nhàn rỗi qua `adb reverse` (`host-12 tcp:8081 tcp:8081`) hoặc Tomcat bị đóng từ phía server/tunnel sau khoảng thời gian idle, request `GET` kế tiếp tái sử dụng socket cũ trong pool sẽ gặp `IOException` (`EOFException` / `SocketException`). Vì `retryOnConnectionFailure(false)` tắt luôn cơ chế phục hồi stale socket của OkHttp cho `GET`, lỗi nổi trực tiếp lên UI thành `RemoteFinanceCategoryState.NetworkError` (`"Lỗi kết nối mạng"`), buộc người dùng bấm `"Thử lại"` (lúc này OkHttp mở socket mới và thành công ngay).

- **Đề xuất hướng khắc phục (chờ phê duyệt trước khi sửa):**
  - Giữ nguyên nguyên tắc **tuyệt đối không auto-retry các mutation** (`POST`, `PUT`, `PATCH`, `DELETE`) để bảo vệ tính toàn vẹn dữ liệu.
  - Với request **idempotent `GET`** (hoặc cấu hình riêng cho kết nối qua `adb reverse` / keep-alive ngắn hơn timeout của Tomcat như `ConnectionPool` TTL ngắn hoặc retry đúng 1 lần khi `GET` gặp stale-connection `IOException` trước khi trả `NetworkError`), giúp loại bỏ lỗi `"Lỗi kết nối mạng"` thoáng qua khi vừa mở tab `Máy chủ` hoặc bấm `"Làm mới"`.

---

## 8. Xác nhận bảo toàn dữ liệu Local

- **Tab `Trên thiết bị` (`CategoriesScreen`):** Trước E2E, sau E2E và sau Đăng xuất đều giữ nguyên `"8 danh mục chi tiêu"`, `"Ăn uống (1 giao dịch · Mặc định)"`, `"Di chuyển (0 giao dịch)"`, `"Mua sắm (0 giao dịch)"`, `"Giải trí (0 giao dịch)"`, `"Nhà ở"`.
- **Màn hình `Home` (`TransactionStore`):** Trước và sau E2E đều giữ nguyên tổng chi tháng 12/2026 `"25.000đ"`, lịch tuần ngày `3/12: 25.000đ` và giao dịch `"Ăn uống"` (`03/12/2026`, `"-25.000đ"`).
- **Kết luận:** `TransactionStore` và `FinanceStore` được bảo toàn tuyệt đối 100%, không có dữ liệu Local nào bị thêm, sửa, xóa hoặc ghi đè từ Remote.

---

## 9. Git working tree trước và sau kiểm thử

- **Trước kiểm thử E2E:** `git status --short` gồm **203** dòng.
- **Sau kiểm thử E2E (trước khi tạo file báo cáo này):** `git status --short` vẫn là **203** dòng (`totalLines: 203`), không có bất kỳ file source code, test hay cấu hình nào bị sửa, thêm hoặc xóa.
- **Sau khi tạo báo cáo:** Chỉ thêm mới duy nhất 1 file báo cáo tại `D:\doan2\docs\reports\STAGE-1-1-remote-finance-category-crud-e2e-acceptance.md`.

---

## 10. Kết luận nghiệm thu Giai đoạn 1.1

- **Các luồng chức năng cốt lõi E2E (TC-01, TC-02, TC-03, TC-04, TC-05 và Logout trong TC-06):** **ĐẠT (PASS)** trên thiết bị thật/emulator kết nối Local Backend `8081`.
- **Các mục còn `PENDING` theo giới hạn an toàn môi trường/dữ liệu của TASK 02:** Kiểm thử live trên emulator cho trường hợp mất mạng ngay lúc gửi mutation, chuyển đổi sang tài khoản thứ hai, và kích hoạt lỗi xung đột `409` trên danh mục có giao dịch thật (cả 3 kịch bản đều đã đạt 100% ở mức Backend tests 15/15 và Android unit tests 40/40).
- **Vấn đề phát hiện khi E2E:** Ghi nhận 1 lỗi mức độ nhỏ (`NetworkError` thoáng qua khi `GET` tái sử dụng socket keep-alive nhàn rỗi do `ApiClient` đặt `.retryOnConnectionFailure(false)` dùng chung; bấm `"Thử lại"` thành công ngay).
- **Trạng thái đề xuất:** **Sẵn sàng nghiệm thu Giai đoạn 1.1 (Conditional PASS / Ready for Acceptance)** — chờ người dùng quyết định:
  1. Nghiệm thu Giai đoạn 1.1 ngay và chuyển sang **Giai đoạn 1.2 — Remote Finance Wallet CRUD**, **hoặc**
  2. Phê duyệt khắc phục lỗi keep-alive `GET` thoáng qua trong `ApiClient.kt` (chỉ áp dụng cho `GET`, giữ nguyên non-retry cho mutation) trước khi sang Giai đoạn 1.2.
