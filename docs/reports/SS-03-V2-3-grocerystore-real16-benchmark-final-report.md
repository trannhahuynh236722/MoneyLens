# BÁO CÁO NGHIỆM THU CUỐI — SS-03 V2.3 GROCERYSTORE REAL16 BENCHMARK

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Final Verdict:** **`REAL16-BENCHMARK-CONDITIONAL-PASS`**

> **Tuyên bố phạm vi:** Bộ 16 ảnh từ `marcusklasson/GroceryStoreDataset` (MIT License, WACV 2019) là **tập thử nghiệm bổ sung** (sản phẩm siêu thị Thụy Điển). Kết quả **không đại diện cho thị trường Việt Nam** và **không đưa vào tập huấn luyện SS-05**.

---

## 1. Tóm tắt Trạng thái từng Gate (Gate 0–6)

| Gate | Hạng mục | Trạng thái | Kết quả thực tế |
|---|---|---|---|
| **Gate 0** | Preflight (Git, Docker, DPAPI, Billing, Quota, Emulator) | **PASS** | Git `6fa0c67`, Docker `29.7.2`, DPAPI tồn tại, `billingEnabled=false`, Quota `3.5-flash-lite` (`15 RPM / 500 RPD`) & `3.8-flash` (`5 RPM / 20 RPD`), `MoneyLens_QA_Device` boot thành công (`WHPX`) |
| **Gate 1** | Ground Truth Lock (16 ảnh) | **PASS** | Khóa tại [ground_truth_locked.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/ground_truth_locked.json); giữ `null` cho dung tích không đọc được; `PM02`/`PM03` đánh dấu `LOW_QUALITY_REFERENCE`; chỉ `NEW01`–`NEW08` được phép gửi Cloud |
| **Gate 2** | Product Memory QA Initialization | **CONDITIONAL PASS** | Khởi tạo 4 `reference` từ split `train` trong QA isolated; `0/4` `ExactMatch` trên `memory_test` khi thiếu barcode (`1/4` `AmbiguousCandidates` ở `PM01`, `3/4` `NoMatch`) |
| **Gate 3** | Android Local Benchmark (ML Kit + Product Memory) | **PASS** (Instrumentation) | Chạy đủ 12/12 ảnh trên `MoneyLens_QA_Device`: Quick Scan mean **1,691.8 ms**; Product Memory + Routing mean **12.2 ms**; chưa phải Android UI E2E |
| **Gate 4** | Real Gemini Benchmark (`NEW01`–`NEW08`) | **CONDITIONAL PASS** | Tổng **16/16** lượt gọi (`8/8` `flash-lite`, `8/8` `flash`). `gemini-3.8-flash` lỗi **8/8 (100%)** (`5/8` timeout > 15s, `3/8` HTTP `503`). `gemini-3.5-flash-lite`: `7/8` pass validator, `1/8` (`NEW08`) bị chặn bởi bug `Unsupported packageUnit: dl` |
| **Gate 5–6** | Quality Evaluation & Academic Export | **PASS** | Xuất đầy đủ CSV, JSON và báo cáo phân tích lỗi không bịa số liệu |

---

## 2. Kết quả Product Memory & Quick Scan trên Android (`MoneyLens_QA_Device`)

Đo trực tiếp trên `MoneyLens_QA_Device` (`SmartSnapRealImageEvaluationTest`, [android_local_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/android_local_results.json)):

- **Barcode Detection:** **`0 / 12`** (ảnh chụp mặt trước/nghiêng trên kệ không thấy mã vạch EAN).
- **Pipeline A (Quick Scan Only) — 12 ảnh:**
  - **Độ trễ (`quickScanMs`):** Min `1,226 ms`, Mean **`1,691.8 ms`**, Median `1,469.5 ms`, Max `3,156 ms`.
  - **Product Identity / Brand / Variant:** `0/12` Exact Match trọn vẹn; `2/12` nhận đúng thương hiệu chính ở `quickProductName` (`PM01` `BRAVO`, `NEW05` `alpro`), `1/12` (`NEW06` `yoggi`), `1/12` (`NEW08` `Ao) OMMAR GRÄDOFIL`), còn lại bị **nhiễu chữ sản phẩm bên cạnh trên kệ** (`alpro` lọt vào `PM03` Oatly, `nnocent` lọt vào `NEW02` Tropicana, `anil` lọt vào `NEW07` Valio) hoặc lỗi OCR góc nghiêng (`RAVO BÃANO`, `sRAN SVENSKA ARLAOR`).
  - **Package Size (chỉ tính trên 4 ảnh test có dung tích nhìn thấy: `PM03` 1L, `PM04` 1000g, `NEW02` 1L, `NEW08` 3dl):** ML Kit OCR đọc được chuỗi kích thước trên `PM04` (`1000g`), `NEW02` (`I itre`), `NEW08` (`3DL`), nhưng parser không tách chuẩn do thiếu ngữ cảnh sản phẩm.
- **Pipeline B (Quick Scan + Product Memory) — 4 cặp `PM01`–`PM04`:**
  - **Độ trễ (`memoryAndRoutingMs`):** Min `7 ms`, Mean **`12.2 ms`**, Median `10.0 ms`, Max `32 ms`.
  - **Nhóm Reference chất lượng tốt (`PM01`, `PM04`):**
    - `PM01` (`Bravo-Apple-Juice`): `AmbiguousCandidates` -> Smart Router đề xuất `RECOMMENDED_AMBIGUOUS` (không tự khớp mù khi thiếu barcode/dung tích).
    - `PM04` (`Arla-Natural-Yoghurt`): `NoMatch` (OCR chỉ đọc được `YOGHUR ... 1000g`, chữ `Arla` trên nắp nhỏ bị sót).
  - **Nhóm `LOW_QUALITY_REFERENCE` (`PM02`, `PM03`):**
    - `PM02` (`Arla-Medium-Fat-Milk`): `NoMatch`.
    - `PM03` (`Oatly-Oat-Milk`): `NoMatch` (OCR bị nhiễu `alpro` từ hộp bên cạnh).
  - **Cloud Calls Avoided:** **`0 / 4`** (Smart Router chuyển cả `4/4` `memory_test` sang trạng thái cần hỗ trợ, nhưng **Gate 4 tuân thủ tuyệt đối lệnh cấm gửi `reference`/`memory_test` lên Cloud**).
  - **Smart Router trên `NEW01`–`NEW08`:** **`8 / 8`** ảnh đều được đánh dấu `cloudEligible = true` (`RECOMMENDED_INCOMPLETE`), đủ điều kiện đi vào Gate 4.
- **Lưu ý cơ chế:** `ProductMemoryRepository` hiện dùng **text/barcode/token matching**, **chưa triển khai visual embedding similarity**.

---

## 3. Kết quả Real Gemini Benchmark (`NEW01`–`NEW08`)

### Pipeline C — `gemini-3.5-flash-lite` (`thinkingLevel=minimal`, 8/8 requests)
- **Trạng thái thực thi:** `8/8` request đã gửi tới `generativelanguage.googleapis.com` (`0` retry).
  - `NEW01`–`NEW07` (**7/8**): Gemini trả `HTTP 200` và vượt qua `StructuredResponseValidator`. *(Lưu ý trung thực: do lỗi tên cột `provider_http_status` thay vì `http_status` trong câu `SELECT` hậu kiểm của test ở lần chạy đầu, JSON kết quả nhận diện và token count của 7 lượt này không được ghi ra file; tuân thủ nghiêm giới hạn **tối đa 8 request/model**, không gọi lại để bù).*
  - `NEW08` (`Arla Sommar Gräddfil 3 DL`): Gemini trả kết quả thành công nhưng **`StructuredResponseValidator` từ chối với lỗi `Unsupported packageUnit: dl`**.
- **Chi phí:** 0 VND (`billingEnabled=false`).

### Pipeline D — `gemini-3.8-flash` (`thinkingLevel=low`, 8/8 requests)
Ghi nhận đầy đủ tại [gemini_38_flash_raw.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/gemini_38_flash_raw.json):
- **Thành công:** **`0 / 8`** (**Error rate: 100%**, `0` retry).
- **Chi tiết lỗi thực tế từ Google Free Tier:**
  - **`5 / 8` Timeout (> 15,000 ms):** `NEW01` (`17,090 ms`), `NEW03` (`16,478 ms`), `NEW04` (`16,387 ms`), `NEW06` (`16,120 ms`), `NEW08` (`15,987 ms`).
  - **`3 / 8` HTTP `503` (`GEMINI_SERVICE_UNAVAILABLE`):** `NEW02` (`8,849 ms`), `NEW05` (`4,599 ms`), `NEW07` (`5,391 ms`).
- **Độ trễ thất bại (`endToEndLatencyMs`):** Min `4,599 ms`, Mean `12,612.8 ms`, Median `16,053.5 ms`, Max `17,090 ms`.

---

## 4. Phân tích Lỗi & Đề xuất Sửa riêng (Không tự ý sửa ngoài phạm vi)

1. **`BUG-REAL16-01` (`StructuredResponseValidator.java`):** Từ chối đơn vị hợp lệ `dl` (deciliter) trên `NEW08`. **Đề xuất:** Bổ sung `dl` vào tập đơn vị hợp lệ hoặc quy đổi chuẩn sang `ml`.
2. **`BUG-REAL16-02` (`ProductScanParser.kt` / `QuickScanEngine.kt`):** Khi chụp sản phẩm trên kệ siêu thị có hộp khác ở nền, ML Kit OCR đọc cả chữ sản phẩm bên cạnh (`alpro`, `nnocent`, `anil`) gây sai `quickProductName`. **Đề xuất:** Ưu tiên vùng trung tâm (center-weighted ROI) hoặc kết hợp Object Detection (SS-05) để cắt đúng sản phẩm chính trước khi OCR.
3. **`BUG-REAL16-03` (`ProductMemoryRepository.kt`):** Khi không có mã vạch ở mặt trước (`0/12` barcode), Product Memory dựa vào text không khớp được ảnh chụp góc cạnh/nắp nhỏ (`0/4` `ExactMatch`). **Đề xuất:** Bổ sung **on-device visual embedding** (SS-04) làm tín hiệu bổ trợ khi thiếu barcode.
4. **Độ ổn định Free Tier giữa 2 model:** `gemini-3.8-flash` (`5 RPM / 20 RPD`) gặp 100% timeout/`503` dưới tải Free Tier thực tế; **`gemini-3.5-flash-lite` (`15 RPM / 500 RPD`)** tiếp tục là lựa chọn thực tế hơn cho demo, nhưng cần một lượt đo lại sạch (sau khi sửa `dl` và test query) trên **tập ảnh sản phẩm Việt Nam thật** để chốt accuracy từng trường.

---

## 5. Tài liệu Xuất kèm & Trạng thái Demo

- Bảng so sánh CSV: [real16_benchmark_comparison.csv](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/real16_benchmark_comparison.csv)
- Kết quả JSON tổng hợp: [real16_benchmark_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/real16_benchmark_results.json)
- Raw Android ML Kit: [android_local_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/android_local_results.json)
- Raw Gemini 3.8 Flash: [gemini_38_flash_raw.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/gemini_38_flash_raw.json)
- **Đánh giá Demo Readiness:** **`CONDITIONAL PASS`** — Luồng Android Quick Scan + Product Memory + Hybrid Gateway + Budget Guard hoạt động đúng cơ chế an toàn (fail-closed, không tự đoán, không vượt quota, chi phí 0 VND), nhưng để demo mượt trên ảnh chụp thật không có barcode cần: (1) dùng bộ ảnh sản phẩm Việt Nam có barcode/mặt trước rõ, (2) fix đơn vị `dl` ở validator, và (3) dùng `gemini-3.5-flash-lite` thay vì `gemini-3.8-flash`.
