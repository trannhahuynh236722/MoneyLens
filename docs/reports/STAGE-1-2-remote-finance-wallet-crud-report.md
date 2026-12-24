# Báo cáo triển khai Giai đoạn 1.2 — Remote Finance Wallet CRUD

## 1. Mục tiêu
Hoàn thiện chức năng quản lý ví trên máy chủ (**Remote Finance Wallet CRUD**) end-to-end từ Android tới Spring Boot Backend (`/api/v1/finance/wallets`), bao gồm:
- Xem danh sách ví đang hoạt động và ví đã lưu trữ (`GET /api/v1/finance/wallets?includeArchived=true`).
- Xem chi tiết ví và bảng tính số dư từ Backend (`GET /api/v1/finance/wallets/{walletId}` + `GET /api/v1/finance/wallets/{walletId}/balance`).
- Tạo ví mới (`POST /api/v1/finance/wallets` hỗ trợ `clientUuid` idempotency).
- Chỉnh sửa ví (`PUT /api/v1/finance/wallets/{walletId}`).
- Lưu trữ và khôi phục ví (`PATCH /api/v1/finance/wallets/{walletId}/archive`).
- Đặt ví mặc định (`PATCH /api/v1/finance/wallets/{walletId}/default`).
- Hiển thị tổng số dư và số dư từng ví chính xác từ Backend Wallet Balance API, xử lý các trạng thái `AVAILABLE`, `UNAVAILABLE_FRACTIONAL_AMOUNT`, `UNAVAILABLE_OVERFLOW` mà không bao giờ hiển thị `0đ` giả khi không khả dụng.
- Cô lập hoàn toàn theo phiên đăng nhập / tài khoản và bảo toàn tuyệt đối dữ liệu cục bộ (`TransactionStore`, `FinanceStore`).

---

## 2. Phạm vi & Nguyên tắc bảo toàn
- **Giữ nguyên 100% dữ liệu cục bộ:** Tab **Trên thiết bị** (`FinanceStore`, `TransactionStore`) không bị ghi đè, không tự động đồng bộ hay đẩy ví local lên máy chủ.
- **Không đụng Database / Backend config / Migration:** Không chạy migration, không sửa mật khẩu hoặc cấu hình MariaDB.
- **Giữ nguyên chính sách `ApiClient.kt`:** Không chỉnh sửa `ApiClient.kt`; mọi request non-GET (`POST`/`PUT`/`PATCH`) chỉ chạy `chain.proceed()` đúng một lần, không fallback host và không tự động retry.
- **Không chạm phạm vi khác:** Không sửa Auth/OTP, không triển khai Category/Wallet Picker trong Remote Transaction Form (Giai đoạn 1.3), chưa chạy manual E2E trên emulator trong task này.

---

## 3. Kiểm toán Backend & Bảng đối chiếu trước khi sửa (TASK A)

### Hợp đồng Backend thực tế đã kiểm chứng
- `WalletController.java`, `WalletService.java`, `WalletRepository.java`, `WalletExceptionHandler.java`
- `CreateWalletRequest.java`, `UpdateWalletRequest.java`, `ArchiveWalletRequest.java`, `WalletResponse.java`
- `WalletBalanceController.java`, `WalletBalanceService.java`, `WalletBalanceRepository.java`
- `WalletBalanceCalculationStatus.java`, `WalletBalanceResponse.java`, `WalletBalancesSummaryResponse.java`
- Schema: `wallets` (`wallet_id`, `user_id`, `client_uuid`, `name`, `kind` [`CASH|BANK|EWALLET`], `opening_balance`, `icon_key`, `is_default`, `is_active`, `created_at`, `updated_at`) — **không có cột `color_hex`**; mọi DTO request đều gắn `@JsonAnySetter` từ chối field lạ.

### Bảng đối chiếu trước khi triển khai

| Chức năng | Backend | Android API | Repository | ViewModel | UI | Còn thiếu trước khi sửa |
|---|---|---|---|---|---|---|
| Xem danh sách ví | `GET /api/v1/finance/wallets` | Đã có `getWallets` | Đã có `load` | Đã có `loadWallets` | Đã có list (nhãn Chỉ đọc) | Gỡ nhãn Chỉ đọc, thêm menu/hành động quản lý |
| Số dư & Tổng số dư | `GET /wallets/balances` | Đã có `getWalletBalances` | Đã có `load` + validation | Đã có `Success`/`BalancesUnavailable` | Đã có `RemoteWalletSummaryCard` | Giữ nguyên độ chính xác số dư Backend |
| Xem chi tiết ví | `GET /wallets/{id}` & `/balance` | Đã có `getWallet`, `getWalletBalance` | Có `loadSingleWallet` (ghi đè list `stored`) | Chưa có detail state | Chưa có màn/sheet chi tiết | Cần `fetchWalletDetail` không ghi đè list, `detailState`, `RemoteWalletDetailSheet` |
| Tạo ví | `POST /api/v1/finance/wallets` (201 / 200 idempotent) | Chưa có | Chưa có | Chưa có | Chưa có | DTO `CreateWalletDto`, `@POST`, `createWallet`, form tạo + `clientUuid` |
| Chỉnh sửa ví | `PUT /api/v1/finance/wallets/{id}` (200 / 409) | Chưa có | Chưa có | Chưa có | Chưa có | DTO `UpdateWalletDto`, `@PUT`, `updateWallet`, form sửa (không cho sửa số dư hiện tại) |
| Lưu trữ / Khôi phục | `PATCH /wallets/{id}/archive` | Chưa có | Chưa có | Chưa có | Chưa có | DTO `ArchiveWalletDto`, `@PATCH`, `archiveWallet`, dialog xác nhận + xử lý 409 |
| Đặt ví mặc định | `PATCH /wallets/{id}/default` | Chưa có | Chưa có | Chưa có | Chưa có | `@PATCH`, `setDefaultWallet`, nút/menu đặt mặc định, chặn ví đã lưu trữ |

---

## 4. File đã chỉnh sửa và tạo mới

### Mã nguồn chính (Android — không sửa Backend)
1. `app/src/main/java/com/moneylens/app/data/remote/finance/FinanceWalletDto.kt`
2. `app/src/main/java/com/moneylens/app/data/remote/finance/FinanceWalletApi.kt`
3. `app/src/main/java/com/moneylens/app/data/RemoteFinanceWalletRepository.kt`
4. `app/src/main/java/com/moneylens/app/ui/screens/finance/remote/RemoteFinanceWalletsViewModel.kt`
5. `app/src/main/java/com/moneylens/app/ui/screens/finance/remote/RemoteWalletsContent.kt`
6. `app/src/main/java/com/moneylens/app/ui/screens/finance/WalletsScreen.kt`

### Unit Test (Android)
7. `app/src/test/java/com/moneylens/app/RemoteFinanceWalletRepositoryTest.kt`
8. `app/src/test/java/com/moneylens/app/RemoteFinanceWalletsViewModelTest.kt`
9. `app/src/test/java/com/moneylens/app/RemoteTransactionWalletViewModelTest.kt` (cập nhật fake `FinanceWalletApi` để khớp interface mới)
10. `app/src/test/java/com/moneylens/app/RemoteWalletTransfersViewModelTest.kt` (cập nhật fake `FinanceWalletApi` để khớp interface mới)

### Báo cáo
11. `docs/reports/STAGE-1-2-remote-finance-wallet-crud-report.md` (file mới)

---

## 5. Thay đổi phía Backend
- **Không chỉnh sửa mã nguồn Backend.**
- Toàn bộ endpoint `WalletController` (`GET`, `POST`, `PUT`, `PATCH /archive`, `PATCH /default`), `WalletBalanceController`, validation (`@NotBlank`, `@Size(max=50)`, `@Pattern(CASH|BANK|EWALLET)`, whole VND `0..999_999_999_999_999`, `@JsonAnySetter`), idempotency (`clientUuid`), conflict handling (`409`) và `WalletExceptionHandler` đã khớp đầy đủ với yêu cầu Giai đoạn 1.2.

---

## 6. Thay đổi tầng API & DTO Android
- **`FinanceWalletDto.kt`:**
  - Bổ sung `CreateWalletDto` (đúng 6 field: `name`, `kind`, `openingBalance`, `iconKey`, `defaultWallet`, `clientUuid`).
  - Bổ sung `UpdateWalletDto` (đúng 5 field: `name`, `kind`, `openingBalance`, `iconKey`, `defaultWallet`; không gửi `clientUuid`).
  - Bổ sung `ArchiveWalletDto` (đúng 1 field: `archived`).
  - Tuyệt đối không gửi field ngoài hợp đồng (như `colorHex`) để tránh bị `@JsonAnySetter` trên Backend từ chối `400`.
- **`FinanceWalletApi.kt`:**
  - Bổ sung `@POST("api/v1/finance/wallets") createWallet(...)`
  - Bổ sung `@PUT("api/v1/finance/wallets/{walletId}") updateWallet(...)`
  - Bổ sung `@PATCH("api/v1/finance/wallets/{walletId}/archive") archiveWallet(...)`
  - Bổ sung `@PATCH("api/v1/finance/wallets/{walletId}/default") setDefaultWallet(...)`

---

## 7. Thay đổi tầng Repository & Bảo mật phiên / Chính sách Retry
- **`RemoteFinanceWalletRepository.kt`:**
  - Tách `resolveActiveSession(originalOwner)` để dùng chung cho GET và mutation.
  - Bổ sung `fetchWalletDetail(walletId, boundSession)` tải đồng bộ chi tiết ví + số dư mới nhất từ Backend mà **không ghi đè** `stored` list state của repository.
  - Bổ sung `createWallet`, `updateWallet`, `archiveWallet`, `setDefaultWallet` trả về `RemoteWalletMutationResult<RemoteFinanceWallet>`:
    - Pre-validation đầu vào chặt chẽ (tên 1..50 ký tự, `openingBalance` số nguyên VND `0..999_999_999_999_999`, `iconKey` 1..80 ký tự hoặc `null`, `clientUuid` đúng định dạng UUID chuẩn chữ thường, `walletId > 0`).
    - Pre-refresh access token hết hạn tối đa 1 lần trước khi gửi mutation; **tuyệt đối không tự động retry** mutation sau `IOException`, timeout, `401`, `409`, `429`, hoặc `5xx`.
    - `createWallet` chấp nhận cả `201 Created` và `200 OK` (idempotency replay theo `clientUuid` và header `Idempotency-Replayed`).
    - Lọc thông điệp lỗi server qua `parseSafeWalletErrorMessage(...)` để ngăn lộ chuỗi SQL/JDBC/Bearer/Exception.
    - Xác thực phản hồi (`ownership == USER`, khớp `walletId`, khớp trạng thái `archived`/`active`/`defaultWallet`) và phát `invalidateRemoteBalances(owner.loginId)` khi mutation thành công.
    - Kiểm tra `sameLogin(owner)` trước và sau mọi call; trả `SessionChanged` nếu tài khoản thay đổi hoặc đăng xuất giữa chừng.

---

## 8. Thay đổi tầng ViewModel & Quản lý trạng thái
- **`RemoteFinanceWalletsViewModel.kt`:**
  - Bổ sung `detailState` (`RemoteWalletDetailUiState`), `editorDraft` (`RemoteWalletDraft`), `pendingArchive` (`RemoteWalletArchivePrompt`), `mutationPhase` (`RemoteWalletMutationPhase`).
  - Bảo vệ chống double-submit đồng bộ bằng `mutationLock` + trạng thái `Submitting`.
  - Quản lý `clientUuid` idempotency cho thao tác tạo ví: giữ nguyên `clientUuid` nếu người dùng bấm lưu lại sau lỗi mạng không rõ kết quả với payload giữ nguyên, và tự sinh `clientUuid` mới nếu người dùng sửa `name`, `kind`, `openingBalance` hoặc `iconKey`.
  - Phân biệt rõ **mutation thành công nhưng refresh danh sách thất bại** (`RemoteWalletMutationPhase.Success(..., listRefreshFailed = true)` với thông báo hướng dẫn bấm Làm mới), tránh nhầm lẫn thành lỗi tạo/sửa ví.
  - Xử lý lỗi mạng rõ ràng cho mutation: thông báo ứng dụng không tự động gửi lại và hướng dẫn làm mới kiểm tra trạng thái trên máy chủ trước khi thử lại.
  - Khóa `defaultWallet = false` khi `isArchived = true` trong draft sửa và chặn gọi `setDefaultWallet` ở client nếu ví đang lưu trữ (`Rejected(409)`).
  - Việt hóa thông điệp xung đột (409) và validation từ Backend qua `localizeWalletServerMessage`.
  - Đồng bộ `isSelfMutating` & `loadedInvalidationVersion` với `globalBalanceInvalidationEvents` để không tự reload thừa sau mutation của chính mình nhưng vẫn tự động làm mới khi màn Chuyển ví hoặc Gắn ví giao dịch phát sinh thay đổi.
  - `clearForLogout()` và `clearForSessionSwitch()` hủy mọi job đang chạy, tăng `sessionRevision` / `loadRequestToken` / `detailRequestToken` và xóa sạch `detailState`, `editorDraft`, `pendingArchive`, `mutationPhase`, `repository` state.

---

## 9. Thay đổi tầng UI Jetpack Compose & Light/Dark Mode
- **`RemoteWalletsContent.kt` & `WalletsScreen.kt`:**
  - Gỡ bỏ nhãn `(Chỉ đọc)` ở banner, summary card và subtitle tab `Máy chủ`.
  - Bổ sung `RemoteWalletMutationBanner` hiển thị tiến trình, kết quả thành công, cảnh báo khi `listRefreshFailed == true` (kèm nút `Làm mới`), lỗi 401/403/409/mất mạng/chuyển phiên.
  - Trạng thái `Empty` và `BalancesUnavailable` đều cho phép `+ Thêm ví mới` và `Làm mới`.
  - `RemoteWalletItemCard`: bấm vào thẻ mở `RemoteWalletDetailSheet`, kèm menu tùy chọn `⋮` (`Xem chi tiết`, `Chỉnh sửa`, `Đặt làm ví mặc định`, `Lưu trữ ví` / `Khôi phục ví`).
  - `RemoteWalletDetailSheet`: hiển thị đầy đủ số dư hiện tại, số dư ban đầu, thu nhập gắn ví, chi tiêu gắn ví, chuyển tiền đến, chuyển tiền đi, số giao dịch gắn ví, ngày tạo, cập nhật lần cuối và các nút thao tác (`Chỉnh sửa ví`, `Đặt làm ví mặc định`, `Lưu trữ ví`/`Khôi phục ví`).
  - `RemoteWalletEditorSheet`: nhập tên (tối đa 50 ký tự), chọn loại ví (`Tiền mặt`, `Ngân hàng`, `Ví điện tử`), nhập `Số dư ban đầu (VND)` với preview định dạng tiền VND, chọn icon (`REMOTE_WALLET_ICON_OPTIONS`), bật/tắt `Đặt làm ví mặc định` (tự khóa khi ví đã lưu trữ). Khi ở chế độ Sửa, hiển thị chỉ đọc `Số dư hiện tại trên máy chủ` và chú thích rõ không sửa trực tiếp số dư hiện tại.
  - `RemoteWalletArchiveConfirmDialog`: hộp thoại xác nhận lưu trữ/khôi phục, ghi rõ giao dịch & lịch sử chuyển tiền trước đó được giữ nguyên và trạng thái mặc định sẽ bị gỡ nếu lưu trữ ví mặc định.
  - Đảm bảo tương thích **Light Mode & Dark Mode**: dùng `MaterialTheme.colorScheme.*`, `MoneyLensDesign.colors.isDark` cho chip mặc định, và `contentColor = Color.White` trên nút `MoneyLensPurple` để tương phản rõ ở cả hai giao diện.
  - Tab **Trên thiết bị** (`WalletsScreen.kt`) giữ nguyên 100%; khi chuyển từ `Máy chủ` về `Trên thiết bị`, tự động đóng editor/detail/archive prompt của remote.

---

## 10. Bảo toàn độ chính xác số dư ví từ Backend (TASK E)
- Toàn bộ số dư từng ví và tổng số dư vẫn lấy duy nhất từ Backend Wallet Balance API (`openingBalance + totalAssignedIncome - totalAssignedExpense + totalIncomingTransfers - totalOutgoingTransfers`), hỗ trợ số nguyên VND lớn tới `999.999.999.999.999` và số dư âm.
- Các trạng thái `UNAVAILABLE_FRACTIONAL_AMOUNT`, `UNAVAILABLE_OVERFLOW` và `BalancesUnavailable` tiếp tục hiển thị `"Không khả dụng"` + giải thích tiếng Việt rõ ràng, tuyệt đối không quy về `0đ`.
- Form sửa ví chỉ cho phép chỉnh sửa thuộc tính hợp đồng (`name`, `kind`, `openingBalance`, `iconKey`, `defaultWallet`) và hiển thị số dư hiện tại dưới dạng chỉ đọc.

---

## 11. Bảo toàn dữ liệu cục bộ & Cô lập phạm vi
- Kiểm chứng qua unit test rằng toàn bộ thao tác Load / Create / Detail / Edit / Archive / Restore / Set Default không gọi `FinanceStore` hay `TransactionStore` (`assignTransactionCallCount == 0`, `insertCallCount == 0`, `saveCallCount == 0`, `deleteCallCount == 0`).
- Chưa đụng tới Category/Wallet Picker trong Transaction Form (Giai đoạn 1.3).

---

## 12. Kiểm thử đã chạy & Kết quả Build

### Backend (kiểm chứng báo cáo surefire hiện có — Backend không chỉnh sửa)
- `WalletControllerTest`: 5/5 PASS
- `WalletServiceTest`: 7/7 PASS
- `WalletRepositoryTest`: 2/2 PASS
- `WalletBalanceControllerTest`: 3/3 PASS
- `WalletBalanceServiceTest`: 5/5 PASS
- `WalletBalanceRepositoryTest`: 2/2 PASS
- Tổng Backend Wallet & Balance: **24/24 PASS** (`0` failures, `0` errors).

### Android Unit Tests (chạy sau lần chỉnh sửa cuối cùng)
1. `:app:testDebugUnitTest --tests "com.moneylens.app.RemoteFinanceWalletRepositoryTest" --tests "com.moneylens.app.RemoteFinanceWalletsViewModelTest"`
   - Kết quả: **31 passed, 0 skipped, 0 failed**.
2. `:app:testDebugUnitTest --tests "com.moneylens.app.RemoteTransactionWalletViewModelTest" --tests "com.moneylens.app.RemoteWalletTransfersViewModelTest" --tests "com.moneylens.app.RemoteTransactionWalletRepositoryTest" --tests "com.moneylens.app.RemoteWalletTransferRepositoryTest" --tests "com.moneylens.app.ApiClientGetRetryPolicyTest"`
   - Kết quả: **89 passed, 0 skipped, 0 failed**.
- Tổng Android targeted unit tests: **120/120 PASS** (bao gồm 15/15 `ApiClientGetRetryPolicyTest`, các test HTTP thật qua `LocalMockHttpServer`, và đầy đủ kịch bản CRUD/detail/validation/409/double-submit/network retry/refresh failure/logout/account switch/local isolation).

### Android Build & AndroidTest Compile
- `:app:assembleDebug :app:compileDebugAndroidTestKotlin` -> **BUILD SUCCESS (`Build finished successfully.`)**.
- IDE Diagnostics (`studio_analyze_file`) trên 6 file nguồn Kotlin chính đã sửa -> **0 errors**.

---

## 13. Đối chiếu bảo toàn Git working tree
- `HEAD` trước và sau: `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` (không đổi).
- So sánh `git status --porcelain=v1 -uall` trước khi làm (`471` entries) và sau khi hoàn thành code + test (`471` entries): **trùng khớp 100%, không mất, không ghi đè, không reset/revert bất kỳ thay đổi nào có sẵn**, chỉ có thêm 1 file báo cáo mới `docs/reports/STAGE-1-2-remote-finance-wallet-crud-report.md`.

---

## 14. Hạng mục PENDING & Hướng dẫn kiểm thử tiếp theo
- **PENDING:**
  - Chưa chạy manual E2E trên emulator/thiết bị với Local Backend cổng `8081` (chờ bạn review báo cáo và nghiệm thu trước khi kiểm thử E2E hoặc sang Giai đoạn 1.3).
- **Hướng dẫn test thủ công khi kiểm thử E2E trên `8081`:**
  1. Mở **Quản lý ví** -> tab **Máy chủ** -> kiểm tra danh sách, tổng số dư và bấm `+ Thêm ví mới` tạo ví mới (`Tiền mặt`/`Ngân hàng`/`Ví điện tử`).
  2. Bấm vào ví vừa tạo để mở **Chi tiết ví**, kiểm tra đầy đủ số dư hiện tại, ban đầu, thu/chi gắn ví, chuyển đến/đi.
  3. Bấm **Chỉnh sửa ví**, đổi tên/loại/icon/số dư ban đầu (xác nhận không thể sửa trực tiếp số dư hiện tại) -> Lưu; thử nhập tên trùng để kiểm tra thông báo 409.
  4. Thử **Đặt làm ví mặc định**, **Lưu trữ ví** (xác nhận dialog & bật `Hiện ví đã lưu trữ`), rồi **Khôi phục ví**.
  5. Quay lại tab **Trên thiết bị** xác nhận dữ liệu local nguyên vẹn; đăng xuất hoặc đổi tài khoản để kiểm tra cô lập phiên.

**Trạng thái:** `READY FOR REVIEW` — Dừng tại đây để chờ phản hồi và phê duyệt của bạn trước khi chuyển sang Giai đoạn 1.3.
