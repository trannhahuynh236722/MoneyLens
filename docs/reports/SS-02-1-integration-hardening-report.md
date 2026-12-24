# BÁO CÁO TRIỂN KHAI & KIỂM CHỨNG — SS-02.1
## TARGETED INTEGRATION HARDENING BEFORE GEMINI

**Dự án:** MoneyLens — Smart Snap AI V2  
**Workspace:** `D:\doan2`  
**Cổng trước đó:** `SS-02 CONDITIONAL-PASS` ([SS-02-quick-scan-and-snap-inbox-report.md](file:///D:/doan2/docs/reports/SS-02-quick-scan-and-snap-inbox-report.md))  
**Verdict hiện tại:** **`SS-02 DEV-READY — READY FOR SS-03`**

> **Lưu ý về phạm vi xác minh:** Tất cả 5 hạng mục P0/P1 (`TASK A`–`TASK E`), 12 kịch bản kiểm thử bổ sung, bộ kiểm thử đơn vị JVM trọng tâm (`90/90 PASS`) và đóng gói `:app:assembleDebug` (`BUILD SUCCESSFUL`) đã hoàn tất và được kiểm chứng trực tiếp trên mã nguồn/artifact hiện hành. Nghiệm thu thủ công trên thiết bị/emulator (`connectedDebugAndroidTest`, benchmark camera thật và E2E bật cờ backend) không nằm trong phạm vi giai đoạn này và được chuyển sang **SS-06** đúng theo chỉ dẫn.

---

## 1. TỔNG QUAN TRẠNG THÁI (`IMPLEMENTED` / `VERIFIED` / `DEFERRED`)

### 1.1. `IMPLEMENTED` (Đã hoàn thiện trong mã nguồn)
1. **TASK A (P0) — Transaction Image Persistence & UI Integration:**
   - Tạo mới [`TransactionMediaRepository.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/TransactionMediaRepository.kt): lưu ảnh gốc & thumbnail giao dịch đã xác nhận vào `filesDir/smart_snap/confirmed_media/<accountKey>/<transactionId>/{original.jpg, thumb.jpg}` kèm chỉ mục ghi nguyên tử `media_index_v1.json` và kênh đồng bộ UI [`TransactionMediaEvents`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/TransactionMediaRepository.kt#L60-L67).
   - Hoàn tất ảnh **idempotent trước khi gọi `deleteDraft()`** ở cả luồng Local ([`ReceiptSaveRepository.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/ReceiptSaveRepository.kt), [`AiConfirmationScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt)) lẫn luồng Remote ([`SmartSnapConfirmRepository.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapConfirmRepository.kt)). Nếu sao chép ảnh/chỉ mục thất bại sau khi xác nhận thành công, hệ thống giữ lại bản nháp ở trạng thái `MEDIA_FINALIZATION_PENDING` để phục hồi hoàn tất media mà **không gửi lại POST**.
   - Cô lập tuyệt đối theo `accountKey` (`"local"` vs `"user_<id>"`), không rò rỉ giữa các tài khoản và không tạo ảnh giả cho giao dịch máy chủ chưa có media cục bộ.
   - Dọn media **chỉ sau khi xóa giao dịch đã được xác nhận thành công**:
     - Local: [`TransactionStore.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/TransactionStore.kt) (`delete(id)` xóa `"local"` media sau khi lưu danh sách giao dịch thành công).
     - Remote: [`RemoteTransactionCrudViewModel.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionCrudViewModel.kt) bổ sung callback `onConfirmedDelete` chỉ chạy khi `TransactionOperationResult.Success`, được nối từ [`RemoteTransactionDetailScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionDetailScreen.kt#L167-L174).
   - Hiển thị ảnh chứng từ nhất quán ở [`HomeDashboardState.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/home/HomeDashboardState.kt), [`HomeScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/home/HomeScreen.kt), [`TransactionsV2State.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/TransactionsV2State.kt), [`TransactionsScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/TransactionsScreen.kt), [`TransactionDetailScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/detail/TransactionDetailScreen.kt) và [`RemoteTransactionDetailScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/transaction/remote/RemoteTransactionDetailScreen.kt).
2. **TASK B (P0) — Durable Confirmation Payload, Fingerprint Alignment & Crash Recovery:**
   - Tạo mới [`PendingConfirmationStore.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/PendingConfirmationStore.kt) lưu journal nguyên tử tại `filesDir/smart_snap/pending_confirmations_v1.json` với 6 trạng thái [`ConfirmationLifecycleState`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/PendingConfirmationStore.kt#L18-L25): `DEFINITELY_NOT_SENT`, `CONFIRMING`, `OUTCOME_UNKNOWN`, `MEDIA_FINALIZATION_PENDING`, `CONFIRMED`, `DEFINITELY_REJECTED`.
   - Triển khai [`SmartSnapConfirmPayloadFingerprint`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/PendingConfirmationStore.kt#L53-L100) dùng SHA-256 (`"smart-snap-confirm-tx-v1"` + prefix độ dài 4-byte big-endian + chuẩn hóa `BigDecimal` 2 chữ số thập phân) khớp byte-for-byte với `SmartSnapScanTransactionFingerprint.java` ở backend.
   - Siết cổng trong [`SmartSnapConfirmRepository.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapConfirmRepository.kt): bắt buộc ghi bền vững payload chuẩn 10 trường + `idempotencyKey` + `payloadFingerprint` + `CONFIRMING` **trước khi gửi POST** (hủy gửi nếu ghi thất bại); tự động chuyển `CONFIRMING` bị kẹt sau crash/process death sang `OUTCOME_UNKNOWN`; khóa payload khi `OUTCOME_UNKNOWN` để retry gửi lại đúng cặp key+payload; chống double-submit và kiểm tra `clientUuid`/`sourceType` phản hồi.
   - Cập nhật [`SmartSnapModels.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapModels.kt), [`AiConfirmationScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt) và [`SnapInboxScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/SnapInboxScreen.kt): khóa chỉnh sửa form khi `isLockedForPayloadEdits`, chặn xóa nháp/quét lại khi `MEDIA_FINALIZATION_PENDING` hoặc `OUTCOME_UNKNOWN`, bổ sung nút **"Kiểm tra danh sách giao dịch"** gọi `RemoteTransactionRepository().getTransactions()` mà không phát sinh endpoint mới.
3. **TASK C (P0) — Android Auto Backup Privacy & Sensitive Logging Audit:**
   - Cập nhật [`backup_rules.xml`](file:///D:/doan2/app/src/main/res/xml/backup_rules.xml) (API `< 31`) và [`data_extraction_rules.xml`](file:///D:/doan2/app/src/main/res/xml/data_extraction_rules.xml) (API `31+`, cả `<cloud-backup>` và `<device-transfer>`): giữ nguyên các store người dùng (`sharedpref`, `file`, `database` như `transactions.xml`, `moneylens_finance.xml`), đồng thời `<exclude>` rõ 3 nguồn nhạy cảm/hàng đợi: `file="smart_snap"`, `file="receipts"`, `sharedpref="moneylens_pending_tx_sync.xml"`.
   - Kiểm tra [`AndroidManifest.xml`](file:///D:/doan2/app/src/main/AndroidManifest.xml#L11-L13) đã trỏ đúng `android:allowBackup="true"`, `android:fullBackupContent="@xml/backup_rules"`, `android:dataExtractionRules="@xml/data_extraction_rules"`.
   - Rà soát toàn bộ gói `data/smartsnap` và `ui/screens/camera` bằng regex `Log\.|println`: **0 kết quả** (không log OCR thô, payload JSON, ảnh Base64, JWT hay thông tin xác thực).
4. **TASK D (P1) — Quick Scan Remote History Wiring & Match Hardening:**
   - Nối lịch sử giao dịch remote thực theo tài khoản (`RemoteTransactionRepository().getTransactions()`, lọc `EXPENSE`) trong [`ReceiptReviewScreen.kt`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L118-L157), bảo vệ `userEditedFields` khi kết quả tải về muộn.
   - Siết chặt [`ScopedPurchaseHistoryLookup.findBestMatch`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/PriceIntelligenceEngine.kt#L30-L97): ưu tiên mã vạch chính xác (`>= 6` ký tự), khớp chính xác tên chuẩn hóa, hoặc `>= 2` token có nghĩa ngoài danh sách `STOP_WORDS` (ít nhất 1 token sản phẩm nếu có `productName`). Các trường hợp khớp mơ hồ chỉ 1 token hoặc toàn stop-word trả về `null` (`AmountSource.UNKNOWN`).
   - Xác nhận điểm vào Add Transaction V2 trong `MoneyLensNavHost.kt`, `TransactionFormScreen.kt` và `RemoteTransactionFormScreen.kt` đã nối đầy đủ `onOpenProductScan` và `onOpenReceiptScan` cho cả Local và Remote.
5. **TASK E — Phân tích kích thước APK Debug (`app-debug.apk`):**
   - Hoàn tất đo lường từng thành phần `.so` theo ABI, `.dex`, `assets/` (ML Kit models + ảnh Figma) và `res/`, kèm đề xuất tối ưu hóa đóng gói cho SS-06 mà vẫn giữ nguyên mô hình ML Kit offline bundled.

### 1.2. `VERIFIED` (Đã kiểm chứng trực tiếp sau toàn bộ chỉnh sửa SS-02.1)
- **Targeted JVM Unit Tests:** **`90/90 PASS`**, `0` failures, `0` errors, `0` skipped.
- **Đóng gói APK Debug:** `:app:assembleDebug --console=plain` -> **`BUILD SUCCESSFUL`** trong `48s`, tạo [`app-debug.apk`](file:///D:/doan2/app/build/outputs/apk/debug/app-debug.apk) kích thước chính xác **`196,909,996` bytes** (`187.79 MiB`).
- **Tình trạng Backend & Database:** [`application.properties`](file:///D:/doan2/backend/src/main/resources/application.properties#L96-L104) giữ nguyên `moneylens.smartsnap.scan-transactions.enabled=false`, `moneylens.smartsnap.credits.enabled=false`, `moneylens.smartsnap.credits.gemini-configured=false`. Không chạy migration, backup/restore hay thay đổi `moneylens_db`.

### 1.3. `DEFERRED` (Chuyển sang giai đoạn sau theo kế hoạch)
- **SS-03:** Tích hợp Gemini Deep Analysis & Credit deduction (`DisabledDeepAnalysisProvider` giữ nguyên).
- **SS-04 / SS-05:** Reference price & Basket multi-item scan.
- **SS-06:**
  - Chạy instrumentation UI/Camera tests (`connectedDebugAndroidTest`) và đo hiệu năng ML Kit/CameraX trên thiết bị thật / emulator có camera.
  - Thử nghiệm E2E với backend bật cờ `moneylens.smartsnap.scan-transactions.enabled=true`.
  - Áp dụng tối ưu dung lượng release (AAB/ABI splits, R8 `isMinifyEnabled = true` + `shrinkResources = true`, tối ưu `assets/figma/*.png`).

---

## 2. CHI TIẾT KỸ THUẬT CÁC HẠNG MỤC ĐÃ TRIỂN KHAI

### 2.1. TASK A — Lưu trữ & Vòng đời Ảnh Giao dịch
- **Sơ đồ lưu trữ:** `filesDir/smart_snap/confirmed_media/<accountKey>/<transactionId>/{original.jpg, thumb.jpg}` + `media_index_v1.json`.
- **Thứ tự thực thi an toàn:**
  1. Server xác nhận thành công (`201`/`200` replay) hoặc Local lưu giao dịch thành công.
  2. Gọi `finalizeConfirmedMedia(...)` sao chép ảnh gốc + thumbnail vào kho bền vững và ghi `media_index_v1.json` bằng ghi tạm + `fd.sync()` + rename nguyên tử.
  3. **Chỉ khi `finalizeConfirmedMedia` thành công** mới gọi `deleteDraft()` để dọn thư mục nháp `filesDir/smart_snap/<accountKey>/<draftUuid>/`.
  4. Nếu bước 2 lỗi sau khi server đã trả `transactionId` và `snapId`, bản ghi lưu `MEDIA_FINALIZATION_PENDING` cùng `confirmedTransactionId`/`confirmedSnapId`; lần thử lại tiếp theo gọi thẳng `finalizeMediaAndComplete` mà không gửi lại `POST`.
- **Xóa giao dịch:** Chỉ gọi `deleteMediaForTransaction(accountKey, transactionId)` sau khi `TransactionStore.delete(id)` (Local) hoặc `RemoteTransactionRepository.deleteTransaction(id)` (Remote) trả về thành công.

### 2.2. TASK B — Nhật ký Xác nhận Bền vững & Phục hồi Crash
| Trạng thái (`ConfirmationLifecycleState`) | Điều kiện chuyển trạng thái | Khóa Payload Form | Xóa nháp / Quét lại ở Snap Inbox | Hành vi khi mở lại / Retry |
| :--- | :--- | :---: | :---: | :--- |
| `DEFINITELY_NOT_SENT` | Lỗi tiền kiểm tra hoặc ghi thất bại trước POST | Không | Cho phép | Gửi bình thường |
| `CONFIRMING` | Đã ghi bền vững trước khi gọi API POST | Có | Chặn | Nếu còn tiến trình khác đang chạy → `CONFIRM_IN_PROGRESS`; nếu sau restart không còn trong `activeInFlightUuids` → tự động chuyển `OUTCOME_UNKNOWN` |
| `OUTCOME_UNKNOWN` | Mất mạng (`IOException`/timeout), crash khi đang `CONFIRMING`, hoặc lỗi server chưa rõ kết quả | **Khóa cứng** | **Chặn** | Retry gửi lại **nguyên vẹn** `idempotencyKey` + `canonicalPayload` cũ; hỗ trợ mở đối soát `RemoteTransactionRepository().getTransactions()` |
| `MEDIA_FINALIZATION_PENDING` | Server đã xác nhận (`200`/`201`) nhưng lưu media cục bộ lỗi | **Khóa cứng** | **Chặn** | Hoàn tất media cục bộ rồi xóa nháp, **không re-POST** |
| `CONFIRMED` | Server xác nhận + hoàn tất media | Đã hoàn tất | Dọn nháp | Chặn gửi trùng (`SCAN_DRAFT_ALREADY_CONFIRMED`) |
| `DEFINITELY_REJECTED` | Server từ chối rõ ràng (`400`/`403`/`404`/`409`/`503`) | Mở khóa sửa | Cho phép | Người dùng sửa dữ liệu hoặc giữ/xóa nháp |

### 2.3. TASK C — Quy tắc Backup & Kiểm tra Log
- Kiểm tra tự động qua [`AndroidBackupPrivacyTest.kt`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/AndroidBackupPrivacyTest.kt) xác nhận đồng thời cấu hình trong [`AndroidManifest.xml`](file:///D:/doan2/app/src/main/AndroidManifest.xml), [`backup_rules.xml`](file:///D:/doan2/app/src/main/res/xml/backup_rules.xml) và [`data_extraction_rules.xml`](file:///D:/doan2/app/src/main/res/xml/data_extraction_rules.xml):
  - Bao gồm toàn bộ `sharedpref`, `file`, `database` người dùng (giữ `transactions.xml`, `moneylens_finance.xml`, CSV Export hoạt động bình thường).
  - Loại trừ `file="smart_snap"`, `file="receipts"`, `sharedpref="moneylens_pending_tx_sync.xml"` trên cả Android `< 12` lẫn Android `12+` (`cloud-backup` và `device-transfer`).
- Rà soát log toàn bộ `app/src/main/java/com/moneylens/app/data/smartsnap` và `app/src/main/java/com/moneylens/app/ui/screens/camera`: **0** lời gọi `Log.*` / `println`.

### 2.4. TASK D — Lịch sử Giá theo Tài khoản & Chống Khớp Mơ hồ
- `ReceiptReviewScreen` nạp giao dịch `EXPENSE` thật từ `RemoteTransactionRepository().getTransactions()` gắn đúng `accountKey` khi có phiên đăng nhập; không dùng stub dữ liệu giả và không trộn dữ liệu Local với Remote.
- `ScopedPurchaseHistoryLookup` yêu cầu bằng chứng rõ (exact barcode `>= 6` ký tự, exact normalized title, hoặc `>= 2` token có nghĩa ngoài stop-word) — mọi trường hợp khớp yếu 1 token (ví dụ `"Sữa"` hoặc `"Cà phê"`) đều trả về `null` (`AmountSource.UNKNOWN`).

---

## 3. TASK E — PHÂN TÍCH DUNG LƯỢNG APK DEBUG (`app-debug.apk`)

Kết quả phân tích trực tiếp tệp [`app-debug.apk`](file:///D:/doan2/app/build/outputs/apk/debug/app-debug.apk) sau build cuối cùng (**`196,909,996` bytes ≈ `187.79 MiB`**; tăng `+1,860,448` bytes / `+0.95%` so với baseline SS-02 `195,049,548` bytes chủ yếu do mã `.dex` bổ sung của SS-02.1):

| Thành phần trong APK | Số tệp | Dung lượng nén (Bytes) | Dung lượng gốc (Bytes) | Tỷ trọng APK | Ghi chú chi tiết |
| :--- | ---: | ---: | ---: | ---: | :--- |
| `lib/x86` (`.so`) | 6 | 30,248,904 | 30,248,904 | 15.36% | Lưu không nén; chủ yếu ML Kit pipelines |
| `lib/x86_64` (`.so`) | 6 | 29,728,304 | 29,728,304 | 15.10% | Lưu không nén; chủ yếu ML Kit pipelines |
| `lib/arm64-v8a` (`.so`) | 6 | 27,044,336 | 27,044,336 | 13.73% | ABI chính của thiết bị thật hiện đại |
| `lib/armeabi-v7a` (`.so`) | 6 | 16,985,680 | 16,985,680 | 8.63% | ABI 32-bit cũ |
| **Tổng Native `.so` (4 ABI)** | **24** | **104,007,224** | **104,007,224** | **52.82%** | `libmlkitcommonpipeline.so`, `libmlkit_google_ocr_pipeline.so`, `libbarhopper_v3.so`, v.v. |
| **Bytecode (`*.dex`)** | **18** | **78,806,624** | **78,806,624** | **40.02%** | Debug multi-dex không nén & chưa chạy R8 (`isMinifyEnabled = false`) |
| `assets/figma/*` | 229 | 5,436,065 | 5,499,513 | 2.76% | 229 tài nguyên ảnh Figma PNG |
| `assets/other` (ML Kit models) | 25 | 4,214,257 | 5,410,329 | 2.14% | Model TFLite offline (ICA `mobile_ica_8bit_with_metadata_tflite`, OCR/Barcode) |
| **Tổng `assets/`** | **254** | **9,650,322** | **10,909,842** | **4.90%** | Chiếm tỷ lệ nhỏ so với native `.so` và debug `.dex` |
| **Resources (`res/`)** | **418** | **1,630,192** | **1,840,085** | **0.83%** | Drawables, layouts, XML (`backup_rules`, `data_extraction_rules`, v.v.) |
| **Khác (`other`)** | **131** | **862,575** | **946,939** | **0.44%** | `AndroidManifest.xml`, `resources.arsc`, `META-INF`, metadata |
| **Zip headers & APK signing** | — | **1,953,059** | — | **0.99%** | Zip local headers, central directory, APK Signature Scheme v2 |
| **TỔNG CỘNG `app-debug.apk`** | **845** | **196,909,996** | — | **100.00%** | **`187.79 MiB`** |

### Đề xuất tối ưu hóa dung lượng cho SS-06 (giữ nguyên ML Kit offline bundled)
1. **Phát hành Android App Bundle (`.aab`) / ABI Splits (Tiết kiệm lớn nhất, ~77 MB `.so` dư thừa):** Thiết bị thật `arm64-v8a` chỉ cần `27.04 MB` native lib thay vì gánh cả `x86` (`30.25 MB`), `x86_64` (`29.73 MB`) và `armeabi-v7a` (`16.99 MB`). Riêng việc dùng AAB trên Google Play hoặc `splits { abi }` sẽ loại bỏ **~77 MB** native lib không dùng tới ngay lập tức.
2. **Bật R8 & Resource Shrinking cho bản `release` trong [`app/build.gradle.kts`](file:///D:/doan2/app/build.gradle.kts#L57-L63):** Hiện `release` đang đặt `isMinifyEnabled = false`. Bật `isMinifyEnabled = true` và `isShrinkResources = true` kèm cấu hình keep rules chuẩn cho Retrofit/Gson/ML Kit dự kiến cắt giảm mạnh phần lớn trong **75.16 MiB** debug `.dex` và tài nguyên thừa.
3. **Nén tài nguyên Figma (`assets/figma/*`, 5.18 MiB):** Chuyển PNG dung lượng lớn (ví dụ các màn minh họa ~1.2–1.35 MB) sang **WebP lossless/lossy** hoặc **VectorDrawable / Compose Canvas**; có thể giảm `50–75%` dung lượng `assets/figma` (~`2.5–4 MB`).
4. **Giữ nguyên cam kết offline:** Không chuyển sang Play Services thin ML Kit để tránh phụ thuộc tải model qua mạng; toàn bộ mức giảm chủ yếu đến từ AAB/ABI split + R8 release minify.

---

## 4. BẰNG CHỨNG KIỂM THỬ & BUILD

### 4.1. Bộ kiểm thử đơn vị JVM trọng tâm (`90/90 PASS`)
Lệnh đã chạy:
```cmd
D:\doan2\gradlew.bat :app:testDebugUnitTest --tests "com.moneylens.app.smartsnap.*" --tests "com.moneylens.app.ReceiptParserTest" --tests "com.moneylens.app.ReceiptSaveRepositoryTest" --tests "com.moneylens.app.AddTransactionV2LogicTest" --tests "com.moneylens.app.HomeDashboardLogicTest" --tests "com.moneylens.app.TransactionsV2LogicTest" --tests "com.moneylens.app.RemoteTransactionCrudViewModelTest" --console=plain
```
Kết quả tổng hợp đọc trực tiếp từ các tệp JUnit XML trong `app/build/test-results/testDebugUnitTest/`:

| Test Suite | Số test | Pass | Fail | Error | Skipped | Thời gian | Phạm vi kiểm chứng |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | :--- |
| [`TransactionMediaRepositoryTest`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/TransactionMediaRepositoryTest.kt) | 4 | 4 | 0 | 0 | 0 | 0.801s | Finalize idempotent trước `deleteDraft()`, cô lập account, delete media chỉ khi xóa thật, ViewModel `onConfirmedDelete` (mục 1, 2, 3, 9, 9b, 12) |
| [`SmartSnapConfirmRepositoryTest`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/SmartSnapConfirmRepositoryTest.kt) | 8 | 8 | 0 | 0 | 0 | 1.609s | Hợp đồng 10 trường, abort khi ghi trước POST lỗi, `CONFIRMING` → `OUTCOME_UNKNOWN`, khóa payload & khớp SHA-256 backend, `MEDIA_FINALIZATION_PENDING` không re-POST, chống double-submit, `IOException` giữ key (mục 4, 5, 6, 7, 8, 10 + kịch bản 16–20) |
| [`AndroidBackupPrivacyTest`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/AndroidBackupPrivacyTest.kt) | 1 | 1 | 0 | 0 | 0 | 0.079s | Manifest + `backup_rules.xml` + `data_extraction_rules.xml` loại trừ `smart_snap`, `receipts`, `moneylens_pending_tx_sync.xml` và giữ nguyên store người dùng (mục 11) |
| [`SmartSnapQuickScanUnitTest`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/SmartSnapQuickScanUnitTest.kt) | 11 | 11 | 0 | 0 | 0 | 0.264s | Quick Scan engine, Price Intelligence, kịch bản 12 từ chối khớp lịch sử 1-token mơ hồ → `UNKNOWN` |
| [`SnapInboxStoreTest`](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/SnapInboxStoreTest.kt) | 4 | 4 | 0 | 0 | 0 | 0.355s | Lưu nguyên tử Snap Inbox, bảo mật path traversal, cô lập theo tài khoản |
| `ReceiptParserTest` | 7 | 7 | 0 | 0 | 0 | 0.046s | Regression bóc tách hóa đơn |
| `ReceiptSaveRepositoryTest` | 8 | 8 | 0 | 0 | 0 | 0.090s | Regression lưu hóa đơn + idempotency |
| `AddTransactionV2LogicTest` | 6 | 6 | 0 | 0 | 0 | 0.316s | Regression Add Transaction V2 |
| `HomeDashboardLogicTest` | 7 | 7 | 0 | 0 | 0 | 0.116s | Regression Home V2 dashboard |
| `TransactionsV2LogicTest` | 3 | 3 | 0 | 0 | 0 | 0.057s | Regression Transactions V2 gallery & mapping |
| `RemoteTransactionCrudViewModelTest` | 31 | 31 | 0 | 0 | 0 | 3.462s | Regression CRUD remote & khóa đồng bộ phiên |
| **TỔNG CỘNG** | **90** | **90** | **0** | **0** | **0** | **7.195s** | **90/90 PASS (`0` failed, `0` skipped)** |

> **Ghi chú trung thực về độ ổn định test:** Trong `RemoteTransactionCrudViewModelTest` (mã test có sẵn trước SS-02.1), một số ca kiểm thử race-condition dùng `Dispatchers.IO` với `delay(100)` có thể nhạy cảm thời gian khi JVM khởi động lạnh dưới tải nặng; sau khi chạy lại `--rerun-tasks` (31/31 PASS) và ở lần chạy tổng hợp cuối cùng sau toàn bộ chỉnh sửa, toàn bộ 31/31 test của lớp này và 90/90 test toàn bộ bộ trọng tâm đều **PASS**. Các test mới do SS-02.1 thêm ở mục `9b` dùng `Dispatchers.Unconfined` để chạy hoàn toàn tất định.

### 4.2. Build đóng gói Android Debug
- Lệnh: `D:\doan2\gradlew.bat :app:assembleDebug --console=plain`
- Kết quả: **`BUILD SUCCESSFUL` trong `48s`** (exit code `0`).
- Tệp đầu ra: [`D:\doan2\app\build\outputs\apk\debug\app-debug.apk`](file:///D:/doan2/app/build/outputs/apk/debug/app-debug.apk) (`196,909,996` bytes).

---

## 5. KẾT LUẬN CUỐI CÙNG

**Verdict:** **`SS-02 DEV-READY — READY FOR SS-03`**

- Toàn bộ các lỗ hổng tích hợp trọng yếu trước giai đoạn Gemini (P0 độ bền ảnh giao dịch, P0 nhật ký xác nhận chống gửi lặp/mất dữ liệu khi crash, P0 bảo mật Auto Backup & log, P1 lịch sử giá thật theo tài khoản & siết ngưỡng khớp mơ hồ, và phân tích kích thước APK) đã được triển khai, kiểm chứng qua **90/90 unit test PASS** và đóng gói sạch qua **`:app:assembleDebug`**.
- Cơ sở dữ liệu `moneylens_db` và toàn bộ feature flags ở backend (`application.properties`) được giữ nguyên vẹn ở trạng thái an toàn (`false`), sẵn sàng chuyển sang **SS-03 — Gemini Deep Analysis**.
