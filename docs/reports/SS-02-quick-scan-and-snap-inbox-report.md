# BÁO CÁO TRIỂN KHAI & KIỂM THỬ — SS-02
## QUICK SCAN, PRICE INTELLIGENCE & SNAP INBOX

**Dự án:** MoneyLens — Smart Snap AI V2  
**Workspace:** `D:\doan2`  
**Cổng trước đó:** `SS-02P.4 — MIGRATION-PASS — READY FOR SS-02`  
**Trạng thái kết luận:** **`SS-02 CONDITIONAL-PASS`**

---

## 1. TỔNG QUAN TRẠNG THÁI (TRUNG THỰC & PHÂN LOẠI RÕ)

### 1.1. `IMPLEMENTED` (Đã triển khai đầy đủ trong mã nguồn)
1. **Dependencies & Bundled ML Kit (`gradle/libs.versions.toml`, `app/build.gradle.kts`):**
   - Bổ sung `mlkit-barcode-scanning:17.3.0`, `mlkit-image-labeling:17.0.9`, `androidx-exifinterface:1.4.2`, giữ nguyên `mlkit-text-recognition:16.0.1` và CameraX `1.5.2`.
   - Không yêu cầu quyền `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` trong `AndroidManifest.xml`; chỉ dùng `PickVisualMedia(ImageOnly)` và `CAMERA` (chỉ xin khi vào Camera).
2. **Storage & Privacy (`app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapPrivacyStorage.kt`):**
   - Lưu ảnh nháp vào thư mục riêng tư `filesDir/smart_snap/<accountKey>/<draftUuid>/`.
   - Kiểm tra canonical path chống path traversal, giới hạn kích thước `25 MB`, kiểm tra magic header (JPEG, PNG, WEBP, HEIF), dọn file media khi xóa bản nháp hoặc chụp lại.
3. **Image Preprocessing & Quality Assessment (`ImagePreprocessor.kt`):**
   - Đọc EXIF orientation + xoay ảnh + thu nhỏ có giới hạn `<= 1600px` off-main-thread (`Dispatchers.IO`).
   - Sinh ảnh grayscale tăng tương phản cho OCR và thumbnail `<= 256px`.
   - Đánh giá độ mờ / thiếu sáng / chói sáng bằng pure-Kotlin `assessLumaQuality` (phương sai Laplacian theo lưới `4x4`, bách phân vị thứ `85` + trung bình độ sáng luma).
4. **Quick Scan Engine & Parsers (`QuickScanEngine.kt`, `ReceiptScanParser.kt`, `ProductScanParser.kt`):**
   - Hỗ trợ 2 chế độ: **Chụp sản phẩm** (`PRODUCT_SCAN` / `BARCODE_SCAN`) và **Quét hóa đơn** (`RECEIPT_SCAN`).
   - `ReceiptScanParser`: Kế thừa `ReceiptParser`, tách riêng `tạm tính`, `giảm giá`, `thuế/VAT`, dòng sản phẩm (không cộng dồn trùng với tổng), định dạng VND (`125.000`, `125,000`, `125 000 đ`, `125k`), loại bỏ ngày/SĐT/barcode/trọng lượng/`%`, phát hiện xung đột tổng tiền.
   - `ProductScanParser`: Kết hợp Barcode + OCR + Image Labeling, đảm bảo nhãn phân loại chung (`Chai / Lọ`, `Đồ uống`…) không bao giờ giả danh tên thương hiệu/SKU.
   - Đọc được thời gian xử lý từng bước qua `QuickScanDiagnostics` (`preprocessMs`, `ocrMs`, `barcodeMs`, `labelingMs`, `totalMs`, kích thước/byte bitmap).
5. **Price Intelligence & Category Suggestion (`PriceIntelligenceEngine.kt`, `CategorySuggestionEngine.kt`):**
   - Quy tắc giá A–E (`RECEIPT_TOTAL`, `VISIBLE_PRICE`, `PERSONAL_HISTORY` tách biệt theo `accountKey`, `REFERENCE_ESTIMATE` stub trả về `null`, `UNKNOWN` để trống — tuyệt đối không điền `0`).
   - `mergePreservingUserEdits`: Bảo vệ toàn bộ các trường người dùng đã tự sửa (`userEditedFields`), không bị ghi đè khi chạy lại Quick Scan.
   - `CategorySuggestionEngine`: Chỉ gợi ý từ danh sách danh mục `EXPENSE` đang hoạt động; nếu không chắc chắn thì đánh dấu `isLowConfidence = true` và để `categoryId = null`.
6. **Snap Inbox Persistent Store (`SnapInboxStore.kt`, `SmartSnapSessionDraftCache.kt`, `AuthSessionStore.kt`):**
   - Lưu JSON bền vững bằng ghi file tạm + `fd.sync()` + rename nguyên tử tại `filesDir/smart_snap/drafts_v1.json`.
   - Cô lập tuyệt đối theo `accountKey` (`"local"` vs `"user_<id>"`), từ chối ghi đè khác tài khoản, dọn bộ nhớ đệm `SmartSnapSessionDraftCache` khi `clear()`/`clearForLogout()`.
   - Bản nháp chưa xác nhận không bao giờ ghi vào `TransactionStore`/`FinanceStore` và không tự động đồng bộ nền.
7. **Backend Confirmation Contract (`SmartSnapConfirmDtos.kt`, `SmartSnapScanApi.kt`, `SmartSnapConfirmRepository.kt`, `ApiClient.kt`):**
   - Gọi `POST /api/v1/smart-snap/confirm-scan-transaction` với đúng 10 trường theo DTO backend (`@JsonAnySetter` strict) + `Authorization` + `Idempotency-Key`.
   - Single-flight token refresh trước/khi gặp `401`, mutex theo thao tác xác nhận, giữ `pendingIdempotencyKey` khi mất mạng (`IOException`) không tự retry ngầm, xử lý `503 SMART_SNAP_SCAN_TX_DISABLED` sạch sẽ (không fallback về `MANUAL`).
8. **UI & Navigation (`BuddyStatusCard.kt`, `CameraScreen.kt`, `ReceiptReviewScreen.kt`, `AiConfirmationScreen.kt`, `SnapInboxScreen.kt`, `MoneyLensNavHost.kt`):**
   - Tích hợp Buddy assistant card (tái sử dụng `R.drawable.moneylens_form_cat`), 7 trạng thái Buddy rõ ràng, không dùng tỷ lệ phần trăm độ tin cậy giả.
   - Không tự bật bàn phím khi mở màn xác nhận (`clearFocus` + `keyboardController?.hide()`).
   - Hỗ trợ nút **Lưu vào Snap Inbox** ở cả Review và Confirmation; hỗ trợ mở lại, chạy lại Quick Scan, xóa bản nháp trong Snap Inbox; nối luồng `onOpenProductScan`/`onOpenReceiptScan` từ `TransactionFormScreen` và `RemoteTransactionFormScreen`.

### 1.2. `VERIFIED` (Đã kiểm chứng thực tế trong phiên này)
- **Targeted JVM Unit Tests:** Chạy qua Gradle (`:app:testDebugUnitTest`), **40/40 test PASS**, `0` failures, `0` errors, `0` skipped:
  - `com.moneylens.app.smartsnap.SmartSnapQuickScanUnitTest`: **10/10 PASS** (`1.005s`)
  - `com.moneylens.app.smartsnap.SnapInboxStoreTest`: **4/4 PASS** (`1.166s`)
  - `com.moneylens.app.smartsnap.SmartSnapConfirmRepositoryTest`: **5/5 PASS** (`2.410s`)
  - `com.moneylens.app.ReceiptParserTest` (regression): **7/7 PASS** (`0.176s`)
  - `com.moneylens.app.ReceiptSaveRepositoryTest` (regression): **8/8 PASS** (`0.246s`)
  - `com.moneylens.app.AddTransactionV2LogicTest` (regression): **6/6 PASS** (`0.738s`)
- **Build đóng gói Android Debug:** Chạy `:app:assembleDebug --console=plain` **BUILD SUCCESSFUL** (`9m 14s`), tạo APK `app-debug.apk` dung lượng `195,049,548` bytes (~`186.01 MB`), đóng gói thành công các native libs ML Kit (`libbarhopper_v3.so`, `libmlkit_google_ocr_pipeline.so`, `libmlkitcommonpipeline.so`) và CameraX.
- **Tình trạng Backend & Feature Flag:** Xác nhận `backend/src/main/resources/application.properties` giữ nguyên `moneylens.smartsnap.scan-transactions.enabled=false`, `moneylens.smartsnap.credits.enabled=false`, `moneylens.smartsnap.credits.gemini-configured=false`. Không sửa database `moneylens_db`, không gọi Gemini, không trừ credit.

### 1.3. `NOT VERIFIED` (Chưa chạy thực tế trên thiết bị/emulator trong giai đoạn này)
- Chưa chạy bộ instrumentation test Android (`connectedDebugAndroidTest`, bao gồm `Group6BCameraOcrUiTest`, `Group7ARealCameraOcrE2eTest`, `AddTransactionV2UiTest`, `CameraReceiptSaveUiE2eTest`) trên `emulator-5554` hoặc thiết bị vật lý.
- Chưa đo thời gian suy luận ML Kit OCR / Barcode / Image Labeling thực tế và mức tiêu thụ RAM camera trên thiết bị thật (chỉ mới đo microbenchmark trên JVM cho phần đánh giá chất lượng + parser/engine).
- Chưa chạy kiểm thử E2E HTTP thật tới endpoint `/api/v1/smart-snap/confirm-scan-transaction` khi bật feature flag (vì feature flag hiện tại giữ `false` theo phạm vi SS-02).

### 1.4. `DEFERRED` (Chuyển sang giai đoạn sau theo kế hoạch)
- **SS-03:** Tích hợp Gemini Deep Analysis & Credit deduction (`DeepAnalysisProvider` hiện dùng `DisabledDeepAnalysisProvider`, hiển thị nút/placeholder SS-03 ở trạng thái chưa bật).
- **SS-04:** Tra cứu giá tham khảo (`ReferencePriceProvider` dùng `NoOpReferencePriceProvider`).
- **SS-05:** Quét giỏ hàng đa món (`BasketScanDetector`).
- **SS-06:** Kiểm thử thiết bị thật CameraX/ML Kit, benchmark RAM/latency thực địa và E2E với backend bật cờ.

### 1.5. `BLOCKED`
- Không có hạng mục nào bị chặn kỹ thuật trong phạm vi mã nguồn SS-02. (Việc xác nhận giao dịch remote thật bị khóa chủ động bởi `moneylens.smartsnap.scan-transactions.enabled=false` đúng thiết kế).

---

## 2. KIẾN TRÚC & BẢO MẬT DỮ LIỆU

### 2.1. Luồng dữ liệu & Tách biệt tài khoản
- **Camera / Photo Picker → Private Storage (`filesDir/smart_snap/<accountKey>/<draftUuid>/original.jpg`) → ImagePreprocessor (`normalized.jpg`, `thumb.jpg`) → QuickScanEngine → ReceiptReviewScreen → AiConfirmationScreen / SnapInboxStore.**
- Mỗi phiên tài khoản có khóa cô lập `accountKey` (`"local"` hoặc `"user_<userId>"`). Khi đăng xuất (`AuthSessionStore.clear()` / `clearForLogout()`), bộ nhớ đệm `SmartSnapSessionDraftCache` được xóa sạch và `SnapInboxEvents` phát tín hiệu cập nhật để giao diện không bao giờ rò rỉ bản nháp của người dùng trước.
- Không ghi bản nháp chưa xác nhận vào `TransactionStore` hay `FinanceStore`; không tự động đồng bộ ngoại tuyến sang trực tuyến khi đăng nhập lại.

### 2.2. Kiểm toán Rủi ro & Lỗi (20 Kịch bản QA)
Tất cả 20 kịch bản cốt lõi đã được kiểm chứng logic qua 19 unit test chuyên biệt trong gói `com.moneylens.app.smartsnap.*`:
- **Sản phẩm rõ chữ + giá nhìn thấy:** Chọn `VISIBLE_PRICE`, nguồn `PRODUCT_SCAN`, gợi ý danh mục phù hợp.
- **Sản phẩm có Barcode + không thấy giá + có lịch sử cùng tài khoản:** Chọn `BARCODE_SCAN`, dùng `PERSONAL_HISTORY` kèm ngày mua; tài khoản khác không đọc được lịch sử này và trả về `UNKNOWN`.
- **Ảnh mờ / quá tối / quá chói:** `assessLumaQuality` từ chối, chuyển Buddy sang `IMAGE_NOT_CLEAR`.
- **Hóa đơn tiếng Việt & xung đột tổng:** Bóc tách đúng `125.000`, `125,000`, `1 200 000 đ`, `125k`, `tạm tính/giảm giá/VAT` không cộng trùng dòng món hàng; bỏ qua `HSD/NSX/MST/SĐT/barcode/g/ml/%`; nếu có nhiều tổng mâu thuẫn thì xóa `suggestedAmount` về `null` và chuyển `NEEDS_USER_REVIEW`.
- **Chỉ có nhãn ảnh chung / không thấy giá:** Nhãn `"Bottle"`/`"Drink"` chỉ hiển thị dạng gợi ý danh mục chung (`PRODUCT_NOT_IDENTIFIED`), giá để trống (`null`, `AmountSource.UNKNOWN`), không bao giờ điền `0`.
- **Bảo vệ chỉnh sửa người dùng:** `mergePreservingUserEdits` bảo toàn mọi trường trong `userEditedFields` khi quét lại.
- **Snap Inbox bền vững & dọn dẹp:** Sống sót sau khi khởi tạo lại `SnapInboxStore` từ `drafts_v1.json`; xóa bản nháp sẽ xóa luôn thư mục ảnh riêng tư; chống path traversal và kiểm tra header file ảnh hợp lệ.
- **Xác nhận giao dịch & Idempotency:** Payload gửi đúng 10 trường; `IOException` không tự retry ngầm và giữ nguyên `pendingIdempotencyKey` để retry thủ công an toàn; `503 SMART_SNAP_SCAN_TX_DISABLED` giữ bản nháp trong Snap Inbox và không fallback sang `MANUAL`; `409 WALLET_ARCHIVED` và đổi phiên đăng nhập giữa chừng đều xử lý an toàn.

---

## 3. HIỆU NĂNG & DUNG LƯỢNG GÓI BUILD

- **Microbenchmark JVM (`SmartSnapQuickScanUnitTest`):**
  - 20 lượt chạy `ImagePreprocessor.assessLumaQuality` (`160x160` sample) + `QuickScanEngine.analyzeSignals`: tổng **`568 ms`**, trung bình **`28.4 ms/lượt`**.
  - Lưu ý trung thực: đây là chi phí tiền xử lý toán học + parser/rule engine trên JVM; thời gian ML Kit native trên ảnh thật sẽ được đo ở SS-06 trên thiết bị thật.
- **APK Debug:** `app-debug.apk` = **`195,049,548` bytes (~`186.01 MB`)** do tích hợp model offline của ML Kit Text Recognition, Barcode Scanning và Image Labeling (không tải model runtime qua mạng).

---

## 4. LỖI PHÁT HIỆN & ĐÃ KHẮC PHỤC TRONG QUÁ TRÌNH TÍCH HỢP

1. **Biên dịch icon không tồn tại (`ReceiptReviewScreen.kt`):** `Icons.Outlined.Sparkles` không có trong Material Icons mặc định → đã thay bằng `Icons.Default.AutoAwesome`.
2. **Xung đột overload `items` trong `LazyColumn` (`SnapInboxScreen.kt`):** Tham số `items: List<SnapInboxItem>` gây xung đột khi gọi `items(...)` trong `LazyColumn` → đã thay bằng vòng lặp `forEach { item(key = ...) { ... } }` rõ ràng, giữ nguyên khóa `key` hiệu quả.
3. **Cô lập cache khi đăng xuất (`AuthSessionStore.kt`):** Bổ sung `SmartSnapSessionDraftCache.clearAll()` và `SnapInboxEvents.notifyChanged()` vào `clear()` và `clearForLogout()` để đảm bảo chuyển tài khoản hoặc đăng xuất không bao giờ để sót dữ liệu nháp trong RAM.

---

## 5. KẾT LUẬN CUỐI CÙNG

**Verdict:** **`SS-02 CONDITIONAL-PASS`**

- Toàn bộ kiến trúc, giao diện, lưu trữ riêng tư, bộ xử lý Quick Scan on-device, Price Intelligence, Snap Inbox tách biệt tài khoản, hợp đồng xác nhận giao dịch SS-02P và 40/40 unit test trọng tâm đều hoàn thiện và vượt qua kiểm tra biên dịch/build `:app:assembleDebug`.
- Điều kiện để nâng cấp lên hoàn tất nghiệm thu vận hành thực tế (`SS-02 FULL-PASS`): thực hiện chạy UI instrumentation test (`Group6BCameraOcrUiTest`, `Group7ARealCameraOcrE2eTest`) và đo hiệu năng ML Kit / CameraX trực tiếp trên thiết bị Android vật lý hoặc emulator có camera ở bước QA thiết bị (SS-06).
