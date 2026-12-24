# Báo cáo hoàn thành Giai đoạn 1.1 — Remote Finance Category CRUD

## 1. Mục tiêu
Triển khai hoàn chỉnh end-to-end chức năng **CRUD danh mục tài chính từ xa (Remote Finance Category CRUD)** trên Android kết nối với Backend API `/api/v1/finance/categories`:
- Xem danh sách danh mục `SYSTEM` và `USER` (bao gồm danh mục đã lưu trữ), lọc theo loại (`EXPENSE`/`INCOME`) và từ khóa.
- Tạo danh mục cá nhân mới (`POST /api/v1/finance/categories`).
- Chỉnh sửa danh mục cá nhân (`PUT /api/v1/finance/categories/{categoryId}`).
- Lưu trữ / khôi phục danh mục cá nhân (`PATCH /api/v1/finance/categories/{categoryId}/archive`).
- Bảo toàn tuyệt đối dữ liệu cục bộ (`TransactionStore`, `FinanceStore`), xử lý đầy đủ xác thực (401/refresh), phân quyền `SYSTEM` (403), xung đột dữ liệu (409), mất mạng, chống double-submit và cô lập phiên khi đăng xuất / chuyển tài khoản.

---

## 2. Root cause hoặc hiện trạng trước khi sửa
1. **Backend (`backend/.../category/`):**
   - Đã hoàn chỉnh từ trước qua kiểm tra `CategoryController`, `CategoryService`, `CategoryRepository`, `CategoryExceptionHandler`, `AuthenticatedUserResolver` và các DTO (`CreateCategoryRequest`, `UpdateCategoryRequest`, `ArchiveCategoryRequest`, `CategoryResponse`).
   - Toàn bộ validation, `@JsonAnySetter` từ chối field lạ (400), khóa bảo vệ danh mục `SYSTEM` (403), cô lập sở hữu theo user (404), kiểm tra xung đột (409: trùng tên, đổi tên/loại danh mục đã có giao dịch, lưu trữ danh mục hoạt động cuối cùng / danh mục chi tiêu mặc định cuối cùng) và `Cache-Control: no-store` đều đã có sẵn và đạt 15/15 unit/WebMvc/repository tests. **Không cần chỉnh sửa Backend.**
2. **Android (`app/`):**
   - Trước khi triển khai 1.1, `FinanceCategoryApi` chỉ có duy nhất `GET api/v1/finance/categories` (read-only).
   - `FinanceCategoryDto.kt` chưa có `CreateCategoryDto`, `UpdateCategoryDto`, `ArchiveCategoryDto`.
   - `RemoteFinanceCategoryRepository` chỉ có `load(...)`, chưa có `createCategory`, `updateCategory`, `archiveCategory` và chưa có cơ chế phát sự kiện đồng bộ khi danh mục thay đổi.
   - `RemoteFinanceCategoriesViewModel` và `RemoteCategoriesContent` chỉ hiển thị chế độ `(Chỉ đọc)`, chưa có editor sheet tạo/sửa, hộp thoại xác nhận lưu trữ/khôi phục, hộp thoại thông tin chỉ đọc cho danh mục `SYSTEM`, và banner phản hồi mutation.
   - `RemoteMonthlyBudgetsViewModel` chưa invalidate cache danh mục khi có mutation từ màn hình Danh mục.

---

## 3. File đã chỉnh sửa
### Mã nguồn chính (Android — không sửa Backend)
1. `app/src/main/java/com/moneylens/app/data/remote/finance/FinanceCategoryDto.kt`
2. `app/src/main/java/com/moneylens/app/data/remote/finance/FinanceCategoryApi.kt`
3. `app/src/main/java/com/moneylens/app/data/RemoteFinanceCategoryRepository.kt`
4. `app/src/main/java/com/moneylens/app/ui/screens/finance/remote/RemoteMonthlyBudgetsViewModel.kt`
5. `app/src/main/java/com/moneylens/app/ui/screens/finance/remote/RemoteFinanceCategoriesViewModel.kt`
6. `app/src/main/java/com/moneylens/app/ui/screens/finance/remote/RemoteCategoriesContent.kt`
7. `app/src/main/java/com/moneylens/app/ui/screens/finance/CategoriesScreen.kt`

### Unit Test (Android)
8. `app/src/test/java/com/moneylens/app/RemoteFinanceCategoryRepositoryTest.kt`
9. `app/src/test/java/com/moneylens/app/RemoteFinanceCategoriesViewModelTest.kt`
10. `app/src/test/java/com/moneylens/app/RemoteMonthlyBudgetsViewModelTest.kt`

### Báo cáo
11. `docs/reports/STAGE-1-1-remote-finance-category-crud-report.md` (file mới)

---

## 4. Những thay đổi thực hiện
1. **Strict Request DTOs & Retrofit API (`FinanceCategoryDto.kt`, `FinanceCategoryApi.kt`):**
   - Bổ sung `CreateCategoryDto`, `UpdateCategoryDto` (đúng 5 field: `type`, `name`, `iconKey`, `colorHex`, `defaultCategory`) và `ArchiveCategoryDto` (`archived`) để khớp `@JsonAnySetter` phía Backend.
   - Bổ sung `@POST("api/v1/finance/categories")`, `@PUT("api/v1/finance/categories/{categoryId}")`, `@PATCH("api/v1/finance/categories/{categoryId}/archive")`.
2. **Repository CRUD & Bảo toàn phiên (`RemoteFinanceCategoryRepository.kt`):**
   - Thêm `createCategory`, `updateCategory`, `archiveCategory` với `RemoteCategoryMutationInput` và `RemoteCategoryMutationResult`.
   - Chuẩn hóa và kiểm tra hợp lệ đầu vào trước khi gọi mạng: cắt khoảng trắng `name` (1..80 ký tự), chuẩn hóa `iconKey` rỗng thành `null`, kiểm tra mã màu `#RRGGBB` viết hoa, chặn `defaultCategory = true` cho `INCOME`, chặn `categoryId <= 0`.
   - Pre-refresh access token hết hạn đúng 1 lần trước khi gửi mutation qua `resolveActiveSession(owner)` gắn chặt với `boundSession.sameLogin(...)`.
   - Tuyệt đối **không tự động retry** mutation sau `IOException`, timeout, `401`, `429` hoặc `5xx`.
   - Lọc thông báo lỗi từ server (`parseSafeCategoryErrorMessage`), chặn chuỗi SQL/JDBC/Bearer/Exception.
   - Xác thực phản hồi (`ownership == USER`, `!systemCategory`, khớp `categoryId` khi `PUT`/`PATCH`), phát `globalMutationEvents` khi mutation thành công.
   - Không đọc/ghi `FinanceStore` hoặc `TransactionStore`.
3. **Đồng bộ cache cho Budget Picker (`RemoteMonthlyBudgetsViewModel.kt`):**
   - Lắng nghe `RemoteFinanceCategoryRepository.globalMutationEvents` để đặt lại `loadedCategoriesOwner = null`, giúp danh sách danh mục trong màn Ngân sách tự làm mới ở lần kiểm tra phiên tiếp theo.
4. **ViewModel & State Management (`RemoteFinanceCategoriesViewModel.kt`):**
   - Quản lý `editorDraft`, `pendingArchive`, `mutationPhase` (`Idle`, `ValidationError`, `Submitting`, `Success`, `Rejected`, `NetworkError`, `SessionChanged`).
   - Ngăn double-submit bằng `mutationLock` + trạng thái `Submitting`.
   - Chặn mở editor / archive cho danh mục `SYSTEM` (trả `Rejected(statusCode = 403)`).
   - Xóa `defaultCategory` tự động nếu chuyển loại từ `EXPENSE` sang `INCOME`.
   - Cô lập theo `sessionRevision`, `loadRequestToken` và `boundSession`; hủy và loại bỏ mọi kết quả stale khi đăng xuất hoặc chuyển tài khoản; Việt hóa thông điệp xung đột (409) từ Backend.
5. **UI Jetpack Compose (`RemoteCategoriesContent.kt`, `CategoriesScreen.kt`):**
   - Gỡ bỏ nhãn `(Chỉ đọc)` trên tab Máy chủ; thêm nút `+ Thêm danh mục` ở cả trạng thái `Success` và `Empty`.
   - `RemoteCategoryItemCard`: danh mục `SYSTEM` hiển thị biểu tượng khóa và mở hộp thoại thông tin chỉ đọc khi bấm; danh mục `USER` mở `RemoteCategoryEditorSheet` khi bấm và có nút Archive/Restore kèm hộp thoại xác nhận `RemoteCategoryArchiveConfirmDialog`.
   - `RemoteCategoryEditorSheet`: nhập tên (tối đa 80 ký tự), chọn loại `EXPENSE`/`INCOME`, 9 icon (`food`, `bag`, `car`, `home`, `game`, `health`, `study`, `wallet`, `other`), 7 màu palette, switch mặc định (chỉ bật cho `EXPENSE` chưa lưu trữ), hiển thị lỗi inline ngay trong sheet.
   - `CategoriesScreen`: đóng editor/archive prompt remote khi chuyển về tab `Trên thiết bị`; tab `Trên thiết bị` (`FinanceStore`/`TransactionStore`) giữ nguyên hoàn toàn.

---

## 5. Test đã chạy và kết quả
### Backend (đã chạy trước bước chỉnh sửa Android, Backend không thay đổi sau đó)
- Lệnh: `.\mvnw.cmd test "-Dtest=CategoryControllerTest,CategoryServiceTest,CategoryRepositoryTest"` tại `D:\doan2\backend`
- Kết quả: **15/15 PASS**, 0 failures, `BUILD SUCCESS`.

### Android Unit Tests (chạy sau lần chỉnh sửa cuối cùng)
- Lệnh: `:app:testDebugUnitTest --tests "com.moneylens.app.RemoteFinanceCategoryRepositoryTest" --tests "com.moneylens.app.RemoteFinanceCategoriesViewModelTest" --tests "com.moneylens.app.RemoteMonthlyBudgetsViewModelTest"`
- Kết quả: **40 passed, 0 skipped, 0 failed**.
  - `RemoteFinanceCategoryRepositoryTest`: kiểm tra HTTP thật qua `LocalMockHttpServer` cho `GET`, `POST` (201), `PUT` (200), `PATCH` archive/restore (200) đúng JSON contract; pre-validation; pre-refresh token hết hạn 1 lần; không retry trên 401/500/`IOException`; lọc SQL leak; kiểm tra `ownership`/`systemCategory`/`categoryId`; phát `globalMutationEvents`; hủy/bỏ qua khi logout hoặc đổi tài khoản và không chạm `FinanceStore`/`TransactionStore`.
  - `RemoteFinanceCategoriesViewModelTest`: kiểm tra load/empty/retry/401/403, create/edit/archive/restore end-to-end, bảo vệ danh mục `SYSTEM` (403), xung đột 409, mất mạng không retry, khóa double-submit, logout/account switch giữa chừng mutation xóa draft/prompt, và giữ nguyên hành vi cục bộ.
  - `RemoteMonthlyBudgetsViewModelTest`: tất cả test budget hiện có + test mới `categoryGlobalMutationEvent_invalidatesCachedCategoriesForBudgetPicker` đều PASS.

---

## 6. Build result
- Lệnh: `:app:assembleDebug :app:compileDebugAndroidTestKotlin`
- Kết quả: **BUILD SUCCESS** (`Build finished successfully.`), không có lỗi biên dịch ở cả `debug` APK và `debugAndroidTest` sources.
- IDE Diagnostics (`studio_analyze_file`) trên 4 file Kotlin chính đã sửa (`RemoteFinanceCategoryRepository.kt`, `RemoteFinanceCategoriesViewModel.kt`, `RemoteCategoriesContent.kt`, `CategoriesScreen.kt`): **0 errors**.

---

## 7. Những phần PASS, FAIL và PENDING
- **PASS:**
  - Hợp đồng API Backend `/api/v1/finance/categories` (15/15 Backend tests PASS).
  - Repository + ViewModel + UI CRUD cho Remote Finance Category trên Android.
  - 40/40 Android unit tests liên quan (Repository, Categories ViewModel, Monthly Budgets ViewModel sync).
  - Build `:app:assembleDebug` và `:app:compileDebugAndroidTestKotlin` thành công.
  - Dữ liệu `TransactionStore` và `FinanceStore` được bảo toàn nguyên vẹn.
- **FAIL:**
  - Không có.
- **PENDING (Chưa thực hiện ngoài phạm vi test đơn vị / build):**
  - Kiểm thử thủ công E2E trên thiết bị/emulator kết nối trực tiếp tới Local Backend cổng `8081` với tài khoản thật (bao gồm case danh mục đã gắn giao dịch để xác nhận Backend trả 409 khi đổi tên/loại nhưng cho phép đổi icon/màu/mặc định, và case nhấn nhanh/mất mạng thực tế).
  - Chưa bắt đầu Giai đoạn **1.2 (Remote Finance Wallet CRUD)** và **1.3 (Category Picker & Wallet Picker trong Remote Transaction Form)** theo đúng yêu cầu chờ nghiệm thu.

---

## 8. Hướng dẫn kiểm thử tiếp theo
1. Đảm bảo Local Backend đang chạy ở cổng `8081` và thiết bị/emulator đã `adb reverse tcp:8081 tcp:8081` (hoặc cài bản debug APK vừa build).
2. Mở ứng dụng → đăng nhập tài khoản → vào **Quản lý danh mục** → chọn tab **Máy chủ**:
   - **Xem & bảo vệ danh mục Hệ thống:** Bấm vào một danh mục có nhãn `Hệ thống` → xác nhận chỉ hiện hộp thoại thông tin chỉ đọc, không cho sửa/lưu trữ.
   - **Tạo mới (201):** Bấm `+ Thêm danh mục`, nhập tên, chọn loại `Chi tiêu`/`Thu nhập`, icon, màu, thử bật/tắt `Mặc định` (chỉ bật được khi chọn `Chi tiêu`) → Lưu → xác nhận xuất hiện trong danh sách và giữ nguyên sau khi bấm `Làm mới`.
   - **Sửa & Xung đột (200 / 409):** Mở một danh mục `Cá nhân` vừa tạo → sửa tên/icon/màu → Lưu; nếu danh mục đã có giao dịch từ xa, thử đổi tên/loại để kiểm tra thông báo 409 tiếng Việt và thử đổi riêng icon/màu để kiểm tra cập nhật thành công.
   - **Lưu trữ & Khôi phục:** Bấm biểu tượng lưu trữ trên danh mục cá nhân → xác nhận hộp thoại → bật `Hiện danh mục đã lưu trữ` để thấy nhãn `Đã lưu trữ` → bấm khôi phục để đưa về hoạt động bình thường.
   - **Kiểm tra cô lập:** Quay lại tab **Trên thiết bị** xác nhận dữ liệu local không đổi; thử đăng xuất hoặc đăng nhập tài khoản khác và quay lại tab **Máy chủ** để xác nhận không rò rỉ dữ liệu tài khoản cũ.
3. Sau khi bạn xác nhận nghiệm thu Giai đoạn 1.1, bước tiếp theo sẽ là **Giai đoạn 1.2 — Remote Finance Wallet CRUD**.
