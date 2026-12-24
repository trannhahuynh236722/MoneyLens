# BÁO CÁO NGHIỆM THU SS-03 V2.1 — SẴN SÀNG KÍCH HOẠT GEMINI THẬT & TÍCH HỢP CÓ MỤC TIÊU

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Trạng thái cấu hình hiện tại:** `moneylens.smartsnap.hybrid.enabled=false`, `provider-mode=DISABLED` (an toàn, zero-cost, chưa gọi Google Gemini thật)  
**Kết luận (Verdict):** **`READY FOR CONTROLLED REAL GEMINI SMOKE TEST`**

---

## 1. Tóm tắt kết quả kiểm chứng tự động (Verified After Final Edits)

| Hạng mục kiểm chứng | Lệnh thực thi | Kết quả thực tế |
|---|---|---|
| **Backend Smart Snap + MariaDB 10.4.32 Container (Task A–C)** | `.\mvnw.cmd -o test "-Dtest=SmartSnapHybridMariaDbIntegrationTest,CloudPrivacySanitizerTest,ProviderBudgetGuardTest,HybridAnalysisOrchestratorTest,SmartSnapHybridControllerTest,StructuredResponseValidatorTest,SmartSnapCreditServiceUnitTest,SmartSnapRequestFingerprintTest,SmartSnapScanTransactionServiceUnitTest,SmartSnapScanTransactionFingerprintTest" "-Dmoneylens.mariadb.qa=true"` (tại `D:\doan2\backend`) | **45/45 PASS** (`Failures: 0, Errors: 0, Skipped: 0`, Docker Desktop `mariadb:10.4.32` Testcontainer) |
| **Backend Package Build** | `.\mvnw.cmd -o clean package "-DskipTests"` (tại `D:\doan2\backend`) | **BUILD SUCCESS** (`moneylens-backend-0.0.1-SNAPSHOT.jar`) |
| **Android Smart Snap Unit Tests (Task B, F)** | `.\gradlew.bat :app:testDebugUnitTest --tests "com.moneylens.app.smartsnap.*"` | **43/43 PASS** (bao gồm `CloudPrivacyAndHybridRepoTest`, `HybridEvaluationRunnerTest` trên manifest 24 mẫu, `ProductMemoryRepositoryTest`, `SmartSnapConfirmRepositoryTest`, `SmartSnapQuickScanUnitTest`, `SnapInboxStoreTest`, `TransactionMediaRepositoryTest`, `AndroidBackupPrivacyTest`, `HybridRecognitionAndFusionTest`) |
| **Android Debug APK Build** | `.\gradlew.bat :app:assembleDebug` | **BUILD SUCCESSFUL** |

---

## 2. Chi tiết triển khai theo từng Task

### Task A (P0) — Kiểm chứng MariaDB 10.4.32 cô lập & Độ bền giao dịch
- **DDL dự kiến (vẫn nằm trong `/* ... */` chưa chạy lên DB thật):** [smart-snap-hybrid-ai.up.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed) bổ sung `client_request_id`, `dispatch_status ENUM('DISPATCHING','SUCCEEDED','FAILED','UNCERTAIN')`, `lease_expires_at`, index `idx_ss_dispatch_status_lease` trên `smart_snap_provider_dispatches`, và `client_request_id`, `crop_sha256`, `privacy_notice_version`, constraint `chk_ss_consent_crop_sha` trên `smart_snap_processing_consents`.
- **Kiểm thử tích hợp MariaDB 10.4.32 (`SmartSnapHybridMariaDbIntegrationTest`):**
  - Chạy chu trình **`UP -> DOWN -> UP`** cùng schema `auth-users-contract`, `snaps`, `transactions`, `smart-snap-tx-link`, `smart-snap-credits`.
  - Xác minh đầy đủ 8 kịch bản: (1–2) reserve/commit credit + ghi audit consent/dispatch; (3) idempotency replay & `409 IDEMPOTENCY_PAYLOAD_MISMATCH`; (4) đọc lại quota bền vững sau khi khởi tạo store/guard mới; (5) 6 luồng đồng thời tôn trọng giới hạn nguyên tử `maxConcurrentCalls=2` & `projectRpmLimit=3`; (6) crash recovery thu hồi credit hết hạn & slot `DISPATCHING` kẹt -> `UNCERTAIN`; (7) phản hồi muộn sau khi hết lease hoàn credit người dùng nhưng **không hoàn** RPM/RPD provider; (8) cô lập cross-account, chặn `DRAFT_OWNERSHIP_VIOLATION` & kiểm tra hợp đồng `ProviderMode.GEMINI` qua HTTP Mock loopback.
- **Lỗi concurrency thực tế được phát hiện & khắc phục trong QA:** Khi chạy 6 luồng đồng thời trên InnoDB 10.4.32, `INSERT IGNORE` cùng `SELECT ... FOR UPDATE` trong transaction gây deadlock nâng cấp S-lock -> X-lock. Đã sửa trong [`AdaptiveProviderBudgetStore`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProviderBudgetStore.java#L112) bằng `synchronized (dbRowInitLock)` pre-transaction row initialization, `TransactionTemplate(ISOLATION_READ_COMMITTED)`, và `UPDATE` trực tiếp trong `finishDispatchInDb`.

### Task B — Gia cố bảo mật & quyền riêng tư đầu-cuối (Cloud Privacy Hardening)
- **Backend:**
  - [`CloudPrivacySanitizer`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/CloudPrivacySanitizer.java): Kiểm tra độ dài chuỗi Base64 **trước khi giải mã**, kiểm tra magic format JPEG/PNG (từ chối WebP/dữ liệu lạ), dùng `ImageIO.setUseCache(false)` + `ImageReader` kiểm tra kích thước (`<= 2048x2048`, `<= 4,194,304 px`) trước khi giải mã pixel để chặn decompression bomb, và vẽ lại ảnh vào `BufferedImage.TYPE_INT_RGB` mới không còn EXIF/GPS/XMP/IPTC/comment.
  - [`ProcessingConsentService`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProcessingConsentService.java) & [`HybridAnalyzeRequest`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/dto/HybridAnalyzeRequest.java): Ràng buộc `cropSha256`, `privacyNoticeVersion = "2026-12-v1"`, `clientRequestId` (bắt buộc ở chế độ `GEMINI`).
- **Android:**
  - [`CloudImageCropPreparer`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/CloudImageCropPreparer.kt): Chặn raw bitmap > `12000x12000` / `64MP` trước giải mã, tính `cropSha256` từ `jpegBytes` sạch EXIF/GPS.
  - [`QuickScanEngine.inspectCroppedBitmapForPrivacy`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L146-L153): Chạy ML Kit OCR & Barcode trực tiếp trên **bitmap đã cắt** (không dùng OCR cũ của toàn khung ảnh).
  - [`HybridCloudAnalysisRepository`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridCloudAnalysisRepository.kt): Kiểm tra `privacyNoticeVersion`, xác minh khớp `cropSha256` với payload Base64, truyền `clientRequestId`.
  - [`ReceiptReviewScreen`](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt): Kiểm tra quyền sở hữu draft theo `accountKey`, tự động **xóa đồng ý (reset 3 checkbox)** mỗi khi đổi vùng cắt, chỉ mở khóa nút gửi khi `croppedPrivacyInspection` an toàn, và hiển thị rõ ràng rằng bộ lọc tự động không thay thế việc người dùng tự kiểm tra ảnh cắt (không khẳng định độ chính xác PII 100%).

### Task C — Fail-Closed Real Provider, Durable State & RPD Pacific Time
- [`ProviderBudgetStore`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProviderBudgetStore.java): Chế độ `ProviderMode.GEMINI` **fail closed (HTTP `503 HYBRID_DB_PERSISTENCE_UNAVAILABLE`)** nếu thiếu bảng MariaDB — không bao giờ fallback về bộ nhớ RAM hay file local.
- Ghi trạng thái bền vững **`DISPATCHING`** + `lease_expires_at` **trước** khi gọi HTTP ra ngoài; tự động thu hồi slot khi khởi động (`ApplicationReadyEvent`) hoặc trong `tryReserveInDb`.
- Reset RPD hằng ngày theo múi giờ **`America/Los_Angeles`** (Midnight Pacific Time).
- Ước lượng token tách rời khỏi kích thước byte JPEG (`estimatedTokensPerImage + maxOutputTokens`), hỗ trợ `thinkingConfig` (`thinkingLevel`, `includeThoughts: false`), cộng `thoughtsTokenCount` vào thống kê output token, kẹp hạn mức theo model (`gemini-3.5-flash-lite`: 15 RPM / 500 RPD; `gemini-3.8-flash`: 5 RPM / 20 RPD).
- Hiển thị cảnh báo **`CẢNH BÁO QA: FAKE_QA`** rõ ràng trong cả Backend status và Android `ModalBottomSheet` khi chạy chế độ mô phỏng.

### Task D & Task E — Đối chiếu tài liệu Google Gemini chính thức & Hướng dẫn Windows
- Tham chiếu chính thức từ `ai.google.dev` (cập nhật 06/12/2026):
  - `gemini-3.5-flash-lite`: Free Tier **15 RPM / 250,000 TPM / 500 RPD**, hỗ trợ `thinkingLevel` (`minimal`, `low`, `medium`, `high`). Phù hợp làm **model chính**.
  - `gemini-3.8-flash`: Free Tier **5 RPM / 250,000 TPM / 20 RPD**, hỗ trợ `thinkingLevel` (`low`, `medium`, `high` — **không hỗ trợ `minimal`**). Chỉ phù hợp làm **model dự phòng / so sánh**.
  - `gemini-2.5-flash`: Đã deprecated, tự định tuyến sang `gemini-3.5-flash-lite`.
- Tài liệu hướng dẫn chi tiết cho chủ dự án trên Windows: [SS-03-V2-1-gemini-free-tier-windows-setup.md](file:///D:/doan2/docs/guides/SS-03-V2-1-gemini-free-tier-windows-setup.md).

### Task F — Bộ dữ liệu 24 mẫu sản phẩm & Pipeline đánh giá 4 chế độ
- Manifest công khai không nhạy cảm: [ss03-v2-1-product-eval-manifest.json](file:///D:/doan2/docs/evaluation/ss03-v2-1-product-eval-manifest.json) và [README.md](file:///D:/doan2/docs/evaluation/README.md) gồm **24 mẫu sản phẩm bán lẻ Việt Nam**:
  - **`KNOWN_IN_MEMORY` (8 mẫu):** Sản phẩm đã từng lưu trong Product Memory — đánh giá tái nhận diện nhanh trên thiết bị & tránh gọi AI Cloud (`8/8` cloud calls avoided).
  - **`UNSEEN_NEW_PRODUCT` (16 mẫu):** Sản phẩm mới, bao gồm cùng thương hiệu khác dung tích (`180ml`/`1L`, `80g`/`117g`, `80g`/`150g`, `320ml`/`1.5L`), cùng thương hiệu khác hương vị, góc chụp nghiêng/một phần chữ, mã vạch đọc được vs không đọc được.
- [`HybridEvaluationRunner`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridEvaluationRunner.kt) hỗ trợ đủ 4 pipeline (`QUICK_SCAN_ONLY`, `QUICK_SCAN_PLUS_PRODUCT_MEMORY`, `HYBRID_GEMINI_FLASH_LITE`, `HYBRID_GEMINI_FLASH`) và gắn nhãn mặc định **`PENDING_REAL_PROVIDER`** cho nhánh Gemini thật — tuyệt đối không báo cáo đầu ra mô phỏng thành độ chính xác Google Gemini thật.

---

## 3. Giới hạn & Cam kết tuân thủ
- **Database thật (`127.0.0.1:3306/moneylens_db`):** Không bị đụng chạm (vẫn nguyên 29 bảng, không migration, không thay đổi grant/password/backup/restore).
- **Google Gemini API thật & Cloud Billing:** Chưa thực hiện bất kỳ cuộc gọi thật nào; chưa bật Cloud Billing; không lưu API key trong mã nguồn hoặc cấu hình Git.
- **Độ chính xác Gemini thật:** Chưa đo lường thực tế (đang ở trạng thái `PENDING_REAL_PROVIDER`, chờ chủ dự án tự cấp key Free Tier và chạy smoke test theo hướng dẫn ở Task E).
- **Phạm vi SS-04:** Không triển khai thu thập dataset/fine-tuning trong giai đoạn này.
