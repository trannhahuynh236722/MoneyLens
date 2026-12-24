# BÁO CÁO ĐÁNH GIÁ CHẤT LƯỢNG HYBRID AI & LỰA CHỌN MODEL — SS-03 V2.3

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Previous Gate:** `REAL GEMINI SMOKE TEST PASS` (SS-03 V2.2 — 3 lượt gọi Gemini thật thành công trên `gemini-3.5-flash-lite`)  
**Verdict:** **`CONDITIONAL-PASS — ADDITIONAL REAL IMAGE EVALUATION REQUIRED`**

---

## 1. Tóm tắt điều hành (Executive Summary)

- **Kiểm tra tập dữ liệu thực tế:** Manifest `docs/evaluation/ss03-v2-1-product-eval-manifest.json` chỉ chứa **24 mẫu text/metadata fixture** (`rawOcrText`, `barcodes`, `imageLabels`), **0/12 ảnh chụp sản phẩm thực tế** (thiếu 4 ảnh `KNOWN_IN_MEMORY` và 8 ảnh `UNSEEN_NEW_PRODUCT`). Ngoài ra, môi trường hiện tại chưa có thiết bị Android/emulator đang kết nối (`adb devices` trống) để chạy ML Kit trên ảnh thật.
- **Bảo toàn ngân sách & Zero-Cost:** Không tự tạo ảnh AI/synthetic để giả lập ảnh camera thực tế; **0/16 lượt gọi Gemini thật mới** được tiêu thụ trong SS-03 V2.3 (bảo toàn toàn bộ hạn mức `8` Flash-Lite + `8` Flash cho tập 12 ảnh chụp thật khi được bổ sung).
- **Bảo mật Runtime:** Đã chuyển API Key từ Windows User Environment Variable sang lưu trữ mã hóa **Windows DPAPI** (`%LOCALAPPDATA%\MoneyLens\gemini-api-key.dpapi`), xóa biến plaintext ở User scope sau khi kiểm chứng SHA-256 round-trip, và bổ sung wrapper process-scoped [with-qa-gemini-secret.ps1](file:///D:/doan2/backend/with-qa-gemini-secret.ps1).
- **Cải tiến có mục tiêu (Task G):** Đã gia cố `systemInstruction` trong [GeminiDeepAnalysisProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/GeminiDeepAnalysisProvider.java#L181-L190) để chuẩn hóa tiếng Việt có dấu, tách `packageSize` / `packageUnit`, không suy đoán giá, và không coi generic label là verified SKU.

---

## 2. Kiểm chứng Bảo mật, Billing & Quota thực tế (Task C & D)

| Hạng mục | Trạng thái xác minh | Chi tiết thực tế |
|---|---|---|
| **Google Cloud Auth** | PASS | `nhahuynh2518@gmail.com` (phiên `gcloud` hợp lệ, không xuất access token) |
| **Project & API Key** | PASS (tái sử dụng) | `moneylens-smartsnap` / key `MoneyLens Backend SmartSnap QA` giới hạn `generativelanguage.googleapis.com` |
| **Cloud Billing** | PASS (Disabled) | `billingEnabled: false`, `billingAccountName: ''` |
| **Secret Storage** | PASS (DPAPI + Process-scoped) | Lưu mã hóa DPAPI tại `%LOCALAPPDATA%\MoneyLens\gemini-api-key.dpapi`; đã xóa plaintext User env var |
| **Quota `gemini-3.5-flash-lite`** | VERIFIED | `15 RPM`, `250,000 TPM`, `500 RPD` (còn **497 RPD** sau 3 lượt SS-03 V2.2) |
| **Quota `gemini-3.8-flash`** | VERIFIED | `5 RPM`, `250,000 TPM`, `20 RPD` (còn **20 RPD**) |
| **Lượt gọi mới trong SS-03 V2.3** | **0 / 16** | `0/8` (`gemini-3.5-flash-lite`), `0/8` (`gemini-3.8-flash`) |
| **Production Flags & Live DB** | SAFE | `hybrid.enabled=false`, `provider-mode=DISABLED`; `127.0.0.1:3306/moneylens_db` không bị đụng chạm |

---

## 3. Kiểm toán Tập dữ liệu & Ground Truth (Task A & B)

- **Kiểm toán `ss03-v2-1-product-eval-manifest.json`:** 24 mẫu (`8 KNOWN_IN_MEMORY`, `16 UNSEEN_NEW_PRODUCT`) đều là text/metadata fixture.
- **Số ảnh chụp thực tế hiện có trong workspace:** **0 / 12** (thiếu **12 ảnh**: 4 ảnh sản phẩm đã học + 8 ảnh sản phẩm mới/khó).
- **Schema Ground Truth chuẩn hóa:** Đã tạo [ss03-v2-3-ground-truth-manifest.json](file:///D:/doan2/docs/evaluation/ss03-v2-3-ground-truth-manifest.json) với đủ 15 trường bắt buộc (`imageId`, `imagePath`, `sha256`, `sourceProvenance`, `productIdentity`, `productName`, `brand`, `variant`, `packageSize`, `packageUnit`, `barcode`, `category`, `group`, `imageDifficulty`, `privacyApprovalStatus`) và cơ chế allowlist `approvedHashes`.

---

## 4. So sánh 4 Pipeline & Bằng chứng Thực nghiệm (Task E & F)

| Pipeline | Model / Engine | Trạng thái trên 12 ảnh camera thật | Kết quả đã kiểm chứng trên JVM / Smoke |
|---|---|---|---|
| **Pipeline A — Quick Scan Only** | `ImagePreprocessor` + ML Kit (OCR, Barcode, Labeling) | **`NOT VERIFIED`** (thiếu 12 ảnh thật & không có Android emulator/device) | Logic tiền xử lý/parser đã kiểm chứng qua Android unit tests ở V2.1 |
| **Pipeline B — Quick Scan + Product Memory** | Quick Scan + `ProductMemoryRepository` + `SmartResultFusion` | **`NOT VERIFIED` trên ảnh thật** (thiếu ảnh thật & Android runtime) | **PASS** ở mức repository/fusion trên JVM (`ProductMemoryRepositoryTest`: 5/5 PASS; `HybridRecognitionAndFusionTest`: 3/3 PASS) |
| **Pipeline C — Hybrid + Flash-Lite** | `HybridAnalysisOrchestrator` + `gemini-3.5-flash-lite` | **`PENDING_REAL_IMAGES`** (`0/8` lượt V2.3) | SS-03 V2.2 đã ghi nhận 3/3 lượt gọi thật thành công trên nhãn synthetic (1774–4288 ms; 1270–1271 input tokens; 198–232 output tokens) |
| **Pipeline D — Hybrid + Flash** | `HybridAnalysisOrchestrator` + `gemini-3.8-flash` | **`PENDING_REAL_IMAGES`** (`0/8` lượt V2.3) | Chưa có lượt gọi thật nào; sẵn sàng chạy đối chứng qua [SmartSnapV23BenchmarkRunnerTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapV23BenchmarkRunnerTest.java) |

File xuất học thuật đã tạo:
- [ss03-v2-3-benchmark-results.csv](file:///D:/doan2/docs/evaluation/ss03-v2-3-benchmark-results.csv)
- [ss03-v2-3-benchmark-results.json](file:///D:/doan2/docs/evaluation/ss03-v2-3-benchmark-results.json)

---

## 5. Phân tích lỗi & Cải tiến đã thực hiện (Task G)

Từ 3 lượt gọi thật ở SS-03 V2.2 trên nhãn synthetic:
1. **Thiếu dấu tiếng Việt & tách đơn vị chưa triệt để:** Lượt 1 trả `product='Sua Tuoi It Duong'` và chỉ trả `size='180'`.
2. **Cải tiến đã áp dụng trong [GeminiDeepAnalysisProvider.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/GeminiDeepAnalysisProvider.java#L181-L190):**
   - Bắt buộc `observedText[]` chỉ ghi chữ thực sự nhìn thấy.
   - Chuẩn hóa `productName` và `variant` bằng tiếng Việt có dấu chuẩn khi nhận diện rõ từ bao bì.
   - Tách rõ `packageSize` (chỉ phần số) và `packageUnit` (chỉ đơn vị như `ml`, `L`, `g`, `kg`).
   - Trả `null` khi không chắc chắn và **không coi generic label** (`Drink`, `Bottle`, `Food`, `Can`) là verified SKU.
   - Giữ `visiblePriceEvidence=null` nếu không có nhãn giá in rõ trong ảnh.
   - *Lưu ý phương pháp luận:* Thay đổi này được kiểm chứng hợp đồng qua `SmartSnapHybridControllerTest`, `StructuredResponseValidatorTest` và `SmartSnapV23BenchmarkRunnerTest` (**7/7 PASS**); hiệu quả nhận diện thực tế cần đánh giá lại trên tập 12 ảnh camera độc lập.

---

## 6. Kiểm chứng Product Memory Demo (Task I — Mức Repository/Service)

Kiểm chứng trực tiếp qua `.\gradlew.bat :app:testDebugUnitTest --tests "com.moneylens.app.smartsnap.ProductMemoryRepositoryTest" --tests "com.moneylens.app.smartsnap.HybridRecognitionAndFusionTest"`:
- **`ProductMemoryRepositoryTest` (5/5 PASS):**
  - Lưu giao dịch đã xác nhận (`Vinamilk` `Ít đường` `180ml`, `8,000đ` -> `10,000đ`), khởi tạo lại repository mới vẫn nhận diện lại (`ExactMatch`), gợi ý giá gần nhất (`10,000đ`) & trung bình (`9,000đ`).
  - Phân biệt xung đột dung tích (`180ml` vs `1L`) và hương vị (`Ít đường` vs `Không đường`) -> trả `AmbiguousCandidates` thay vì ghi đè mù.
  - Từ chối từ khóa chung chung/brand-only (`anti false match`), cô lập chặt theo `accountKey`.
- **`HybridRecognitionAndFusionTest` (3/3 PASS):**
  - Kiểm chứng fusion kết quả Hybrid (dạng phản hồi tương đương lượt Gemini SS-03 V2.2 — **replay hợp đồng, không phải lượt gọi Gemini mới**), bảo vệ `userEditedFields` & không tự ghi giao dịch.
  - Xác nhận ảnh mờ bị chặn gọi Cloud; ảnh lặp lại có bộ nhớ mạnh bỏ qua gọi Gemini (`cloud calls avoided`).
- **Phạm vi:** Đây là kiểm chứng mức **repository/service trên JVM**, chưa phải full Android UI E2E trên camera thật.

---

## 7. Đề xuất Model & Định hướng SS-04 (Task H & 14)

- **Khuyến nghị tạm thời (Provisional):** `gemini-3.5-flash-lite` (`thinkingLevel=minimal`) làm **model chính**, dựa trên lợi thế quota Free Tier vượt trội (`15 RPM / 500 RPD` so với `5 RPM / 20 RPD` của `gemini-3.8-flash`) và độ trễ ổn định trong smoke test V2.2 (`1774–4288 ms`).
- **Giới hạn còn lại & Điều kiện chuyển `SS-03 V2.3 BENCHMARK-PASS — READY FOR SS-04`:**
  1. Bổ sung **12 ảnh chụp sản phẩm bán lẻ Việt Nam thực tế** (4 đã học + 8 mới/khó, không PII/hóa đơn) vào [ss03-v2-3-ground-truth-manifest.json](file:///D:/doan2/docs/evaluation/ss03-v2-3-ground-truth-manifest.json) kèm SHA-256 trong `approvedHashes`.
  2. Kết nối Android device/emulator để chạy Pipeline A & B bằng ML Kit thật trên 12 ảnh.
  3. Chạy [SmartSnapV23BenchmarkRunnerTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapV23BenchmarkRunnerTest.java) với ngân sách 16 lượt gọi còn nguyên vẹn (`8` Flash-Lite + `8` Flash) để chốt lựa chọn model cuối cùng và thiết kế baseline cho **Custom ML / Smart Basket / Smart Receipt (SS-04)**.
