# Group 7A — Real CameraX -> ML Kit OCR -> Storage Persistence E2E Audit Report (Corrected Final Run)

**Target Device:** `emulator-5556` (AVD API 35)  
**Execution Result:** OK (4 tests total: 3 PASS, 1 BLOCKED/SKIPPED due to AVD camera hardware underreporting)  
**Isolated Test Namespace:** SharedPreferences & Files isolated via UUID-prefixed `ContextWrapper`. User financial data strictly preserved.

---

## 1. Test Suite Summary & Strict Categorization (`Group7ARealCameraOcrE2eTest.kt`)

| Test Method | Component / Flow Under Test | Status | Exact Mechanism & Reason |
| :--- | :--- | :---: | :--- |
| `test01_realCameraXCaptureAndShutter` | Real CameraX Viewfinder & Shutter | **BLOCKED / NOT VERIFIED** | AVD `emulator-5556` hardware reports 1 camera (`Camera@becd853[id=1]`), causing CameraX `CameraValidator` lens-facing verification to report `"Không khởi tạo được luồng xem Camera"`. Using `Assume.assumeTrue`, test is correctly marked as `SKIPPED (-4)` rather than returning a false PASS. |
| `test02_realMlKitOcrIntegrationOnFixture` | Real ML Kit OCR & Receipt Parser | **PASS** | Real on-device ML Kit OCR engine processed receipt image fixture. Extracted Merchant ("NHÀ HÀNG PHÚ QUỐC"), Date ("10/11/2026"), Amount (380,000đ). Manual edits preserved across rotation re-OCR. |
| `test03_receiptReviewToConfirmationToSaveIntegration` | Receipt-to-Save Integration Pipeline | **PASS** | OCR draft confirmed -> AI Confirmation form -> Selected wallet ("Tiền mặt") -> Atomic save via `ReceiptSaveRepository` -> Transaction persisted in `TransactionStore`, wallet assigned in `FinanceStore`, photo copied to `filesDir/receipts/receipt_{id}.jpg` -> Detail Screen navigation. |
| `test04_duplicateSaveAndErrorSafety` | Multi-click Idempotency & Error Safety | **PASS** | Multi-click on Save button preserves idempotency (1 record). Missing/corrupt photo error returns `ReceiptSaveResult.Error`, prevents success modal, and rolls back transaction. SharedPreferences & base data remain 100% untouched. |

---

## 2. Component Categorization Matrix

| Feature Component | Status | Classification Details |
| :--- | :---: | :--- |
| **Camera Capture** | **BLOCKED / NOT VERIFIED** | Viewfinder code & shutter handler implemented in `CameraScreen.kt`. AVD emulator underreports lens facing (`CameraValidator`), preventing live shutter binding on headless AVD. |
| **OCR Integration** | **PASS** | Tested on-device Google ML Kit Text Recognition with Vietnamese total keywords ("TONG THANH TIEN", "TỔNG THÀNH TIỀN"). |
| **Review-to-Save Integration** | **PASS** | Full Review -> AI Confirmation -> `ReceiptSaveRepository` -> Detail pipeline verified end-to-end. |
| **Full Camera-to-Save E2E** | **BLOCKED (Hardware)** | Pipeline code ready; complete flow requires physical device or AVD with bound camera HAL. |
| **Duplicate / Error Safety** | **PASS** | Rapid multi-click protection, missing photo error rollback, and transaction ID photo matching strictly verified. |
| **Regression Suite** | **PASS** | All regression test suites passed (32/32 JVM unit tests, 26/26 instrumentation regression tests). |
| **Figma 1:1 Acceptance** | **PARTIAL / NOT VERIFIED** | Group 7A verified functional E2E flow. Visual Figma 1:1 acceptance requires Group 7B audit. |

---

## 3. Production Fixes Verified

1. **Navigation Parameter Decoding ([`MoneyLensNavHost.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/navigation/MoneyLensNavHost.kt)):**
   - Added recursive `Uri.decode` for route query parameters (`photoPath`, `merchant`, `date`, `note`) to handle spaces, Unicode characters, and `%` symbols without corrupting paths or dates.
   - Changed `ai_confirmation` parameter `amount` type to `NavType.StringType` with `toLongOrNull()`, preventing Navigation Compose from defaulting amounts to `0L`.
2. **Context Isolation ([`MoneyLensNavHost.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/navigation/MoneyLensNavHost.kt)):**
   - Initialized `TransactionStore` and `FinanceStore` with `context` instead of `context.applicationContext` so custom `ContextWrapper` test fixtures isolate SharedPreferences and storage files.
3. **Default Wallet Assignment ([`AiConfirmationScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt)):**
   - Added `LaunchedEffect(financeState.defaultWalletId)` to auto-assign default wallet when finance store finishes loading asynchronously. Added `semantics(mergeDescendants = true)` to clickable Surface items.
4. **CameraX Disposal ([`CameraScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt)):**
   - Added `DisposableEffect(lifecycleOwner)` to unbind `ProcessCameraProvider` cleanly on composition disposal to prevent Compose lifecycle detach crashes.

---

## 4. Full Suite Regression Results

| Test Class | Suite Type | Result | Details |
| :--- | :---: | :---: | :--- |
| `testDebugUnitTest` | JVM Unit Tests | **PASS** | 32/32 tests passed (including `ReceiptOcrEngineTest`, `ReceiptSaveRepositoryIntegrationTest`, `ReceiptParserTest`). |
| `Group2AppUiTest` | Instrumentation | **PASS** | 5/5 tests passed on `emulator-5556`. |
| `Group5UiTest` | Instrumentation | **PASS** | 5/5 tests passed on `emulator-5556`. |
| `Group6AFinanceSavingsUiTest` | Instrumentation | **PASS** | 5/5 tests passed on `emulator-5556`. |
| `Group6BCameraOcrUiTest` | Instrumentation | **PASS** | 5/5 tests passed on `emulator-5556`. |
| `TransactionSafetyGateTest` | Instrumentation | **PASS** | 11/11 tests passed on `emulator-5556`. |
| `Group7ARealCameraOcrE2eTest` | Instrumentation | **PASS** | 4 tests total: 3 PASS, 1 SKIPPED (-4, CameraX AVD hardware unbound). |
