# Finance Android–Backend Integration Roadmap & Architecture Spec (MVP-05E0)

Tài liệu thiết kế kiến trúc **đề xuất** cho giai đoạn tích hợp Android (`app/`) với 8 module Backend Finance (`/api/v1/finance/**`) bắt đầu từ **`MVP-05E1`**. Trong khuôn khổ `MVP-05E0`, **chưa có bất kỳ file Kotlin nào được thêm/sửa trong `app/`**; tất cả các mẫu dưới đây là thiết kế mục tiêu bám sát pattern đã được kiểm chứng của [`RemoteTransactionRepository`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/RemoteTransactionRepository.kt), [`RemoteTransactionListViewModel`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionListViewModel.kt), [`RemoteTransactionCrudViewModel`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionCrudViewModel.kt), và [`SessionRefreshCoordinator`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/auth/SessionRefreshCoordinator.kt).

---

## 1. Thiết kế Retrofit APIs & DTOs đề xuất (Chưa triển khai)

Đặt tại package đề xuất `com.moneylens.app.data.remote.finance` và đăng ký lazy property trên [`ApiClient`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt) (giữ `retryOnConnectionFailure(false)` của `OkHttpClient`):

1. **`FinanceCategoryApi`** (`/api/v1/finance/categories`):
   - `GET`: `@Query("type") type: String?`, `@Query("includeArchived") includeArchived: Boolean = true` -> `Response<List<CategoryDto>>`
   - `POST`: `@Body CreateCategoryDto` -> `Response<CategoryDto>`
   - `PUT /{categoryId}`: `@Body UpdateCategoryDto` -> `Response<CategoryDto>`
   - `PATCH /{categoryId}/archive`: `@Body ArchiveRequestDto` -> `Response<CategoryDto>`
2. **`FinanceWalletApi`** (`/api/v1/finance/wallets`):
   - `GET`: `@Query("includeArchived") includeArchived: Boolean = true` -> `Response<List<WalletDto>>`
   - `GET /{walletId}` -> `Response<WalletDto>`
   - `POST` (`CreateWalletDto` với field `defaultWallet` và `clientUuid`) -> `Response<WalletDto>` (lưu ý `201 Created` hoặc `200 OK` nếu `Idempotency-Replayed: true`)
   - `PUT /{walletId}` (`UpdateWalletDto`) -> `Response<WalletDto>`
   - `PATCH /{walletId}/archive` (`ArchiveRequestDto`) -> `Response<WalletDto>`
   - `PATCH /{walletId}/default` -> `Response<WalletDto>`
   - `GET /balances`: `@Query("includeArchived") includeArchived: Boolean = true` -> `Response<WalletBalancesSummaryDto>`
   - `GET /{walletId}/balance` -> `Response<WalletBalanceDto>`
3. **`TransactionWalletApi`** (`/api/v1/finance/transactions/{transactionId}/wallet`):
   - `GET` -> `Response<TransactionWalletDto>`
   - `PUT` (`AssignTransactionWalletDto(walletId: Long)`) -> `Response<TransactionWalletDto>`
   - `DELETE` -> `Response<Unit>`
4. **`WalletTransferApi`** (`/api/v1/finance/wallet-transfers`):
   - `GET`: `@Query("walletId") walletId: Long? = null` -> `Response<List<WalletTransferDto>>`
   - `GET /{transferId}` -> `Response<WalletTransferDto>`
   - `POST` (`CreateWalletTransferDto` có `clientUuid` bắt buộc) -> `Response<WalletTransferDto>` (`201` hoặc `200` replay)
5. **`MonthlyBudgetApi`** (`/api/v1/finance/budgets`):
   - `GET`: `@Query("month") month: String? = null` -> `Response<List<MonthlyBudgetDto>>`
   - `GET /summary`: `@Query("month") month: String` -> `Response<MonthlyBudgetSummaryDto>`
   - `GET /{budgetId}` -> `Response<MonthlyBudgetDto>`
   - `POST` (`CreateMonthlyBudgetDto`) -> `Response<MonthlyBudgetDto>`
   - `PUT /{budgetId}` (`UpdateMonthlyBudgetDto`) -> `Response<MonthlyBudgetDto>`
   - `DELETE /{budgetId}` -> `Response<Unit>`
6. **`SavingsGoalApi`** (`/api/v1/finance/savings-goals`):
   - `GET`: `@Query("includeArchived")`, `@Query("archived")`, `@Query("status")` -> `Response<List<SavingsGoalDto>>`
   - `GET /{goalId}` -> `Response<SavingsGoalDto>`
   - `POST` (`CreateSavingsGoalDto` có `clientUuid`) -> `Response<SavingsGoalDto>` (`201` hoặc `200` replay)
   - `PUT /{goalId}` (`UpdateSavingsGoalDto`) -> `Response<SavingsGoalDto>`
   - `PATCH /{goalId}/archive` (`ArchiveRequestDto`) -> `Response<SavingsGoalDto>`
   - `GET /{goalId}/contributions` -> `Response<List<SavingsContributionDto>>`
   - `POST /{goalId}/contributions` (`CreateSavingsContributionDto` có `clientUuid`) -> `Response<SavingsContributionDto>` (`201` hoặc `200` replay)
   - `DELETE /{goalId}/contributions/{contributionId}` -> `Response<Unit>`

### Quy tắc Kotlin DTO Serialization (Gson)
- **Mọi field trong Response `*Dto` nên để nullable (`Long?`, `String?`, ...)** khi deserialize để Repository validate nghiêm ngặt rồi map sang domain model không nullable (giống [`TransactionDto`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/transaction/TransactionDto.kt)), trả `InvalidResponse` nếu server trả payload thiếu field bắt buộc.
- **Tiền tệ VND trong Request/Response:**
  - Request DTO dùng `Long` (Gson serialize thành JSON number nguyên, backend `BigDecimal` nhận trực tiếp với `scale == 0`). Android **phải validate trước ở client** `value in 0..999_999_999_999_999L` (hoặc `>= 1L` với transfer/budget/goal target/contribution), không bao giờ gửi số thực `Double`/`Float`.
  - Response DTO cho các tổng có thể bị `null` khi `calculationStatus != "AVAILABLE"` dùng `Long?` (ví dụ `currentBalance: Long?`, `spentAmount: Long?`, `totalSaved: Long?`).
- **Ngày giờ:** Giữ `String` trên wire DTO (`Instant` / `LocalDate` / `YearMonth`), parse ở Repository bằng `java.time` (`Instant.parse`, `LocalDate.parse`, `YearMonth.parse`) với `ResolverStyle.STRICT`, tránh Gson custom adapter toàn cục ảnh hưởng `LocalDateTime` của `TransactionDto`.

---

## 2. Cơ chế Repository dùng chung & An toàn phiên (`AuthSessionStore`)

Đề xuất tách helper dùng chung `AuthenticatedRemoteExecutor` (hoặc base helper) kế thừa chính xác logic `executeWithSingleRefresh` của [`RemoteTransactionRepository`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/RemoteTransactionRepository.kt):

1. **Khóa phiên (`boundSession` + `epoch` + `loginId`):**
   - Mọi thao tác đọc/ghi lấy `AuthSessionSnapshot` hiện tại tại thời điểm bắt đầu (ghi nhận `loginId` và `epoch`).
   - Nếu `isAccessExpired()`: gọi `DefaultSessionRefreshCoordinator.refresh(snapshot)` **1 lần duy nhất** (dưới `Mutex` + `NonCancellable`).
   - Nếu HTTP trả `401`: gọi `DefaultSessionRefreshCoordinator.refresh(usedSnapshot)` tối đa 1 lần rồi retry **1 lần duy nhất** nếu token vừa được xoay vòng cho đúng `loginId`.
   - Trước và sau mỗi `suspend` I/O call: kiểm tra `sessionProvider()?.sameLogin(boundSession) == true`. Nếu user vừa logout hoặc đổi tài khoản -> **hủy kết quả**, không phát `notifyMutation()` và trả `SessionChanged` / `AuthenticationRequired`.
2. **Không tự động retry `POST`/`PUT`/`DELETE` khi `IOException` (`NetworkError`):**
   - `OkHttpClient` giữ `retryOnConnectionFailure(false)`.
   - Khi tạo ví (`wallets`), chuyển tiền (`wallet-transfers`), tạo mục tiêu (`savings-goals`), hoặc đóng góp (`contributions`) gặp `IOException` hoặc `503`:
     - ViewModel giữ nguyên **cùng một `clientUuid`** gắn với `draft` đó trên màn hình form (tạo bằng `rememberSaveable { UUID.randomUUID().toString() }`), **chỉ** reset tạo `clientUuid` mới khi thành công hoặc người dùng mở form tạo mới hoàn toàn khác.
     - Nếu người dùng bấm *"Thử lại"* với cùng payload và cùng `clientUuid`, Backend sẽ replay idempotent (`200 OK`, `Idempotency-Replayed: true`) mà không tạo bản ghi trùng!
     - **Tuyệt đối không đổi payload rồi dùng lại `clientUuid` cũ** -> sẽ bị Backend trả `409 Conflict`.
3. **Khử trùng lặp giao dịch (`POST /api/transactions`):**
   - Trong khi `moneylens.transactions.idempotency-enabled=false` ở Backend: giữ nguyên cảnh báo `NetworkError(isCreate = true)` như [`RemoteTransactionCrudViewModel`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionCrudViewModel.kt#L240-L243) (không auto-retry `POST`). Khi flag `idempotency-enabled=true` được phê duyệt rollout sau này, Android bổ sung `@Header("Idempotency-Key")` chuẩn UUID v4 lowercase gắn theo vòng đời draft giao dịch.

---

## 3. State Management, Error Handling & Hủy Coroutine

### 3.1 Mô hình UI State chuẩn cho màn Finance
Mỗi màn hình/domain Finance áp dụng state machine tương tự `RemoteTransactionUiState` và `RemoteMutationUiState`:
- `Idle` | `Loading` | `Empty` | `Success(data, userEmail)`
- `AuthenticationRequired` (hiện prompt đăng nhập lại, xóa toàn bộ dữ liệu tài khoản cũ khỏi RAM ngay lập tức)
- `SessionChanged` (dọn cache RAM, reload lại cho session mới nếu đã đăng nhập)
- `Forbidden(message)` (`403` — ví dụ chỉnh sửa system category)
- `NotFound` (`404` — tài nguyên đã bị xóa hoặc không thuộc tài khoản)
- `Conflict(message)` (`409` — trùng tên, ví/mục tiêu đã archive, vượt số dư khi chuyển ví, trùng budget tháng/category, hoặc mismatch `clientUuid`)
- `ValidationError(message)` (`400` — parse thông điệp an toàn hoặc fallback thông báo tiếng Việt thân thiện)
- `NetworkError(isUncertainWrite: Boolean)` / `ServerError(statusCode: Int)` / `InvalidResponse`

### 3.2 Xử lý Degradation (`calculationStatus != AVAILABLE`)
- Khi `/wallets/balances` hoặc `/wallets/{id}/balance` trả `UNAVAILABLE_FRACTIONAL_AMOUNT` hoặc `UNAVAILABLE_OVERFLOW`:
  - Giữ hiển thị `"—"` cho số dư bị ảnh hưởng và hiển thị dòng chú thích rõ ràng (`calculationMessage` hoặc bản địa hóa tiếng Việt tương ứng), không crash và không ép ép kiểu số lẻ thành `0`.
- Tương tự cho `/budgets/summary`: khi `overallSpendingStatus` hoặc `calculationStatus` khác `AVAILABLE`, hiển thị `"—"` ở `spentAmount` / `usagePercent` và giữ thanh progress ở `0f`, giống [`BudgetScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/finance/BudgetScreen.kt#L68-L77).
- Đối với `/savings-goals`: nếu `calculationStatus == UNAVAILABLE_OVERFLOW`, dùng `progressRatio` (`BigDecimal.toFloat().coerceIn(0f, 1f)`) và hiển thị trạng thái `COMPLETED` hoặc cảnh báo overflow an toàn.

### 3.3 Quản lý Coroutine & Đồng bộ giữa các màn
- Mọi ViewModel Finance giữ `activeLoadJob?.cancel()` + `loadRequestToken` chống race condition khi user kéo refresh hoặc đổi tháng liên tục (`BudgetScreen` chọn tháng trước/sau).
- Khi `AuthSessionStore.currentUser` chuyển sang `null` (logout) hoặc đổi `loginId`: ViewModel hủy `activeLoadJob`, xóa toàn bộ `StateFlow` in-memory ngay lập tức.
- Dùng `FinanceMutationBus` (tương tự `RemoteTransactionRepository.globalMutationEvents`) phát tín hiệu làm mới liên module:
  - Tạo/sửa/xóa `Transaction` hoặc `PUT/DELETE .../wallet` -> làm mới cả `Transactions`, `WalletBalances`, `BudgetSummary`, và `Dashboard`.
  - Tạo `WalletTransfer` -> làm mới `WalletBalances` và lịch sử chuyển ví (`BudgetSummary` không đổi).
  - Thêm/xóa `SavingsContribution` -> làm mới `SavingsGoals` + chi tiết goal (không làm mới `WalletBalances` vì `walletId` chỉ là tracking metadata).

---

## 4. Chiến lược Offline / Local Mode (`FinanceStore` & `TransactionStore`)

- **Chế độ Dual-Mode tách biệt hoàn toàn:**
  - **Unauthenticated / Local Mode:** Tiếp tục đọc/ghi `TransactionStore` và `FinanceStore` (`SharedPreferences`) bình thường như hiện tại, không làm gián đoạn trải nghiệm offline hiện hữu của app.
  - **Authenticated / Remote Finance Mode:** Toàn bộ 8 màn/chức năng Finance & Transactions đọc/ghi trực tiếp qua Remote Repositories khi đã đăng nhập. Không fallback thầm lặng ghi vào `SharedPreferences` khi mất mạng (phải báo `NetworkError` để tránh lệch sổ cái giữa local và server).
  - **Cache read-only có kiểm soát (nếu cần sau `MVP-05E3`):** Không lưu JWT/dữ liệu tài chính nhạy cảm dạng plaintext dùng chung giữa nhiều tài khoản; nếu có snapshot offline sau này phải key theo `userId` và xóa khi logout.

---

## 5. Lộ trình triển khai theo từng Milestone (bắt đầu từ `MVP-05E1`)

| Milestone | Phạm vi chính | Dependencies / Gate tiên quyết |
| --- | --- | --- |
| **`MVP-05E1`** | **Remote Finance Core Networking + Categories & Wallets + Tx–Wallet Assignment:** Thêm `FinanceCategoryApi`, `FinanceWalletApi`, `TransactionWalletApi`, shared `AuthenticatedRemoteExecutor`, Repositories & ViewModels; tích hợp `CategoriesScreen`, `WalletsScreen` (kèm `wallets/balances`), và chọn ví trong `RemoteTransactionForm`. | Gate **MVP-05D4Q** (PASS), **MVP-05E0** Docs (Done), QA Server `8082` chạy `FINANCE_QA_ENVIRONMENT.md`. |
| **`MVP-05E2`** | **Remote Wallet Transfers & Monthly Budgets:** Thêm `WalletTransferApi`, `MonthlyBudgetApi`; tích hợp chuyển tiền ví (`clientUuid` ổn định), màn `BudgetScreen` theo tháng với `/budgets/summary`, xử lý `409 Conflict` & `calculationStatus`. | Hoàn thành `MVP-05E1`. |
| **`MVP-05E3`** | **Remote Savings Goals & Contributions + Dashboard/Analytics Unified:** Thêm `SavingsGoalApi`; tích hợp `SavingsGoalsScreens` + `SavingsContribution` (kèm metadata `walletId`), hợp nhất `HomeScreen` Dashboard & `AnalyticsScreen` khi đã đăng nhập. | Hoàn thành `MVP-05E1` & `MVP-05E2`. |
| **`MVP-05E4`** | **Opt-in Local-to-Remote Manual Import Tool & Transaction Idempotency Client:** Công cụ nhập thủ công dữ liệu từ `TransactionStore`/`FinanceStore` lên tài khoản đã đăng nhập (preview + xác nhận rõ ràng); bổ sung header `Idempotency-Key` đồng bộ với bật flag `moneylens.transactions.idempotency-enabled=true` (nếu được phê duyệt). | Phê duyệt schema migration production (`FINANCE_MIGRATION_READINESS.md`) + hoàn thành `MVP-05E3`. |
| **`MVP-05E5`** | **End-to-End Integration QA & Rollout Readiness:** Android Instrumentation UI tests trên `MoneyLens_QA_Device` đối với Backend QA `8082`, kiểm thử xoay vòng refresh token giữa chừng thao tác Finance, chuyển tài khoản, và đối chiếu migration `moneylens_db`. | Hoàn thành `MVP-05E1..E4`. |
