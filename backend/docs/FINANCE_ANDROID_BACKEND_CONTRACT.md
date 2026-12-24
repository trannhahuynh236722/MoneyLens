# Finance Android–Backend API Contract (MVP-05E0)

Tài liệu hợp đồng API chính thức giữa Android (`app/`) và Spring Boot Backend (`backend/`) cho toàn bộ 8 module Finance (`/api/v1/finance/**`), endpoint giao dịch (`/api/transactions`), và ngữ cảnh xác thực phiên (`/api/auth/**`) được xác minh từ mã nguồn sau cổng **MVP-05D4Q**.

> **Lưu ý về ví dụ JSON:** Các payload ví dụ trong tài liệu này là **ví dụ minh họa tổng hợp** tuân thủ đúng schema DTO của Backend; không phải log từ production.

---

## 1. Quy ước chung & Bảo mật HTTP

### 1.1 Xác thực & Phân quyền (Authentication & Ownership)
- Toàn bộ endpoint dưới `/api/v1/finance/**` và `/api/transactions/**` yêu cầu `Authorization: Bearer <accessToken>` hợp lệ ([`SecurityConfig`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/config/SecurityConfig.java)).
- JWT `sub` (subject) phải parse được thành số nguyên dương `long userId > 0`. Giá trị thiếu, âm hoặc không phải số trả `401 Unauthorized` ([`JwtConfig`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/config/JwtConfig.java), [`AuthenticatedUserResolver`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/category/AuthenticatedUserResolver.java)).
- Khi `SessionMode` bật (`moneylens.auth.session-qa-enabled=true`), JWT bắt buộc có `sid` hợp lệ và phiên chưa bị revoke/hết hạn, đồng thời `auth_version` khớp bảng `users` (`ACTIVE`).
- **Cross-account isolation:** Truy cập tài nguyên thuộc `user_id` khác luôn trả **`404 Not Found`** (không trả `403`, tránh rò rỉ sự tồn tại của ID thuộc tài khoản khác). Ngoại lệ duy nhất là sửa/lưu trữ danh mục hệ thống (`user_id IS NULL`) trả `403 Forbidden`.

### 1.2 Header phản hồi & Độ nghiêm ngặt Request
- **`Cache-Control: no-store`:**
  - Tất cả exception handler của `/api/v1/finance/**` đều gắn `Cache-Control: no-store`.
  - Các controller `/wallets/balances`, `/wallets/{walletId}/balance`, `/wallet-transfers`, `/budgets`, `/savings-goals`, `/savings-goals/{goalId}/contributions`, và `/api/auth/{login,google,refresh,logout,logout-all,password-reset/*}` gắn `Cache-Control: no-store` trên mọi response thành công.
  - Endpoint `GET/POST/PUT/PATCH` của `/categories`, `/wallets` (trừ `/balances` và `/{walletId}/balance`), `/transactions/{txId}/wallet` và `/api/transactions` (khi `idempotency-enabled=false`) trả status bình thường (Android vẫn không được cache HTTP disk/OkHttp cache cho dữ liệu tài chính).
- **Chặn field lạ (`@JsonAnySetter`):** Tất cả Request DTO của 8 module Finance và `CreateTransactionRequest`/`UpdateTransactionRequest` từ chối mọi JSON field không khai báo và ném `IllegalArgumentException`, được `@RestControllerAdvice` chuyển thành `400 Bad Request`.
- **Không dùng body cho GET/DELETE:** Android Retrofit không gửi body ở `GET`/`DELETE`.

### 1.3 Format Error Envelope thống nhất
Mọi lỗi thuộc 6 `@RestControllerAdvice` của Finance ([`CategoryExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/category/CategoryExceptionHandler.java), [`WalletExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/WalletExceptionHandler.java), [`TransactionWalletExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/assignment/TransactionWalletExceptionHandler.java), [`WalletTransferExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/transfer/WalletTransferExceptionHandler.java), [`MonthlyBudgetExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/budget/MonthlyBudgetExceptionHandler.java), [`SavingsGoalExceptionHandler`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/savings/SavingsGoalExceptionHandler.java)) trả cấu trúc đã làm sạch (không stacktrace, không SQL, không input người dùng):

```json
{
  "timestamp": "2026-11-29T12:00:00.123456Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Invalid wallet request",
  "path": "/api/v1/finance/wallets"
}
```
> *Ngoại lệ:* `POST /api/transactions` khi `moneylens.transactions.idempotency-enabled=true` phát sinh `IdempotencyFailure` qua [`IdempotencyAdvice`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/transaction/IdempotencyAdvice.java) trả JSON `{"code": "<ERROR_CODE>"}` kèm `Cache-Control: no-store`.

### 1.4 Kiểu Tiền tệ (VND) & Ngày giờ
| Miền | Kiểu Request (JSON) | Kiểu Response (JSON) | Ràng buộc & Precision |
| --- | --- | --- | --- |
| Finance (`wallets`, `transfers`, `budgets`, `savings-*`) | `BigDecimal` (JSON number) | `long` / `Long` (JSON integer) | Số nguyên VND (`scale <= 0` sau `stripTrailingZeros()`). Từ chối số thập phân (`400`). Giới hạn trên: `999_999_999_999_999L`. Min = `0` (`openingBalance`, `initialAmount`) hoặc `1` (transfer, budget limit, goal target, contribution). |
| Transactions (`/api/transactions`) | `BigDecimal` (JSON number) | `BigDecimal` (JSON number) | `DECIMAL(15,2)`: `> 0`, tối đa `9999999999999.99`, tối đa 2 chữ số thập phân. **Lưu ý:** Nếu DB có giao dịch lẻ thập phân (ví dụ `100.50`), Wallet Balance & Budget Summary vẫn an toàn trả `calculationStatus = "UNAVAILABLE_FRACTIONAL_AMOUNT"` và các trường tổng `null`. |
| Ngày giờ | `Instant` / `LocalDate` / `LocalDateTime` / `YearMonth` | ISO-8601 String | - `createdAt`, `updatedAt`, `assignedAt`: UTC `Instant` (`2026-11-29T12:00:00Z`).<br>- `targetDate`, `date`, `periodStart`, `periodEndExclusive`: `LocalDate` (`uuuu-MM-dd`).<br>- `month`: `YearMonth` (`^[1-9][0-9]{3}-(0[1-9]|1[0-2])$`).<br>- `transactionDate`: Wall-clock `LocalDateTime` (`uuuu-MM-dd'T'HH:mm:ss`, không có offset/timezone, `nano == 0`). |

---

## 2. Module 1 — Categories (`/api/v1/finance/categories`)

Controller: [`CategoryController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/category/CategoryController.java) | Service: [`CategoryService`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/category/CategoryService.java)

| Method & Route | Query / Path | Request DTO | Response DTO | Status |
| --- | --- | --- | --- | --- |
| `GET /api/v1/finance/categories` | `type` (optional: `INCOME`\|`EXPENSE`), `includeArchived` (boolean, default `true`) | — | `List<CategoryResponse>` | `200`, `400`, `401` |
| `POST /api/v1/finance/categories` | — | `CreateCategoryRequest` | `CategoryResponse` | `201`, `400`, `401`, `409` |
| `PUT /api/v1/finance/categories/{categoryId}` | `categoryId` (`long`) | `UpdateCategoryRequest` | `CategoryResponse` | `200`, `400`, `401`, `403`, `404`, `409` |
| `PATCH /api/v1/finance/categories/{categoryId}/archive` | `categoryId` (`long`) | `ArchiveCategoryRequest` | `CategoryResponse` | `200`, `400`, `401`, `403`, `404`, `409` |

### DTOs & Validation Rules
- **`CreateCategoryRequest` / `UpdateCategoryRequest`:**
  - `type`: `@NotNull`, `INCOME|EXPENSE`
  - `name`: `@NotBlank @Size(max = 80)` (cấm trùng `(user_id, name, type)` không phân biệt hoa/thường -> `409`)
  - `iconKey`: `@Size(max = 80)` (nullable)
  - `colorHex`: `@Pattern("^#[0-9A-Fa-f]{6}$")` (nullable; service normalize uppercase `#RRGGBB`)
  - `defaultCategory`: `Boolean` (nullable; chỉ hợp lệ cho `EXPENSE`, `INCOME` trả `400`)
- **`ArchiveCategoryRequest`:** `archived: Boolean` (`@NotNull`).
- **`CategoryResponse`:**
  ```json
  {
    "categoryId": 21,
    "ownership": "USER",
    "systemCategory": false,
    "name": "Ăn vặt",
    "type": "EXPENSE",
    "iconKey": "food",
    "colorHex": "#FFE9CF",
    "defaultCategory": false,
    "active": true,
    "archived": false
  }
  ```
- **Ràng buộc nghiệp vụ:**
  - Không thể sửa/archive System Category (`ownership="SYSTEM"`, `user_id IS NULL`) -> **`403 Forbidden`**.
  - Không thể đổi `name` hoặc `type` nếu đã có giao dịch (`deleted_at IS NULL`) tham chiếu `category_id` -> **`409 Conflict`**.
  - Không thể archive danh mục cuối cùng đang active của cùng `type` (khi giữ invariant có ít nhất 1 active category) -> **`409 Conflict`**.
  - Khi un-default hoặc archive category đang là mặc định, Backend tự động chọn fallback sang EXPENSE category active khác của user nếu có.

---

## 3. Module 2 — Wallets (`/api/v1/finance/wallets`)

Controller: [`WalletController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/WalletController.java) | Service: [`WalletService`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/WalletService.java)

| Method & Route | Query / Path | Request DTO | Response DTO | Status |
| --- | --- | --- | --- | --- |
| `GET /api/v1/finance/wallets` | `includeArchived` (boolean, default `true`) | — | `List<WalletResponse>` | `200`, `401` |
| `GET /api/v1/finance/wallets/{walletId}` | `walletId` (`long`) | — | `WalletResponse` | `200`, `401`, `404` |
| `POST /api/v1/finance/wallets` | — | `CreateWalletRequest` | `WalletResponse` + header `Idempotency-Replayed: true\|false` | `201` (mới) / `200` (replay), `400`, `401`, `409` |
| `PUT /api/v1/finance/wallets/{walletId}` | `walletId` (`long`) | `UpdateWalletRequest` | `WalletResponse` | `200`, `400`, `401`, `404`, `409` |
| `PATCH /api/v1/finance/wallets/{walletId}/archive` | `walletId` (`long`) | `ArchiveWalletRequest` | `WalletResponse` | `200`, `400`, `401`, `404` |
| `PATCH /api/v1/finance/wallets/{walletId}/default` | `walletId` (`long`) | — (empty body) | `WalletResponse` | `200`, `401`, `404`, `409` |

### DTOs & Idempotency
- **`CreateWalletRequest`:** `name` (`1..50`, `@NotBlank`), `kind` (`CASH|BANK|EWALLET`), `openingBalance` (`BigDecimal`, integer `0..999_999_999_999_999`), `iconKey` (`<=80`, mặc định `"wallet"`), `defaultWallet` (`Boolean`, chú ý tên field là `defaultWallet`, **không** phải `makeDefault`), `clientUuid` (`@Size(max=64)`, optional nhưng Android nên luôn gửi canonical UUID v4 lowercase).
- **Idempotency theo `clientUuid`:** Nếu `clientUuid` đã tồn tại cho `user_id` và payload `(name, kind, openingBalance, iconKey)` khớp -> trả `200 OK` + header `Idempotency-Replayed: true`. Nếu cùng `clientUuid` nhưng khác payload -> `409 Conflict`.
- **Ví lưu trữ:** Ví đã archived (`active=false, archived=true`) không thể đặt làm mặc định (`PATCH /default` trả `409`). Khi archive ví mặc định, `defaultWallet` tự bỏ (`false`).
- **`WalletResponse`:**
  `walletId`, `clientUuid`, `name`, `kind`, `openingBalance`, `iconKey`, `defaultWallet`, `active`, `archived`, `createdAt`, `updatedAt`.

---

## 4. Module 3 — Transaction–Wallet Assignment (`/api/v1/finance/transactions/{transactionId}/wallet`)

Controller: [`TransactionWalletController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/assignment/TransactionWalletController.java)

| Method & Route | Request DTO | Response DTO | Status |
| --- | --- | --- | --- |
| `GET /api/v1/finance/transactions/{transactionId}/wallet` | — | `TransactionWalletResponse` | `200`, `401`, `404` |
| `PUT /api/v1/finance/transactions/{transactionId}/wallet` | `AssignTransactionWalletRequest` (`{"walletId": 10}`) | `TransactionWalletResponse` | `200`, `400`, `401`, `404`, `409` |
| `DELETE /api/v1/finance/transactions/{transactionId}/wallet` | — | `204 No Content` (empty body) | `204`, `401`, `404` |

### Đặc tả hành vi
- `GET` trả `200` cả khi giao dịch chưa gắn ví (`assigned: false`, `walletId: null`, `walletName: null`, ..., `assignedAt: null`, `updatedAt: null`). Nếu `transactionId` không tồn tại / đã soft-delete (`deleted_at IS NOT NULL`) / thuộc user khác -> `404`.
- `PUT` gán hoặc đổi ví (`0..1` ví/giao dịch). Nếu ví đích không thuộc user -> `404`. Nếu ví đích đã bị archived (khác với ví hiện đang gán của giao dịch đó) -> `409 Conflict`. Cho phép giữ nguyên hoặc idempotent re-PUT cùng ví đang gán (kể cả khi ví đã archived sau khi gán trước đó).
- `DELETE` bỏ gắn ví (`204 No Content`); an toàn nếu giao dịch hiện chưa gắn ví (vẫn trả `204` miễn transaction tồn tại và thuộc user).

---

## 5. Module 4 — Wallet Balances (`/api/v1/finance/wallets/balances`)

Controller: [`WalletBalanceController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/balance/WalletBalanceController.java) (tất cả trả `Cache-Control: no-store`).

| Method & Route | Query / Path | Response DTO | Status |
| --- | --- | --- | --- |
| `GET /api/v1/finance/wallets/balances` | `includeArchived` (boolean, default `true`) | `WalletBalancesSummaryResponse` | `200`, `401` |
| `GET /api/v1/finance/wallets/{walletId}/balance` | `walletId` (`long`) | `WalletBalanceResponse` | `200`, `401`, `404` |

### Công thức & Trạng thái tính toán (`WalletBalanceCalculationStatus`)
- Công thức chuẩn:
  `currentBalance = openingBalance + totalAssignedIncome - totalAssignedExpense + totalIncomingTransfers - totalOutgoingTransfers`
  (chỉ tính `transactions` có `deleted_at IS NULL`). Số dư hiện tại có thể âm nếu chi tiêu > số dư ban đầu + thu + chuyển đến.
- Enum `calculationStatus`:
  - `AVAILABLE`: Đủ điều kiện tính chính xác bằng số nguyên VND `Long`.
  - `UNAVAILABLE_FRACTIONAL_AMOUNT`: Giao dịch gắn vào ví có số lẻ thập phân (`amount <> TRUNCATE(amount, 0)`). Các trường tổng chuyển về `null`, `calculationMessage` có mô tả an toàn.
  - `UNAVAILABLE_OVERFLOW`: Tổng vượt giới hạn `Long`. Các trường tổng liên quan chuyển về `null`.
- Trên `WalletBalancesSummaryResponse`: `unavailableWalletCount` đếm số ví có trạng thái khác `AVAILABLE`; nếu `> 0`, các tổng toàn cục (`totalOpeningBalance`, `totalAssignedIncome`, `totalAssignedExpense`, `totalCurrentBalance`) bị hạ cấp an toàn về `null`.

---

## 6. Module 5 — Wallet Transfers (`/api/v1/finance/wallet-transfers`)

Controller: [`WalletTransferController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/wallet/transfer/WalletTransferController.java) (tất cả trả `Cache-Control: no-store`).

| Method & Route | Query / Path | Request DTO | Response DTO | Status |
| --- | --- | --- | --- | --- |
| `GET /api/v1/finance/wallet-transfers` | `walletId` (optional `Long`) | — | `List<WalletTransferResponse>` | `200`, `400`, `401`, `404` |
| `GET /api/v1/finance/wallet-transfers/{transferId}` | `transferId` (`long`) | — | `WalletTransferResponse` | `200`, `401`, `404` |
| `POST /api/v1/finance/wallet-transfers` | — | `CreateWalletTransferRequest` | `WalletTransferResponse` + `Idempotency-Replayed: true\|false` | `201` / `200`, `400`, `401`, `404`, `409` |

### Ràng buộc & Idempotency
- **`CreateWalletTransferRequest`:**
  - `fromWalletId` (`@NotNull`), `toWalletId` (`@NotNull`) — phải khác nhau (`400`), cùng thuộc user (`404`), và cả hai phải active/chưa archived (`409`).
  - `amount`: số nguyên VND `1..999_999_999_999_999` (`400` nếu <=0 hoặc lẻ).
  - `clientUuid`: **`@NotBlank`** (`<=64`, bắt buộc canonical UUID).
  - `note`: `@Size(max = 500)` (nullable).
- **Kiểm tra số dư nguồn & Chống double-submit:** Lock ví theo thứ tự tăng dần ID (`deadlock-free`), tính `sourceBalance.currentBalance >= amount`; nếu không đủ -> **`409 Conflict`**; nếu nguồn/đích có fractional amount hoặc overflow -> **`409 Conflict`**.
- **Idempotency:** Hash SHA-256 (`request_hash`) theo `(fromWalletId, toWalletId, amount, normalizedNote)`. Replay cùng `clientUuid` + cùng hash trả `200 OK` + `Idempotency-Replayed: true`; khác payload trả `409 Conflict`.
- **Bất biến:** Chuyển tiền là bất biến (hiện không có `PUT` hay `DELETE`), và **không** tạo bản ghi `transactions`.

---

## 7. Module 6 — Monthly Budgets (`/api/v1/finance/budgets`)

Controller: [`MonthlyBudgetController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/budget/MonthlyBudgetController.java) (tất cả trả `Cache-Control: no-store`).

| Method & Route | Query / Path | Request DTO | Response DTO | Status |
| --- | --- | --- | --- | --- |
| `GET /api/v1/finance/budgets` | `month` (optional `YYYY-MM`) | — | `List<MonthlyBudgetResponse>` | `200`, `400`, `401` |
| `GET /api/v1/finance/budgets/summary` | `month` (**required** `YYYY-MM`) | — | `MonthlyBudgetSummaryResponse` | `200`, `400`, `401` |
| `GET /api/v1/finance/budgets/{budgetId}` | `budgetId` (`long`) | — | `MonthlyBudgetResponse` | `200`, `401`, `404` |
| `POST /api/v1/finance/budgets` | — | `CreateMonthlyBudgetRequest` | `MonthlyBudgetResponse` | `201`, `400`, `401`, `404`, `409` |
| `PUT /api/v1/finance/budgets/{budgetId}` | `budgetId` (`long`) | `UpdateMonthlyBudgetRequest` | `MonthlyBudgetResponse` | `200`, `400`, `401`, `404` |
| `DELETE /api/v1/finance/budgets/{budgetId}` | `budgetId` (`long`) | — | `204 No Content` | `204`, `401`, `404` |

### Chi tiết DTO & Summary
- `CreateMonthlyBudgetRequest`: `month` (`YYYY-MM`), `categoryId` (`null` -> scope `"OVERALL"`; khác `null` -> scope `"CATEGORY"`, category phải tồn tại/visible với user -> `404`, là `EXPENSE` -> `400`, và đang active khi tạo mới -> `409`), `limitAmount` (`1..999_999_999_999_999`), `note` (`@Size(max=500)`). Trùng `(user, month, scope)` -> `409`.
- `UpdateMonthlyBudgetRequest`: chỉ sửa `limitAmount` và `note` (không đổi `month` hay `categoryId`).
- **`MonthlyBudgetSummaryResponse`:**
  - `periodStart`: ngày 1 của tháng (`2026-11-01`), `periodEndExclusive`: ngày 1 tháng sau (`2026-12-01`).
  - Chỉ tính các giao dịch `EXPENSE` có `deleted_at IS NULL` trong `[periodStart, periodEndExclusive)`. **Chuyển ví không nằm trong chi tiêu.**
  - `overallSpendingStatus` (`BudgetCalculationStatus`): `AVAILABLE | UNAVAILABLE_FRACTIONAL_AMOUNT | UNAVAILABLE_OVERFLOW`.
  - `overallBudget` (`OverallBudgetSummaryResponse?`, null nếu chưa thiết lập ngân sách tổng).
  - `categoryBudgets` (`List<CategoryBudgetSummaryResponse>`): chứa `spentAmount`, `remainingAmount`, `overspentAmount`, `usagePercent` (làm tròn xuống `Long`), `exactUsagePercent` (`BigDecimal` 2 chữ số), `nearLimit` (`spent * 10 >= limit * 8`, tức `>= 80%`), `overspent` (`spent > limit`), `calculationStatus`, `calculationMessage`.

---

## 8. Module 7 — Savings Goals (`/api/v1/finance/savings-goals`)

Controller: [`SavingsGoalController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/savings/SavingsGoalController.java) (tất cả trả `Cache-Control: no-store`).

| Method & Route | Query / Path | Request DTO | Response DTO | Status |
| --- | --- | --- | --- | --- |
| `GET /api/v1/finance/savings-goals` | `includeArchived` (default `false`), `archived` (optional `Boolean`), `status` (optional `IN_PROGRESS\|COMPLETED\|ARCHIVED`) | — | `List<SavingsGoalResponse>` | `200`, `400`, `401` |
| `GET /api/v1/finance/savings-goals/{goalId}` | `goalId` (`long`) | — | `SavingsGoalResponse` | `200`, `401`, `404` |
| `POST /api/v1/finance/savings-goals` | — | `CreateSavingsGoalRequest` | `SavingsGoalResponse` + `Idempotency-Replayed: true\|false` | `201` / `200`, `400`, `401`, `409` |
| `PUT /api/v1/finance/savings-goals/{goalId}` | `goalId` (`long`) | `UpdateSavingsGoalRequest` | `SavingsGoalResponse` | `200`, `400`, `401`, `404` |
| `PATCH /api/v1/finance/savings-goals/{goalId}/archive` | `goalId` (`long`) | `ArchiveSavingsGoalRequest` (`{"archived": true\|false}`) | `SavingsGoalResponse` | `200`, `400`, `401`, `404` |

### Quy tắc & Response
- **Không có `DELETE /savings-goals/{goalId}`:** Hệ thống dùng `PATCH /archive` thay thế xóa vật lý để bảo toàn lịch sử đóng góp.
- `CreateSavingsGoalRequest` & `UpdateSavingsGoalRequest`:
  - `name` (`1..50`), `targetAmount` (`1..999_999_999_999_999`), `initialAmount` (`0..999_999_999_999_999`, default `0` khi null lúc tạo; lúc `PUT` nếu `initialAmount` null sẽ giữ giá trị cũ), `targetDate` (`uuuu-MM-dd` strict), `iconKey` (`^[a-zA-Z0-9_-]{1,80}$`, default `"target"`), `color` (`0..6`, default `0`), `note` (`<=500`), `clientUuid` (`@Size(max=64)` trên `Create`, canonical UUID).
- **`SavingsGoalResponse`:**
  - Tự động tính `contributionsAmount`, `totalSaved = initialAmount + contributionsAmount`, `remainingAmount = max(0, targetAmount - totalSaved)`.
  - `progress` (`0.00..100.00` %), `progressRatio` (`0.0000..1.0000` để Android truyền trực tiếp vào `LinearProgressIndicator`).
  - `status`: `ARCHIVED` (nếu `!active`), `COMPLETED` (nếu `totalSaved >= targetAmount` hoặc overflow), ngược lại `IN_PROGRESS`.
  - `color` (`0..6`) và `colorHex` ánh xạ đúng bảng 7 màu Android (`#FFE9CF`, `#E3F1FF`, `#FBE2EC`, `#EEE6FF`, `#E3F3ED`, `#FFE9D5`, `#E7E6F0`).
  - `calculationStatus`: `AVAILABLE | UNAVAILABLE_OVERFLOW`.

---

## 9. Module 8 — Savings Contributions (`/api/v1/finance/savings-goals/{goalId}/contributions`)

Controller: [`SavingsContributionController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/savings/SavingsContributionController.java) (tất cả trả `Cache-Control: no-store`).

| Method & Route | Request DTO | Response DTO | Status |
| --- | --- | --- | --- |
| `GET /api/v1/finance/savings-goals/{goalId}/contributions` | — | `List<SavingsContributionResponse>` | `200`, `401`, `404` |
| `GET /api/v1/finance/savings-goals/{goalId}/contributions/{contributionId}` | — | `SavingsContributionResponse` | `200`, `401`, `404` |
| `POST /api/v1/finance/savings-goals/{goalId}/contributions` | `CreateSavingsContributionRequest` | `SavingsContributionResponse` + `Idempotency-Replayed: true\|false` | `201` / `200`, `400`, `401`, `404`, `409` |
| `DELETE /api/v1/finance/savings-goals/{goalId}/contributions/{contributionId}` | — | `204 No Content` | `204`, `401`, `404` |

### Quy tắc quan trọng
- **`walletId` chỉ là metadata theo dõi:** Khi gửi `walletId != null`, Backend kiểm tra ví thuộc user và đang active (`404` nếu không thuộc user, `409` nếu ví đã archived) rồi lưu vào `savings_contributions.wallet_id`. **Tuyệt đối không trừ số dư ví và không tạo giao dịch/transfer.**
- Không thể thêm đóng góp vào goal đã archived (`409 Conflict`).
- **`CreateSavingsContributionRequest`:** `amount` (`1..MAX`), `date` (`uuuu-MM-dd`), `note` (`<=500`), `clientUuid` (`@Size(max=36)`, canonical UUID), `walletId` (`Long?`).
- `DELETE` là **soft-delete** (`deleted_at = NOW()`). Gửi lại `POST` với `clientUuid` của một đóng góp đã bị soft-delete trả **`409 Conflict`** (không hồi sinh).

---

## 10. Transactions API (`/api/transactions`) & Idempotency

Controller: [`TransactionController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/transaction/TransactionController.java) | Android client hiện hữu: [`TransactionApi`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/transaction/TransactionApi.kt)

| Method & Route | Request DTO | Response DTO | Status |
| --- | --- | --- | --- |
| `GET /api/transactions` | — | `List<TransactionResponse>` | `200`, `401` |
| `GET /api/transactions/{id}` | — | `TransactionResponse` | `200`, `401`, `404` |
| `POST /api/transactions` | `CreateTransactionRequest` (+ optional header `Idempotency-Key` nếu flag ON) | `TransactionResponse` | `201`, `400`, `401`, `403`, `404`, `409` (khi idempotency ON) |
| `PUT /api/transactions/{id}` | `UpdateTransactionRequest` | `TransactionResponse` | `200`, `400`, `401`, `403`, `404` |
| `DELETE /api/transactions/{id}` | — | `204 No Content` | `204`, `401`, `404` |

- **Lưu ý quan trọng:**
  - Chỉ giao dịch `sourceType = "MANUAL"` mới sửa được bằng `PUT` (`400` nếu khác `MANUAL`).
  - `categoryId`: khi tạo/sửa với `categoryId != null`, category phải tồn tại/visible (`404`), đang active (`403 Forbidden: "Category is inactive"`), và khớp `transactionType` (`400`).
  - `moneylens.transactions.idempotency-enabled` mặc định là **`false`**. Khi `true`, `POST /api/transactions` bắt buộc đúng 1 header `Idempotency-Key` chuẩn UUID v4 lowercase (`400 INVALID_IDEMPOTENCY_KEY`), trả `201` kèm `Idempotency-Replayed: true|false` và `Cache-Control: no-store`. Android hiện tại (`TransactionApi.kt`) **chưa** gửi `Idempotency-Key`.

---

## 11. Hợp đồng Auth liên quan (`/api/auth`)

Controller: [`AuthController`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/auth/AuthController.java) | Android: [`AuthApi`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/auth/AuthApi.kt), [`SessionRefreshCoordinator`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/auth/SessionRefreshCoordinator.kt)

- `POST /api/auth/login` -> `LoginResponse(userId, fullName, email, accessToken, tokenType="Bearer", expiresIn, refreshToken?, refreshExpiresIn?)` + `Cache-Control: no-store`. (`refreshToken` có mặt khi `SessionMode` bật).
- `POST /api/auth/refresh` -> `RefreshResponse(accessToken, refreshToken, tokenType="Bearer", expiresIn, refreshExpiresIn)` + `Cache-Control: no-store`. **Xoay vòng refresh token một lần (single-flight rotation); không bao giờ tự retry `POST /api/auth/refresh` khi mất mạng để tránh kích hoạt thu hồi toàn bộ phiên do phát hiện dùng lại token.**
- `POST /api/auth/logout` (`{"refreshToken": "..."}`) -> `204 No Content` + `Cache-Control: no-store`.
- `POST /api/auth/logout-all` (yêu cầu Bearer JWT) -> `204 No Content` + `Cache-Control: no-store` (tăng `auth_version` làm vô hiệu toàn bộ JWT & session của user).
