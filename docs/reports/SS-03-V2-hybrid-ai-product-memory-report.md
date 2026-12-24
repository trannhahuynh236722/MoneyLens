# BÁO CÁO TRIỂN KHAI SS-03 V2 — HYBRID AI & INTELLIGENT PRODUCT RECOGNITION
**Ngày:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Trạng thái tổng kết:** `SS-03 V2 DEV-READY — REAL PROVIDER ACTIVATION PENDING`

---

## 1. Tóm tắt điều hành (Executive Summary)

Giai đoạn **SS-03 V2** đã chuyển đổi hoàn chỉnh MoneyLens thành hệ thống **Hybrid AI Personal Finance Assistant** ưu tiên trình diễn bảo vệ đồ án và trải nghiệm thực tế:
- **AI Cục bộ (On-Device Quick Scan + Bộ nhớ sản phẩm cá nhân):** Nhận diện tức thời bằng ML Kit (OCR, Barcode, Image Labeling), bóc tách thương hiệu/biến thể/quy cách (`180ml`, `1L`, `500g`, `75g`, `Ít đường`, `Không đường`...) và tự học **chỉ từ giao dịch đã được người dùng xác nhận** (*Learn Once, Recognize Again*).
- **Price Memory so sánh theo quy cách:** Ngăn lỗi áp giá `180ml` sang `1L` nhờ chuẩn hóa đơn vị (`VOLUME` / `WEIGHT` / `COUNT`), hiển thị giá gần nhất, trung bình lịch sử, cửa hàng và ngày mua.
- **Hybrid AI Gateway (Backend-Mediated Gemini Free Tier, Zero-Cost `0 VND`):** Chỉ gọi Cloud khi thực sự cần (sản phẩm chưa nhận diện rõ hoặc mơ hồ biến thể/dung tích), sau khi **người dùng xem trước vùng ảnh đã cắt (đã xóa EXIF/GPS)** và **xác nhận đồng ý + đủ 18 tuổi** (tách biệt hoàn toàn khỏi SS-04).
- **An toàn tài chính & DB thật:** Không chạm vào 29 bảng của `moneylens_db`, mọi cờ Cloud mặc định `false` / `DISABLED`, không nhúng API key, không bật billing, không chặn lưu giao dịch thủ công khi offline/503/429.

---

## 2. Phân loại mức độ xác thực (Verification Labels)

| Thành phần | Trạng thái xác thực | Ghi chú chi tiết |
| :--- | :--- | :--- |
| Bộ nhớ sản phẩm (`ProductMemoryRepository`) & Price Memory | `VERIFIED WITH LOCAL AI` | 5/5 test lưu/đọc qua restart, cách ly `accountKey`, xung đột `180ml`/`1L`, sửa/xóa |
| Hybrid Routing Engine & Result Fusion | `VERIFIED WITH LOCAL AI` & `VERIFIED WITH FAKE PROVIDER` | 3/3 test routing + bảo vệ `userEditedFields` + khóa `OUTCOME_UNKNOWN` |
| Cloud Privacy Sanitizer & Crop Preparer | `VERIFIED WITH LOCAL AI` | Kiểm thử chặn VietQR, thẻ, CCCD, OTP, email, hóa đơn đầy đủ, prompt injection |
| Backend Hybrid AI Gateway (`SmartSnapHybridController` + `HybridAnalysisOrchestrator`) | `VERIFIED WITH FAKE PROVIDER` | 15/15 test unit & MockMvc (`FakeGeminiProvider`, `ProviderBudgetGuard`, `CloudPrivacySanitizer`, `StructuredResponseValidator`) |
| Android Hybrid Cloud Repository | `VERIFIED WITH FAKE PROVIDER` | 3/3 test với `FakeHybridApi` (consent/age18 fail-closed, 503/429/IO fallback, 0 retry POST) |
| Phase O Evaluation Benchmark (`HybridEvaluationRunner`) | `VERIFIED WITH LOCAL AI` & `VERIFIED WITH FAKE PROVIDER` | Chạy thật qua 6 case (3 repeat + 3 unseen); đo bằng Local + `FAKE_QA` |
| Giao diện Compose (`ReceiptReviewScreen`, `AiConfirmationScreen`, `SnapInboxScreen`, `BuddyStatusCard`) | `IMPLEMENTED` + Compile/Build `PASS` | Đã tích hợp đầy đủ và build APK Debug thành công |
| Live Google Gemini API (`GEMINI_FREE_TIER`) | `NOT VERIFIED` (Chưa kích hoạt key thật) | Cố ý tắt theo chính sách an toàn zero-cost; chờ duyệt cấp key qua biến môi trường |
| SQL Migration `smart-snap-hybrid-ai` trên `moneylens_db` | `NOT VERIFIED` trên DB thật (Inert Proposal) | Đã tạo `preflight`, `up.sql.proposed`, `down.sql.proposed`, `SmartSnapHybridMariaDbIntegrationTest` (opt-in) |

---

## 3. Kiến trúc Hybrid AI & Luồng định tuyến (Smart Routing State Machine)

```text
[Ảnh chụp / Thư viện]
   │
   ▼
[ImagePreprocessor + QuickScanEngine (On-Device ML Kit)]
   ├─ Chất lượng kém (mờ/tối) ──────────────────► [IMAGE_QUALITY_INSUFFICIENT] ──► Chặn Cloud, gợi ý chụp lại
   ├─ Chế độ Hóa đơn (RECEIPT) ─────────────────► [Quick Scan Hóa đơn cục bộ] ──► Không gửi hóa đơn đầy đủ lên Cloud
   └─ Chế độ Sản phẩm (PRODUCT / BARCODE)
         │
         ▼
   [ProductMemoryRepository (accountKey-scoped)]
         ├─ Khớp chắc chắn + đúng quy cách ────► [IDENTIFIED] ──► Bỏ qua Gemini (0đ, 0 Cloud call)
         ├─ Khác dung tích/biến thể (180ml/1L) ─► [AMBIGUOUS] ──► Hiện chip chọn ứng viên / gợi ý hỏi Buddy AI Online
         └─ Thiếu tên/nhãn chung/chưa rõ ──────► [PARTIALLY_IDENTIFIED / UNKNOWN]
                                                       │
                                                       ▼ (Nếu user chọn "Hỏi Buddy kiểm tra kỹ hơn" + Privacy OK)
                                             [Crop Preview + Explicit Consent & Age >= 18]
                                                       │
                                                       ▼
                                             [Backend /api/v1/smart-snap/hybrid-analyze]
                                                       ├─Thành công ──► [SmartResultFusion] (Giữ userEditedFields)
                                                       └─503/429/Offline ──► Fallback sạch về AI cục bộ
```

---

## 4. Thay đổi trên Backend (`D:\doan2\backend`)

### 4.1. Đề xuất Migration DB (Inert — Chưa áp dụng lên `moneylens_db`)
- [README.md](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/README.md) (kèm **Bounded Demo Account Quota Policy**)
- [smart-snap-hybrid-ai.preflight.readonly.sql](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.preflight.readonly.sql)
- [smart-snap-hybrid-ai.up.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed) (`smart_snap_provider_usage_windows`, `smart_snap_provider_dispatches`, `smart_snap_processing_consents`)
- [smart-snap-hybrid-ai.down.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.down.sql.proposed)

### 4.2. Hybrid AI Gateway Package (`com.moneylens.backend.smartsnap.hybrid`)
- Cấu hình an toàn trong [application.properties](file:///D:/doan2/backend/src/main/resources/application.properties):
  - `moneylens.smartsnap.hybrid.enabled=false`
  - `moneylens.smartsnap.hybrid.provider-mode=DISABLED`
  - `moneylens.smartsnap.hybrid.api-key=${MONEYLENS_GEMINI_API_KEY:}`
  - `moneylens.smartsnap.hybrid.model-name=gemini-3.5-flash-lite`
  - `moneylens.smartsnap.hybrid.allow-groundings=false`
- Các thành phần lõi:
  - [SmartSnapHybridProperties.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapHybridProperties.java) & [SmartSnapHybridConfig.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapHybridConfig.java)
  - [CloudPrivacySanitizer.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/CloudPrivacySanitizer.java): Kiểm tra fail-closed (chặn thẻ ngân hàng, STK, VietQR/EMVCo `000201...`, CCCD/SĐT, email, JWT, OTP, hóa đơn đầy đủ, prompt injection) và cắt bỏ toàn bộ JPEG EXIF/GPS/APPn/COM segment.
  - [ProcessingConsentService.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProcessingConsentService.java): Bắt buộc `cloudConsentAccepted`, `cropPreviewConfirmed`, `privacyNoticeAcknowledged`, `age18Confirmed`, `regionNotEeaUkChConfirmed`, và từ chối nếu `trainingConsentIncluded = true`.
  - [ProviderBudgetGuard.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProviderBudgetGuard.java) & [ProviderBudgetStore.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/ProviderBudgetStore.java): Bảo vệ hạn mức RPM/TPM/RPD dự án + giới hạn ngày theo tài khoản + cooldown khi `429`, bền vững qua restart (file atomic khi chưa deploy bảng SQL, và JDBC khi bảng tồn tại).
  - [DeepAnalysisProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/DeepAnalysisProvider.java), [DisabledDeepAnalysisProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/DisabledDeepAnalysisProvider.java), [FakeGeminiProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/FakeGeminiProvider.java), [GeminiDeepAnalysisProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/GeminiDeepAnalysisProvider.java) (gửi key qua header `x-goog-api-key`, 0 tools/grounding, không retry tự động, không fallback sang paid model).
  - [StructuredResponseValidator.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/StructuredResponseValidator.java) & [HybridAnalysisOrchestrator.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/HybridAnalysisOrchestrator.java) (tách transaction DB reserve/settle khỏi HTTP call tới provider, hoàn credit ngay khi `429`/timeout/error).
  - [SmartSnapHybridController.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapHybridController.java): `GET /api/v1/smart-snap/hybrid-status`, `POST /api/v1/smart-snap/hybrid-analyze` (`Cache-Control: no-store`, hỗ trợ `Idempotency-Key`).

---

## 5. Thay đổi trên Android (`D:\doan2\app`)

### 5.1. Data & Hybrid AI Core (`app/src/main/java/com/moneylens/app/data/...`)
- [HybridModels.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridModels.kt): `HybridRecognitionState`, `FieldProvenance`, `PackageUnitFamily`, `UnitComparisonResult`, `CropRegionNormalized`, `CloudEligibilityDecision`, `GeminiStructuredOutputDto`, `CloudConsentAttestation` và các interface mở rộng tương lai cho SS-04 / SS-05 / SS-05A / SS-05B (mặc định tắt).
- [SmartSnapModels.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapModels.kt): Mở rộng tương thích ngược `SnapDraftResult` với `productBrand`, `productVariant`, `packageSize`, `packageUnit`, `hybridState`, `fieldProvenance`, `matchedMemoryId`, `cloudProviderType`.
- [ProductScanParser.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductScanParser.kt) & [QuickScanEngine.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt): Nhận diện thương hiệu, biến thể (`Ít đường`, `Không đường`, `Tôm chua cay`...), chuẩn hóa quy cách/dung tích (`180ml`, `1L`, `500g`, `75g`, `12 gói`...), tách biệt rõ khỏi hạn sử dụng (`HSD`/`EXP`) và giá.
- [ProductMemoryRepository.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductMemoryRepository.kt): Lưu bền vững tại `filesDir/smart_snap/product_memory_v1.json` (tự động loại khỏi Cloud Backup & Device Transfer theo `backup_rules.xml` & `data_extraction_rules.xml`), cách ly theo `accountKey`, xóa cache RAM trong [AuthSessionStore.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/auth/AuthSessionStore.kt) khi đăng xuất, chống khớp sai từ khóa chung/thương hiệu đơn lẻ, phát hiện xung đột `180ml` vs `1L`.
- [PriceIntelligenceEngine.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/PriceIntelligenceEngine.kt): Bổ sung `comparePackageSizes` & `resolveForHybridProduct` (ưu tiên `VISIBLE_PRICE` > `PERSONAL_HISTORY`, từ chối tự áp giá khi khác kích cỡ).
- [HybridRecognitionEngine.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridRecognitionEngine.kt) & [SmartResultFusion.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartResultFusion.kt): Định tuyến thông minh, kết hợp kết quả Quick Scan + Memory + Gemini, bảo vệ tuyệt đối `userEditedFields` và trạng thái khóa xác nhận (`OUTCOME_UNKNOWN`, `CONFIRMING`, `MEDIA_FINALIZATION_PENDING`, `CONFIRMED`).
- [CloudImageCropPreparer.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/CloudImageCropPreparer.kt), [SmartSnapHybridDtos.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/smartsnap/SmartSnapHybridDtos.kt), [SmartSnapHybridApi.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/smartsnap/SmartSnapHybridApi.kt), [ApiClient.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/remote/ApiClient.kt), [HybridCloudAnalysisRepository.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridCloudAnalysisRepository.kt): Cắt vùng ảnh + nén JPEG sạch không EXIF/GPS (<= 900KB), kiểm tra PII/VietQR phía client trước khi mở consent, single-flight `POST` (0 auto-retry) và fallback mượt khi tắt/offline/429.
- [HybridEvaluationRunner.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridEvaluationRunner.kt): Bộ đo đánh giá thực nghiệm 3 chế độ (Quick Scan Only vs +Product Memory vs Hybrid FakeGemini).

### 5.2. UI & Lifecycle (`app/src/main/java/com/moneylens/app/ui/screens/camera/...`)
- [BuddyStatusCard.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/BuddyStatusCard.kt): Hiển thị trạng thái nhận diện Hybrid (`HybridRecognitionState`) và dòng tóm tắt Price Memory.
- [ReceiptReviewScreen.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt): Tích hợp `HybridRecognitionEngine`, hiển thị chip thương hiệu/biến thể/dung tích, bộ chọn ứng viên khi `AMBIGUOUS`, nguồn dữ liệu (`FieldProvenance`), và hộp thoại **Xem trước vùng ảnh cắt + Đồng ý Gemini Free Tier (>= 18 tuổi)**.
- [AiConfirmationScreen.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt): Chỉ ghi nhớ vào `ProductMemoryRepository.learnConfirmedPurchase(...)` **sau khi lưu/xác nhận giao dịch thành công** (không bao giờ tự học từ bản nháp hoặc trạng thái `OUTCOME_UNKNOWN`).
- [SnapInboxScreen.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/SnapInboxScreen.kt): Bổ sung nút & `ModalBottomSheet` **Bộ nhớ sản phẩm cá nhân** để người dùng xem, sửa tên/hãng/biến thể/quy cách/giá và xóa sản phẩm đã học.

---

## 6. Kết quả kiểm thử & Build đã xác minh

### 6.1. Backend Tests (`31/31 PASS`)
Lệnh chạy: `D:\doan2\backend\mvnw.cmd -o test "-Dtest=CloudPrivacySanitizerTest,StructuredResponseValidatorTest,ProviderBudgetGuardTest,HybridAnalysisOrchestratorTest,SmartSnapHybridControllerTest,SmartSnapCreditServiceUnitTest,SmartSnapScanTransactionServiceUnitTest"`

| Test Suite | Số test | Kết quả | Phạm vi xác minh |
| :--- | :---: | :---: | :--- |
| [CloudPrivacySanitizerTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/CloudPrivacySanitizerTest.java) | 3 | PASS | Chặn PII/VietQR/hóa đơn, cắt EXIF/APPn JPEG, từ chối base64/size vượt ngưỡng |
| [StructuredResponseValidatorTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/StructuredResponseValidatorTest.java) | 3 | PASS | Parse JSON schema chặt chẽ, bỏ qua markdown fence, chặn text không cấu trúc |
| [ProviderBudgetGuardTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/ProviderBudgetGuardTest.java) | 2 | PASS | Hạn mức ngày/tài khoản, cooldown 429, lưu bền vững qua restart |
| [HybridAnalysisOrchestratorTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/HybridAnalysisOrchestratorTest.java) | 4 | PASS | Replay idempotent không gọi lần 2, release credit khi 429/timeout, 0 tools |
| [SmartSnapHybridControllerTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapHybridControllerTest.java) | 3 | PASS | `401` unauth, `200` status/analyze (`Cache-Control: no-store`), `429` + `Retry-After` |
| `SmartSnapCreditServiceUnitTest` (Regression) | 9 | PASS | Không hồi quy logic credit lease/settle |
| `SmartSnapScanTransactionServiceUnitTest` (Regression) | 7 | PASS | Không hồi quy logic confirm scan transaction |

### 6.2. Android Smart Snap Unit Tests (`40/40 PASS`)
Lệnh chạy: `D:\doan2\gradlew.bat :app:testDebugUnitTest --tests "com.moneylens.app.smartsnap.*"`

| Test Suite | Số test | Kết quả | Phạm vi xác minh |
| :--- | :---: | :---: | :--- |
| [ProductMemoryRepositoryTest.kt](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/ProductMemoryRepositoryTest.kt) | 5 | PASS | Learn-once/recognize-again qua restart, xung đột `180ml`/`1L`, chống khớp sai, cách ly `accountKey`, sửa/xóa |
| [HybridRecognitionAndFusionTest.kt](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/HybridRecognitionAndFusionTest.kt) | 3 | PASS | Kịch bản DEMO 01–05, skip Gemini khi memory khớp, bảo vệ `userEditedFields` & khóa `OUTCOME_UNKNOWN` |
| [CloudPrivacyAndHybridRepoTest.kt](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/CloudPrivacyAndHybridRepoTest.kt) | 3 | PASS | Chặn PII/VietQR phía client, consent/age18 fail-closed, 503/429/IO fallback + 0 retry POST |
| [HybridEvaluationRunnerTest.kt](file:///D:/doan2/app/src/test/java/com/moneylens/app/smartsnap/HybridEvaluationRunnerTest.kt) | 1 | PASS | Đánh giá 3 pipeline trên 6 case (3 repeat + 3 unseen): `QUICK_SCAN_PLUS_PRODUCT_MEMORY` > `QUICK_SCAN_ONLY`; `HYBRID_WITH_FAKE_GEMINI` 6/6, 0 cloud call cho 3 item đã nhớ |
| `AndroidBackupPrivacyTest`, `SmartSnapConfirmRepositoryTest`, `SmartSnapQuickScanUnitTest`, `SnapInboxStoreTest`, `TransactionMediaRepositoryTest` (Regression) | 28 | PASS | Giữ nguyên toàn bộ bảo đảm SS-02 / SS-02.1 |

### 6.3. Final Builds
- **Backend Package:** `D:\doan2\backend\mvnw.cmd -o -DskipTests package` → **BUILD SUCCESS** (3.582s)
- **Android Debug APK:** `D:\doan2\gradlew.bat :app:assembleDebug` → **BUILD SUCCESSFUL** (30s)

---

## 7. Hướng dẫn kịch bản Demo bảo vệ đồ án (DEMO 01 – DEMO 05)

1. **DEMO 01 — Ảnh mờ / Thiếu sáng:** Chụp ảnh rung mờ → Buddy báo `Ảnh chưa đủ rõ`, chặn nút gửi Cloud để tiết kiệm quota, đề xuất chụp lại hoặc nhập tay.
2. **DEMO 02 — Quét lần đầu & Bộ nhớ sản phẩm (Learn Once, Recognize Again):** Quét sản phẩm mới và xác nhận lưu giao dịch → vào **Snap Inbox → Bộ nhớ sản phẩm** để xem mục vừa lưu; quét lại sản phẩm đó (kể cả không có tem giá) → Buddy nhận diện ngay từ Bộ nhớ sản phẩm, hiện giá gần nhất + cửa hàng + ngày mua, **0 lần gọi Gemini Cloud**.
3. **DEMO 03 & 04 — Phân biệt biến thể / dung tích (`180ml` vs `1L`):** Khi đã nhớ hộp `180ml` mà quét ảnh `1L` (hoặc `Không đường` vs `Ít đường`) → Hệ thống chuyển trạng thái `Có nhiều biến thể / dung tích`, **từ chối tự áp giá 180ml sang 1L**, hiển thị chip để người dùng chọn đúng.
4. **DEMO 05 — Sản phẩm khó / chưa có trong bộ nhớ + Consent Crop Preview:** Chụp món snack/bao bì thiếu chữ → Người dùng bấm **"Hỏi Buddy kiểm tra kỹ hơn"**, xem trước đúng vùng ảnh đã cắt (đã xóa EXIF/GPS), tích đủ 3 ô xác nhận (bao gồm `>= 18 tuổi`), nhận kết quả phân tích có cấu trúc trong khi mọi trường người dùng đã tự sửa trước đó vẫn được giữ nguyên. (Nếu Server tắt Gemini/offline, ứng dụng fallback mượt mà về AI cục bộ).

---

## 8. Điều kiện kích hoạt Real Gemini Provider (Chỉ khi được phê duyệt)

Hiện tại mọi cờ đều đang tắt (`enabled=false`, `provider-mode=DISABLED`, `moneylens_db` nguyên vẹn 29 bảng). Khi cần bật thử nghiệm Gemini thật cho buổi bảo vệ:
1. Kiểm tra lại quota Free Tier thực tế trên Google AI Studio cho project.
2. Áp dụng migration [smart-snap-hybrid-ai.up.sql.proposed](file:///D:/doan2/backend/docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed) (kèm backup/runbook chuẩn).
3. Cung cấp biến môi trường runtime (tuyệt đối không commit vào repo):
   - `MONEYLENS_GEMINI_API_KEY=<key>`
   - `moneylens.smartsnap.hybrid.enabled=true`
   - `moneylens.smartsnap.hybrid.provider-mode=GEMINI_FREE_TIER`
