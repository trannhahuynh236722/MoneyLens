# MONEYLENS — SS-05B GATE 0: FULL REPOSITORY AUDIT & IMPLEMENTATION PLAN
**Advanced Price Memory, Relational Transaction Items & Buddy Financial Intelligence**

**Project:** MoneyLens (`D:\doan2`)  
**Previous Milestone:** SS-05A — Smart Basket, Smart Receipt & Detector V2  
**Gate:** Gate 0 (Read-Only Audit + Implementation Plan)  
**Date:** 2026-12-09  

---

## 0. Preflight & Safety Verification Summary

| Check | Result | Evidence |
|---|---|---|
| Workspace & Git State | **VERIFIED** | Branch `main`, HEAD `6fa0c67`. Extensive uncommitted/untracked SS-01..SS-05A & Finance V2 work present in working tree; all user modifications preserved untouched. |
| SS-05 / SS-05A Model Artifacts | **VERIFIED** | `app/src/main/assets/` contains `mobilenet_v3_small.tflite`, `moneylens_product_detector_v1.tflite`, `moneylens_product_detector_v2.tflite`, `moneylens_product_encoder_v1.tflite`; `ml/models/` & `ml/evaluation/ss05a_detector_v1_vs_v2.json` intact. |
| Production vs QA Isolation | **VERIFIED** | Production `application.properties` targets `127.0.0.1:3306/moneylens_db` (`server.port=8081`, `spring.sql.init.mode=never`, all SmartSnap flags `false`). Isolated QA uses `QaMariaDbSupport` (`mariadb:10.4.32` Testcontainers, blocks port `3306`, schema `^moneylens_(qa|ddl)_[0-9a-f]{32}$`) + `QaFinanceServerRunner` (port `8082`). |
| Existing Migration Proposals | **VERIFIED** | `backend/docs/migrations/` holds 7 Finance proposals + Auth/SmartSnap proposals + `PROPOSAL_SS05A_transaction_items.sql` (unexecuted). |
| Gate 0 Constraints | **VERIFIED** | Zero source edits, zero migrations executed, zero live DB connections, zero Gemini calls, zero test suite runs. |

---

## 1. Current Architecture

MoneyLens operates a dual-mode (Offline Local Store + Authenticated Remote Backend) architecture:

- **Android (`app/src/main/java/com/moneylens/app/`):**
  - **Local Finance & Transactions:** `TransactionStore` (SharedPreferences `"transactions"`, `items` JSON array) and `FinanceStore` (SharedPreferences `"moneylens_finance"`, `document_v1` JSON with wallets, categories, assignments, transfers, budgets, savings goals). `ReceiptSaveRepository` persists local receipt/product transactions and assigns wallets atomically under a mutex.
  - **Remote Finance & Auth:** `RemoteTransactionRepository`, `TransactionApi` (`/api/transactions`), `SmartSnapScanApi` (`/api/v1/smart-snap/confirm-scan-transaction`), `SmartSnapConfirmRepository` (with `PendingConfirmationStore` durable idempotency + `TransactionMediaRepository`).
  - **On-Device Smart Snap & ML:** `QuickScanEngine`, `SmartProductFocus`, `LiteRtProductObjectDetector` (V1/V2), `LiteRtProductImageEmbedder`, `ProductScanParser`, `ReceiptScanParser`, `SmartBasketEngine`, `SmartReceiptEngine`, `HybridRecognitionEngine`, `SmartResultFusion`.
  - **Personal Memory:** `ProductMemoryRepository` (`filesDir/smart_snap/product_memory_v1.json`, excluded from cloud backup), `ProductVisualMemoryRepository`, `PriceIntelligenceEngine`, `ScopedPurchaseHistoryLookup`.
  - **UI & Navigation:** Jetpack Compose with `MoneyLensNavHost`, `MoneyLensBottomBar`, `AppearanceSettings` (SharedPreferences `"moneylens_appearance"`), `BuddyStatusCard` (inline card in `ReceiptReviewScreen` / `AiConfirmationScreen`).
- **Backend (`backend/src/main/java/com/moneylens/backend/`):**
  - Spring Boot 4.1.2 + Java 21 + `JdbcTemplate` (no JPA/Hibernate) + MariaDB 10.4.32.
  - Strict DTO validation: `CreateTransactionRequest` and `ConfirmScanTransactionRequest` both use `@JsonAnySetter` to reject any unknown fields.
  - Locking discipline: `users(user_id)` lock root (`FOR UPDATE` or `LOCK IN SHARE MODE`) before `wallets`, `categories`, `snaps`, `transactions`, `smart_snap_transaction_links`, `transaction_wallet_assignments`, `smart_snap_scan_confirm_idempotency`.

---

## 2. Existing Implementation Inventory

| Component | Path / Symbol | Status | Notes |
|---|---|---|---|
| **Task A — Transaction Items** | | | |
| Smart Basket Engine | `data/smartsnap/SmartBasketEngine.kt` | **VERIFIED** | Produces `BasketDraft` with `List<BasketItemDraft>`, `null` unknown prices, `formatSummaryNote()`. |
| Smart Receipt Engine | `data/smartsnap/SmartReceiptEngine.kt` | **VERIFIED** | Produces `SmartReceiptResult` with `List<ReceiptLineItem>`, VAT modes, discounts, reconciliation. |
| Backend Transaction Core | `TransactionController`, `TransactionService`, `TransactionRepository` | **VERIFIED** | Single-row CRUD on `transactions`; `CreateTransactionRequest` rejects unknown fields. |
| Scan Confirm Endpoint | `SmartSnapScanTransactionController`, `SmartSnapScanTransactionService` | **VERIFIED** | Single-row insert into `transactions` + `smart_snap_transaction_links`; `ConfirmScanTransactionRequest` rejects item arrays. |
| `transaction_items` Table & Proposal | `backend/docs/migrations/PROPOSAL_SS05A_transaction_items.sql` | **PARTIALLY IMPLEMENTED** | Draft DDL exists, **but** has schema defects (`REFERENCES transactions(id)` instead of `transactions(transaction_id)`, missing `user_id` ownership, `INT` quantity instead of nullable/decimal). |
| Android `TransactionStore` Items | `data/TransactionStore.kt`, `TransactionUi` | **NOT IMPLEMENTED** | Only flat `TransactionUi` with `note`; no structured `items` list or subtotal/discount/VAT metadata. |
| Transaction Detail Itemized View | `ui/screens/transaction/detail/TransactionDetailScreen.kt` | **NOT IMPLEMENTED** | Displays single transaction header, receipt image, and plain `note` text only. |
| **Task B — Advanced Price Memory** | | | |
| Product Memory Store | `data/smartsnap/ProductMemoryRepository.kt` | **VERIFIED** | Account-isolated JSON store (`product_memory_v1.json`), barcode/identity/token matching, size/variant conflict detection, `learnConfirmedPurchase`, `updateEntry`, `deleteEntry`. |
| Visual Memory & Embedder | `data/smartsnap/ProductVisualMemory.kt` | **VERIFIED** | `LiteRtProductImageEmbedder` + `VisualSimilarityMatcher` (L2-normalized cosine similarity). |
| Price Intelligence Engine | `data/smartsnap/PriceIntelligenceEngine.kt` | **VERIFIED** | Rules A–E, `comparePackageSizes`, `resolveForHybridProduct`, `buildMemoryComparisonNote`, `mergePreservingUserEdits`. |
| Purchase History Lookup | `ScopedPurchaseHistoryLookup`, `HistoricalPurchaseRecord` | **VERIFIED** | In-memory `accountKey`-scoped fallback matcher. |
| Product Scan Parser | `data/smartsnap/ProductScanParser.kt` | **VERIFIED** | Extracts brand, variant, `ParsedPackageSize` (`VOLUME`, `WEIGHT`, `COUNT`), visible unit prices. |
| Per-Observation Price History | `ProductMemoryEntry` | **NOT IMPLEMENTED** | Only stores scalar `lastConfirmedPrice`, `averageConfirmedPrice`, `priceObservationCount`; no individual observation timeline (date, merchant, source, txId) or per-observation correction/deletion. |
| Unit-Price Normalization | `PriceIntelligenceEngine`, `ProductScanParser` | **PARTIALLY IMPLEMENTED** | Normalizes base quantity (`ml`/`g`/`count`), but `comparePackageSizes` only checks ±10% exact size match; does not compute comparable unit price (`VND/L`, `VND/kg`, `VND/100ml`) across `180ml` vs `1L`. |
| 5-Source Price Distinction | `AmountSource` in `SmartSnapModels.kt` | **PARTIALLY IMPLEMENTED** | Has `RECEIPT_TOTAL`, `VISIBLE_PRICE`, `PERSONAL_HISTORY`, `REFERENCE_ESTIMATE`, `UNKNOWN`, `USER_ENTERED`; lacks explicit distinction between receipt-line observed vs shelf-label observed in memory observations. |
| Receipt/Basket -> Memory Learning | `AiConfirmationScreen.kt`, `ReceiptReviewScreen.kt` | **PARTIALLY IMPLEMENTED** | Only single `PRODUCT` mode calls `learnConfirmedPurchase`; confirmed `SmartReceiptResult` and `BasketDraft` items do not feed Price Memory. |
| **Task C — Buddy Financial Intelligence** | | | |
| Mascot Artwork | `res/drawable/moneylens_form_cat.png`, `moneylens_login_cat.png` | **VERIFIED** | Approved MoneyLens cat mascot resources exist. |
| Inline Buddy Status Card | `ui/screens/camera/BuddyStatusCard.kt`, `BuddyState` | **VERIFIED** | Static card inside `ReceiptReviewScreen` & `AiConfirmationScreen` for scan state. |
| Floating Buddy Mascot Overlay | `MoneyLensNavHost.kt` | **NOT IMPLEMENTED** | No floating mascot (52–64dp, lower-right above bottom bar, tap = reaction, long-press = open AI assistant). |
| Buddy Voice Setting & Persistence | `AppearanceSettings.kt` / DataStore / `ProfileScreen.kt` | **NOT IMPLEMENTED** | No `buddyVoiceEnabled` setting in DataStore/SharedPreferences or Settings UI. |
| Buddy Financial Intelligence Engine | — | **NOT IMPLEMENTED** | No deterministic local spending analyzer, transaction explainer, saving advisor, quick translator, or read-only assistant sheet. |

---

## 3. SS-05A Dependency Analysis

SS-05A delivered on-device multi-item extraction (`SmartBasketEngine` and `SmartReceiptEngine`) and safely gated persistence by consolidating items into `TransactionUi.note` / `ConfirmScanTransactionRequest.note` while deferring relational storage to `PROPOSAL_SS05A_transaction_items.sql`.

**Key findings from auditing SS-05A against the live codebase:**
1. **Schema PK Mismatch:** `PROPOSAL_SS05A_transaction_items.sql` references `transactions(id)`, whereas the actual MariaDB `transactions` table (verified in `mariadb-schema.sql` and `TransactionRepository.java`) uses `transaction_id BIGINT NOT NULL AUTO_INCREMENT` as its primary key.
2. **Ownership & Soft-Delete Gap:** `PROPOSAL_SS05A_transaction_items.sql` lacks `user_id` on `transaction_items`, preventing direct SQL ownership scoping without joining `transactions`. Adding `user_id BIGINT NOT NULL` + `CONSTRAINT fk_tx_items_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE` aligns with all other Finance tables (`wallets`, `monthly_budgets`, `savings_goals`).
3. **Unknown Quantity / Price Invariant:** `PROPOSAL_SS05A_transaction_items.sql` defines `quantity INT NOT NULL DEFAULT 1`, which violates the SS-05B invariant *"Unknown quantity or price must remain unknown/null"* and cannot represent fractional weights (e.g., `0.5 kg`). `quantity` should be `DECIMAL(12,3) NULL`.
4. **Header Totals Preservation:** `transactions` currently stores only `amount DECIMAL(15,2)`. Receipt-level `subtotal_amount`, `discount_amount`, `tax_amount`, and `vat_mode` have nowhere to persist relationally unless stored on `transactions` (nullable additive columns) or a receipt metadata extension.
5. **Strict Request Validation:** Both `CreateTransactionRequest` and `ConfirmScanTransactionRequest` use `@JsonAnySetter` to throw `IllegalArgumentException` on unknown fields. Adding optional `items` (and optional receipt breakdown fields) must be additive, nullable/defaulted, and strictly validated so existing `MANUAL` and single-item scan clients remain 100% compatible.

---

## 4. Transaction Items Relational Design

### 4.1 Core Financial Invariants
1. **One Purchase = One Transaction:** A confirmed `BASKET_SCAN` or `RECEIPT_SCAN` creates **exactly one** row in `transactions` with `amount = confirmedTotal`.
2. **Zero Double-Counting:** Wallet balances (`wallet_balances`), budgets (`monthly_budgets`), and spending summaries (`SpendingSummary`) **only** sum `transactions.amount` (where `deleted_at IS NULL`). `transaction_items` are strictly descriptive/analytical and **never** alter wallet balances or create independent transactions.
3. **Reconciliation & Preservation:** Preserve `subtotal_amount`, `discount_amount`, `tax_amount`, `vat_mode` (`NONE | INCLUSIVE | EXCLUSIVE | UNKNOWN`), and confirmed `amount`. Discrepancies between sum of items and confirmed total do not block saving when user-confirmed, and never alter `transactions.amount`.
4. **Nullability:** Unknown `quantity`, `unit_price`, or `line_total` MUST remain `NULL` (`null` on Android, never `0` or fabricated).
5. **Backward Compatibility:** `MANUAL` transactions (`POST /api/transactions`) continue working unchanged with `items = empty/null`.

### 4.2 Entity & Relationship Model
- `transactions (1) ──< (N) transaction_items` via `transaction_id` (`ON DELETE CASCADE`), scoped by `user_id`.
- Each `TransactionItem` holds:
  - `itemId` (`BIGINT` PK), `transactionId` (`BIGINT` FK), `userId` (`BIGINT` FK), `lineIndex` (`INT >= 0`)
  - `itemName` (`VARCHAR(180) NOT NULL`), `brand` (`VARCHAR(100) NULL`), `variant` (`VARCHAR(100) NULL`)
  - `packageSize` (`VARCHAR(40) NULL`), `packageUnit` (`VARCHAR(20) NULL`), `categoryName` (`VARCHAR(80) NULL`)
  - `quantity` (`DECIMAL(12,3) NULL`), `unitPrice` (`DECIMAL(15,2) NULL`), `discountAmount` (`DECIMAL(15,2) NULL`), `lineTotal` (`DECIMAL(15,2) NULL`)
  - `provenance` (`ENUM('OBSERVED','DERIVED','USER_CONFIRMED','UNKNOWN')`), `priceSource` (`ENUM('RECEIPT_OBSERVED','SHELF_LABEL_OBSERVED','PERSONAL_HISTORY','REFERENCE_ESTIMATE','USER_CONFIRMED','UNKNOWN')`), `bboxJson` (`VARCHAR(255) NULL`), `productIdentityKey` (`VARCHAR(255) NULL`).

### 4.3 API & DTO Compatibility
- **Backend:**
  - `ConfirmScanTransactionRequest`: Add optional `@Valid List<TransactionItemRequest> items` + optional `subtotalAmount`, `discountAmount`, `taxAmount`, `vatMode`. Existing callers omitting these fields continue to pass validation. Update `SmartSnapScanTransactionFingerprint` (`smart-snap-confirm-tx-v2` when items/breakdown present, `v1` when absent so existing idempotency keys remain valid).
  - `TransactionResponse` & `ConfirmScanTransactionResponse`: Add optional `List<TransactionItemResponse> items` (empty list for `MANUAL` or legacy rows) and optional breakdown fields.
  - `GET /api/transactions/{id}` returns full `items` list; `GET /api/transactions` can either omit/include lightweight `itemCount` to avoid N+1 bloat, or batch-load items.
- **Android:**
  - Extend `TransactionUi` with `val items: List<TransactionItemUi> = emptyList()` and optional `receiptBreakdown: ReceiptBreakdownUi? = null`.
  - `TransactionStore` serializes/deserializes `items` array in SharedPreferences `"transactions"` with full backward compatibility when `"items"` key is absent.
  - `TransactionDetailScreen` renders an itemized breakdown card (items, quantity, unit price or `"Chưa xác định"`, discount, VAT mode, confirmed total) when `items.isNotEmpty()`.

---

## 5. Advanced Price Memory Design

Extend `ProductMemoryRepository`, `ProductScanParser`, and `PriceIntelligenceEngine` **without** creating duplicate repositories or engines:

### 5.1 Data Model Extensions (`ProductMemoryRepository.kt`)
- Add `PriceObservationSource` enum distinguishing all 5 required sources:
  1. `RECEIPT_OBSERVED` (extracted from receipt line item)
  2. `SHELF_LABEL_OBSERVED` (visible price on product/shelf tag)
  3. `PERSONAL_HISTORY` (previous personal purchase price)
  4. `REFERENCE_ESTIMATE` (reference price provider — local/stub only)
  5. `USER_CONFIRMED` (explicitly entered/confirmed by user)
- Add `PriceObservation` record stored per `ProductMemoryEntry` (`observations: List<PriceObservation>`, capped e.g. last 50 observations per SKU):
  - `observationId: String`, `priceVnd: Long`, `observedAtMillis: Long`, `purchasedDateIso: String?`, `purchasedDateLabel: String?`, `merchantName: String?`, `source: PriceObservationSource`, `packageSize: String?`, `unitFamily: PackageUnitFamily?`, `normalizedUnitQuantityBase: Double?`, `normalizedUnitPriceVnd: Double?`, `transactionId: Long?`, `note: String?`.
- Keep `lastConfirmedPrice`, `averageConfirmedPrice`, `priceObservationCount`, `lastMerchant`, `lastPurchasedDateIso`, `lastPurchasedDateLabel` on `ProductMemoryEntry` **derived** from `observations` so existing callers (`HybridRecognitionEngine`, `BuddyStatusCard`) continue working seamlessly, and so editing/deleting a single `PriceObservation` accurately recomputes `averageConfirmedPrice` and `lastConfirmedPrice`.

### 5.2 Unit-Price Normalization & Compatibility
- Extend `ProductScanParser.parsePackageSize` + `PriceIntelligenceEngine`:
  - `VOLUME` (`ml`, `l`/`lít`): base unit `ml`, normalized display unit `VND / 100ml` or `VND / 1L`.
  - `WEIGHT` (`g`, `kg`): base unit `g`, normalized display unit `VND / 100g` or `VND / 1kg`.
  - `COUNT` (`gói`, `hộp`, `lon`, `chai`, `cái`, `viên`): base unit `count`, normalized display unit `VND / đơn vị`.
- **Cross-size vs Cross-family Rules:**
  - `180ml` vs `1L` (both `VOLUME`): **Do NOT auto-fill** `1L` price onto `180ml` (`UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE` for direct price fill), **DO** compute normalized unit-price comparison (e.g., `180ml @ 7.000đ = 38.889đ/L` vs `1L @ 32.000đ = 32.000đ/L`) and surface as an informational insight.
  - `WEIGHT` vs `VOLUME` (e.g., `500g` vs `500ml`): Strictly incompatible; never compare or normalize across unit families.

### 5.3 Strict Rules & Persistence
- Isolated by `accountKey` inside `filesDir/smart_snap/product_memory_v1.json` (excluded from backup). Switching accounts clears `ProductMemoryCache` or scopes strictly by `accountKey`.
- **User Override Protection:** `userEditedFields` in `SnapDraftResult` and `isUserEdited` in `BasketItemDraft` are never overwritten by memory or price suggestions.
- **No Auto-Confirm:** `PERSONAL_HISTORY` suggestions always require explicit user confirmation (`BuddyState.NEEDS_USER_REVIEW`).
- **No Gemini Leakage:** Personal purchase history is never sent to `HybridCloudAnalysisRepository` or Gemini, and Gemini is never asked to infer/guess purchase prices.
- **Correction & Deletion:** Support updating or deleting both whole `ProductMemoryEntry` and individual `PriceObservation` records (with immediate recomputation of average/last price).
- **Receipt & Basket Integration:** On confirmed save of `SmartReceiptResult` or `BasketDraft`, only items with confirmed non-null `unitPriceVnd > 0` and valid `itemName` are learned into `ProductMemoryRepository` with `RECEIPT_OBSERVED` / `USER_CONFIRMED` provenance. Unknown prices (`null`) are never learned.

---

## 6. Buddy Financial Intelligence Design

### 6.1 Preserved Mascot Interaction & Settings
- **Floating Mascot Overlay:** Hosted in `MoneyLensNavHost` (visible on main authenticated/local app screens when not in auth/onboarding/splash/camera-capture):
  - Compact circular/rounded container **56dp** (within 52–64dp), positioned **lower-right above `MoneyLensBottomBar`** (with safe system/FAB padding).
  - Reuses existing `R.drawable.moneylens_form_cat` (no character redesign).
  - **Tap:** Plays lightweight mascot reaction (bounce/speech bubble tip or optional voice chime if enabled).
  - **Long-press:** Opens **Buddy Financial Assistant** bottom sheet (`ModalBottomSheet`).
- **Voice Setting:** Store `buddyVoiceEnabled: Boolean` (default `false` or `true` — recommend `false` or explicit toggle) in **DataStore Preferences** (`buddy_preferences`) and expose a toggle in `ProfileScreen` Settings.

### 6.2 Deterministic Local-First Financial Intelligence
All financial calculations run **100% locally and deterministically** on authorized MoneyLens data (`TransactionStore` in local mode, or `RemoteTransactionRepository` + Wallet/Budget/Savings stores in remote mode, strictly scoped to active `accountKey`):
1. **Spending Analysis:** Total income/expense, top categories, merchant concentration, month-over-month or period comparison, always stating the **exact period and data source** (e.g., *"Dữ liệu từ 01/12–09/12 trên 14 giao dịch cục bộ"*).
2. **Transaction Explanation:** Explains a selected or recent transaction (source type, itemized lines if present, budget impact, price comparison vs `ProductMemoryRepository` if linked).
3. **Personal Saving Suggestions:** Deterministic rule-based insights (e.g., category approaching/exceeding `MonthlyBudget`, recurring high-frequency merchant spend, unit-price savings from `ProductMemoryRepository` e.g. `1L` vs `180ml`). Clearly labeled as **Gợi ý (ước tính)** vs **Số liệu thực tế (sự thật)**.
4. **Quick Translation:** On-device dictionary/phrase translator for common receipt/product/finance terms (EN/VI, e.g., `SUBTOTAL`, `VAT INCLUDED`, `NET WT`, `BEST BEFORE`) without cloud calls.
5. **Contextual Smart Snap & Price Memory Assist:** Summarizes why an item was flagged for review, unit-price comparisons, and missing-price prompts.
6. **Honest Insufficient Data Handling:** When `transactions.isEmpty()` or period has 0 records, explicitly state that data is insufficient instead of fabricating averages or sample numbers.
7. **Read-Only & Explicit Confirmation:** Buddy never mutates `TransactionStore`, `FinanceStore`, or remote APIs directly; any action suggestion (e.g., *"Tạo ngân sách"*, *"Mở chi tiết"*) navigates or opens a confirmation dialog requiring explicit user action.
8. **Zero External Financial Upload:** Never sends transactions, balances, budgets, or price history to Gemini or any cloud LLM.

---

## 7. Required Android Changes

1. **Data Models & Local Stores:**
   - `TransactionModels.kt`: Add `TransactionItemUi` (nullable `quantity: Double?`, `unitPriceVnd: Long?`, `lineTotalVnd: Long?`, `discountVnd: Long?`, `provenance`, `priceSource`, `brand`, `variant`, `packageSize`) and `ReceiptBreakdownUi`.
   - `TransactionStore.kt`: Persist/load `items` and `receiptBreakdown` in SharedPreferences JSON (backward-compatible).
   - `TransactionDto.kt` & `RemoteTransactionRepository.kt`: Add optional `items` and breakdown fields matching backend DTOs.
   - `SmartSnapScanApi` / `ConfirmScanTransactionDto`: Add optional `items` and breakdown fields.
2. **Price Memory:**
   - `SmartSnapModels.kt`: Add `PriceObservationSource` (5 sources) if distinct from `AmountSource`, or align `AmountSource` cleanly.
   - `ProductMemoryRepository.kt`: Add `observations: List<PriceObservation>` to `ProductMemoryEntry`, add `deleteObservation(...)`, `updateObservation(...)`, and migration-on-read for existing `product_memory_v1.json` entries (synthesizing initial observation from `lastConfirmedPrice` if `observations` is empty).
   - `PriceIntelligenceEngine.kt`: Add `computeNormalizedUnitPrice(...)` and `compareUnitPrices(...)` (supporting `180ml` vs `1L`, blocking `WEIGHT` vs `VOLUME`).
   - `ReceiptReviewScreen.kt` & `AiConfirmationScreen.kt`: Wire confirmed `SmartReceiptResult` / `BasketDraft` items with known prices to `ProductMemoryRepository.learnConfirmedPurchase`.
3. **UI — Transaction Detail & Price Memory:**
   - `TransactionDetailScreen.kt`: Render itemized list + subtotal/discount/VAT breakdown when `items.isNotEmpty()`.
   - Price Memory management UI (accessible from Profile or Smart Snap): View price history per product, unit-price comparison, edit/delete observations.
4. **Buddy Financial Intelligence:**
   - `app/build.gradle.kts`: Add `androidx.datastore:datastore-preferences` (if not already resolved).
   - `data/buddy/BuddySettingsStore.kt` (DataStore `buddyVoiceEnabled`).
   - `data/buddy/BuddyFinancialEngine.kt` (pure deterministic local analyzer + translator + insight generator).
   - `ui/components/FloatingBuddyOverlay.kt` + `ui/components/BuddyAssistantSheet.kt`.
   - `MoneyLensNavHost.kt`: Host `FloatingBuddyOverlay` lower-right above `MoneyLensBottomBar`.
   - `ProfileScreen.kt`: Add Buddy Voice ON/OFF toggle in Settings.

---

## 8. Required Backend Changes

1. **DTOs:**
   - `backend/src/main/java/com/moneylens/backend/transaction/dto/TransactionItemResponse.java` (new)
   - `backend/src/main/java/com/moneylens/backend/smartsnap/scan/dto/TransactionItemRequest.java` (new, with `@JsonAnySetter` rejecting unknown fields)
   - Update `ConfirmScanTransactionRequest.java` (additive optional `items`, `subtotalAmount`, `discountAmount`, `taxAmount`, `vatMode`).
   - Update `TransactionResponse.java` & `ConfirmScanTransactionResponse.java` (additive optional `items` & breakdown fields).
2. **Repositories & Services:**
   - `TransactionItemRepository.java` (new): Batch insert items, `findByTransactionIdAndUserId`, `findByTransactionIdsAndUserId` (avoid N+1).
   - `SmartSnapScanTransactionService.java` & `SmartSnapScanTransactionFingerprint.java`: Validate item fields (`quantity > 0` if non-null, `unitPrice >= 0` if non-null, `lineTotal >= 0` if non-null), insert `transaction_items` inside the **same `@Transactional` boundary** after `transactions` insert, and include items in idempotency fingerprint (`v2` when items/breakdown present).
   - `TransactionService.java` & `TransactionRepository.java`: Attach `items` on `findByIdForSubject` (and `findForSubject`). Soft-delete on `transactions` leaves `transaction_items` hidden via `transactions.deleted_at IS NULL` check; hard delete cascades via FK.
3. **Auth & Finance Contracts:**
   - Zero changes to `/api/auth/**`, `/api/v1/finance/wallets/**`, `/api/v1/finance/budgets/**`, `/api/v1/finance/savings-goals/**`, or `/api/v1/finance/categories/**`.

---

## 9. Proposed Database Migrations (DO NOT EXECUTE)

Create versioned UP/DOWN/Preflight SQL proposals under `backend/docs/migrations/transaction-items/` (replacing the flawed `PROPOSAL_SS05A_transaction_items.sql`):

### 9.1 `transaction-items.up.sql.proposed`
```sql
-- PROPOSAL ONLY (SS-05B) — DO NOT EXECUTE ON PRODUCTION moneylens_db
-- Additive migration: adds optional receipt breakdown columns on transactions
-- and creates relational transaction_items table (1:N).

ALTER TABLE transactions
    ADD COLUMN IF NOT EXISTS subtotal_amount DECIMAL(15, 2) NULL AFTER amount,
    ADD COLUMN IF NOT EXISTS discount_amount DECIMAL(15, 2) NULL AFTER subtotal_amount,
    ADD COLUMN IF NOT EXISTS tax_amount DECIMAL(15, 2) NULL AFTER discount_amount,
    ADD COLUMN IF NOT EXISTS vat_mode ENUM('NONE', 'INCLUSIVE', 'EXCLUSIVE', 'UNKNOWN') NULL AFTER tax_amount;

CREATE TABLE IF NOT EXISTS transaction_items (
    item_id BIGINT NOT NULL AUTO_INCREMENT,
    transaction_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    line_index INT NOT NULL,
    item_name VARCHAR(180) NOT NULL,
    brand VARCHAR(100) NULL,
    variant VARCHAR(100) NULL,
    package_size VARCHAR(40) NULL,
    package_unit VARCHAR(20) NULL,
    category_name VARCHAR(80) NULL,
    quantity DECIMAL(12, 3) NULL,
    unit_price DECIMAL(15, 2) NULL,
    discount_amount DECIMAL(15, 2) NULL,
    line_total DECIMAL(15, 2) NULL,
    provenance ENUM('OBSERVED', 'DERIVED', 'USER_CONFIRMED', 'UNKNOWN') NOT NULL DEFAULT 'USER_CONFIRMED',
    price_source ENUM('RECEIPT_OBSERVED', 'SHELF_LABEL_OBSERVED', 'PERSONAL_HISTORY', 'REFERENCE_ESTIMATE', 'USER_CONFIRMED', 'UNKNOWN') NOT NULL DEFAULT 'UNKNOWN',
    bbox_json VARCHAR(255) NULL,
    product_identity_key VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
    PRIMARY KEY (item_id),
    UNIQUE KEY uq_tx_items_tx_line (transaction_id, line_index),
    KEY idx_tx_items_user_tx (user_id, transaction_id),
    CONSTRAINT fk_tx_items_tx FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id) ON DELETE CASCADE,
    CONSTRAINT fk_tx_items_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    CONSTRAINT chk_tx_item_qty CHECK (quantity IS NULL OR quantity > 0),
    CONSTRAINT chk_tx_item_unit_price CHECK (unit_price IS NULL OR unit_price >= 0),
    CONSTRAINT chk_tx_item_discount CHECK (discount_amount IS NULL OR discount_amount >= 0),
    CONSTRAINT chk_tx_item_line_total CHECK (line_total IS NULL OR line_total >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

### 9.2 `transaction-items.down.sql.proposed`
```sql
-- ROLLBACK PROPOSAL ONLY (SS-05B)
DROP TABLE IF EXISTS transaction_items;

ALTER TABLE transactions
    DROP COLUMN IF EXISTS vat_mode,
    DROP COLUMN IF EXISTS tax_amount,
    DROP COLUMN IF EXISTS discount_amount,
    DROP COLUMN IF EXISTS subtotal_amount;
```

---

## 10. Privacy & Account Isolation

- **Account Isolation (`accountKey` / `userId`):**
  - Backend: Every SQL query on `transaction_items` filters by `user_id = ?` derived strictly from JWT `sub`, with `fk_tx_items_user` enforcing ownership. Cross-account access returns `404`.
  - Android Price Memory: Partitioned by `accountKey` (`local` vs `remote:<userId>`). `ProductMemoryCache.clearAll()` or `accountKey`-keyed lookups prevent leakage on account switch.
  - Android Buddy: Reads only the active mode's store (`TransactionStore` + `FinanceStore` for local; `RemoteTransactionRepository` + remote finance state for authenticated remote). Never merges local and remote balances/transactions.
- **Backup Exclusion:** `product_memory_v1.json` remains in `filesDir/smart_snap/` (excluded in `backup_rules.xml` & `data_extraction_rules.xml`).
- **Zero Financial Cloud Upload:** Neither `ProductMemoryRepository`, `TransactionStore`, `FinanceStore`, nor `BuddyFinancialEngine` ever transmits personal purchase history, transaction lists, or balances to Gemini or external AI providers.

---

## 11. Dependency Graph

```mermaid
flowchart LR
    SB["SmartBasketEngine"] --> TI["Transaction Items Contract"]
    SR["SmartReceiptEngine"] --> TI
    TI --> BAPI["Backend ConfirmScan & Transactions API"]
    BAPI --> MDB["MariaDB (transactions + transaction_items)"]
    TI --> TS["Android TransactionStore & Detail UI"]
    TS --> FS["FinanceStore (Balances/Budgets - Header Total Only)"]

    SB --> PM["ProductMemoryRepository & PriceIntelligenceEngine"]
    SR --> PM
    PM --> PVM["ProductVisualMemory"]
    PM --> BUDDY["BuddyFinancialEngine"]
    TS --> BUDDY
    FS --> BUDDY
    BAPI --> BUDDY
    BUDDY --> BUI["FloatingBuddyOverlay & AssistantSheet"]
```

---

## 12. Implementation Phases

- **Phase 1 — Relational Transaction Items (Backend + QA MariaDB + Android):**
  - Finalize `transaction-items` SQL proposal & test against isolated `QaMariaDbSupport` (`mariadb:10.4.32`).
  - Implement backend DTOs, `TransactionItemRepository`, `SmartSnapScanTransactionService` & `TransactionService` extensions.
  - Extend Android `TransactionUi`, `TransactionStore`, `TransactionDto`, `RemoteTransactionRepository`, `SmartSnapConfirmRepository`, and `TransactionDetailScreen`.
- **Phase 2 — Advanced Price Memory:**
  - Add `PriceObservation` history & `PriceObservationSource` to `ProductMemoryRepository` (with backward-compatible JSON migration).
  - Add unit-price normalization (`180ml` vs `1L`, blocking `WEIGHT` vs `VOLUME`) in `PriceIntelligenceEngine`.
  - Wire confirmed `SmartReceiptResult` & `BasketDraft` items into `ProductMemoryRepository` and add observation edit/delete support.
- **Phase 3 — Buddy Financial Intelligence:**
  - Add `BuddySettingsStore` (DataStore `buddyVoiceEnabled`) and Settings toggle in `ProfileScreen`.
  - Implement deterministic `BuddyFinancialEngine` (spending summary, transaction explanation, saving suggestions, EN/VI translator, Smart Snap / Price Memory context).
  - Implement `FloatingBuddyOverlay` (56dp, lower-right above bottom bar, tap reaction, long-press assistant sheet) in `MoneyLensNavHost`.
- **Phase 4 — Targeted QA & Verification:**
  - Execute targeted JVM unit tests, backend MariaDB integration tests (Testcontainers), and targeted Compose UI tests on `MoneyLens_QA_Device`.

---

## 13. Targeted Test Matrix

| Area | Test Case | Target Layer |
|---|---|---|
| **Transaction Items** | Multi-item receipt/basket confirms into **1** `transactions` row + N `transaction_items` rows | Backend MariaDB Test + Android Unit |
| **Transaction Items** | Sum of item totals + discount/VAT reconciles without double-counting wallet balance | Backend + Android `FinanceStore` Test |
| **Transaction Items** | `MANUAL` transaction create/update/list remains 100% backward-compatible | Backend `TransactionController` Test |
| **Transaction Items** | Cross-account `GET /api/transactions/{id}` returns `404` and leaks 0 items | Backend MariaDB Security Test |
| **Transaction Items** | Unknown item quantity/price persists as `NULL` / `null` (never `0`) | Backend + Android `TransactionStore` Test |
| **Price Memory** | Same SKU at different prices & different merchants records distinct `PriceObservation`s & accurate average | Android JVM Unit Test |
| **Price Memory** | Different package sizes (`180ml` vs `1L`) computes normalized unit price without auto-filling SKU price | Android JVM Unit Test |
| **Price Memory** | `WEIGHT` vs `VOLUME` (`500g` vs `500ml`) blocked from unit-price comparison | Android JVM Unit Test |
| **Price Memory** | Unknown price stays `null`; `userEditedFields` never overwritten | Android JVM Unit Test |
| **Price Memory** | Persistence across process restart, observation edit/delete, and account switching isolation | Android JVM Unit Test |
| **Buddy** | Actual spending summary reflects real `TransactionStore`/`FinanceStore` data & cites period/source | Android JVM Unit Test |
| **Buddy** | Transaction explanation uses real item breakdown & price memory when available | Android JVM Unit Test |
| **Buddy** | Empty/insufficient data returns honest empty-state guidance (no fabricated numbers) | Android JVM Unit Test |
| **Buddy** | Offline behavior works 100% without network/Gemini; read-only (0 unauthorized mutations) | Android JVM Unit Test |
| **Buddy** | Cross-account switching never leaks prior account's summary | Android JVM Unit Test |
| **Buddy** | Voice setting persists in DataStore; floating mascot tap/long-press interactions work | Android Compose UI Test (`MoneyLens_QA_Device`) |

---

## 14. Acceptance Criteria

1. Confirming a multi-item basket or receipt creates **one** financial transaction and **N** relational items; wallet balances change **only once** by `transactions.amount`.
2. Proposed SQL migrations pass cleanly on isolated QA MariaDB `10.4.32` with UP and DOWN verified, and production `moneylens_db` is completely untouched.
3. `ProductMemoryRepository` persists per-observation price history across restarts, isolates strictly by `accountKey`, normalizes compatible units (`180ml` vs `1L`), blocks `WEIGHT` vs `VOLUME`, and supports editing/deleting observations.
4. Buddy floats at 52–64dp in the lower-right above the bottom bar using `moneylens_form_cat`, reacts on tap, opens the assistant on long-press, persists voice ON/OFF in DataStore, and computes all financial insights deterministically offline/locally with zero external financial uploads.
5. All targeted tests in Section 13 pass with 0 skipped/relaxed assertions.

---

## 15. Risks & Blockers

| Risk / Blocker | Severity | Mitigation |
|---|---|---|
| `PROPOSAL_SS05A_transaction_items.sql` references `transactions(id)` instead of `transactions(transaction_id)` | **HIGH** | Superseded by Section 9 proposal (`transactions(transaction_id)` + `user_id` FK). |
| `SmartSnapScanTransactionFingerprint` v1 will mismatch if items are added to existing payloads | **MEDIUM** | Version fingerprint (`v2` when items/breakdown present, `v1` when absent) to preserve existing idempotency records. |
| `ProductMemoryEntry` existing JSON on device lacks `observations` array | **MEDIUM** | Backward-compatible Gson deserialization: if `observations` is null/empty and `lastConfirmedPrice > 0`, synthesize initial `PriceObservation` on load. |
| `androidx.datastore:datastore-preferences` not yet in `app/build.gradle.kts` | **LOW** | Add dependency in Phase 3 (or verify Gradle offline cache before build). |
| Sandbox environment `C:\Windows\Temp` pinning error on local Windows shell | **LOW** | Run commands with appropriate execution permissions; no impact on Android/Backend runtime. |

---

## 16. Estimated Implementation Order

1. **Step 1:** Create and validate `transaction-items` UP/DOWN/Preflight SQL proposals on isolated `QaMariaDbSupport`.
2. **Step 2:** Implement Backend `TransactionItem` DTOs, repository, and `SmartSnapScanTransactionService` + `TransactionService` support + Backend MariaDB tests.
3. **Step 3:** Implement Android `TransactionItemUi`, `TransactionStore` persistence, `RemoteTransactionRepository` mapping, and `TransactionDetailScreen` itemized UI.
4. **Step 4:** Implement `PriceObservation` history, unit-price normalization, observation edit/delete, and receipt/basket -> memory learning + Price Memory unit tests.
5. **Step 5:** Implement `BuddySettingsStore` (DataStore), `BuddyFinancialEngine`, `FloatingBuddyOverlay`, `BuddyAssistantSheet`, `ProfileScreen` voice toggle, and targeted Buddy unit/UI tests.
6. **Step 6:** Final targeted QA verification on isolated QA backend (`8082`) and `MoneyLens_QA_Device`.

---
*End of Gate 0 Audit & Implementation Plan. Awaiting project-owner authorization before Phase 1 implementation.*
