# BÁO CÁO NGHIỆM THU SS-04A — SMART PRODUCT FOCUS & VISUAL PRODUCT MEMORY FOUNDATION

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Previous Verdict:** `REAL16-BENCHMARK-CONDITIONAL-PASS`  
**SS-04A Verdict:** **`SS-04A CONDITIONAL-PASS`**

> **Lưu ý phương pháp luận:** Tập 12 ảnh test `GroceryStoreDataset` (Real16) đã được dùng để phát hiện lỗi; mọi kết quả chạy lại trên Real16 chỉ là **development regression**, không phải benchmark tổng quát hóa độc lập. Không có lượt gọi Google Gemini thật nào được thực hiện trong SS-04A (`0` calls).

---

## 1. Benchmark Evidence Recovery (Task A)

- **Kiểm tra artifact cũ (`Real16GeminiBenchmarkTest.xml`, log `steps/382/output.txt`):** Không còn lưu trữ output nhận diện chi tiết của 7 lượt `gemini-3.5-flash-lite` (`NEW01`–`NEW07`) do container MariaDB QA trước đó là ephemeral và câu `SELECT` hậu kiểm gặp `BadSqlGrammarException` (`provider_http_status` thay vì `http_status`). Toàn bộ output chi tiết của `Flash-Lite` giữ nguyên trạng thái **`NOT_CAPTURED`** (không suy đoán).
- **Sửa Benchmark Runner ([Real16GeminiBenchmarkTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/Real16GeminiBenchmarkTest.java#L238-L270)):**
  - Dùng đúng tên cột `http_status`, `outcome_code`.
  - Lưu JSON từng request ngay lập tức (`Files.writeString(...)`) sau mỗi lượt gọi để lỗi hậu kiểm không làm mất evidence đã nhận.

---

## 2. Package Unit Normalization (Task B — `BUG-REAL16-01`)

- **Backend ([StructuredResponseValidator.java](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/StructuredResponseValidator.java#L46-L210)):**
  - Mở rộng `ALLOWED_PACKAGE_UNITS` hỗ trợ `cl`, `dl`, `litre`, `liter`, `litres`, `liters`, `gr`, `gram`, `grams` (ngoài `ml`, `l`, `g`, `kg`, `mg` và đơn vị đếm `cai`, `goi`, `hop`, `chai`, `lon`, `loc`, `thung`, `tui`, `vien`).
  - Hỗ trợ số thập phân dấu phẩy (`1,5` -> `1.5`), từ chối số âm/ngoài ngưỡng và giữ nguyên quy tắc từ chối đơn vị lạ.
- **Android ([ProductScanParser.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductScanParser.kt#L239-L260)):**
  - Hỗ trợ `CL` (`10 ml`), `DL` (`100 ml`, nên `3 dl = 300 ml`), `LITRE/LITER` (`1000 ml`), `MG` (`0.001 g`), giữ `PackageUnitFamily.VOLUME` tách biệt hoàn toàn với `WEIGHT` và `COUNT`, không nhầm với `HSD/NSX/EXP/MFG` hoặc barcode.
- **Kiểm chứng:** `StructuredResponseValidatorTest` (**3/3 PASS**) và `Ss04aUnitFocusAndVisualMemoryTest` (**3/3 PASS**).

---

## 3. Smart Product Focus Architecture & Before/After OCR Contamination (Task C — `BUG-REAL16-02`)

- **Kiến trúc đã triển khai ([SmartProductFocus.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/SmartProductFocus.kt) + [QuickScanEngine.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt)):**
  - Dùng `SpatialOcrTextDetectorPort` giữ nguyên bounding box từng dòng ML Kit OCR.
  - Chấm điểm prominence (chiều cao chữ + diện tích + trọng số gần tâm mềm, **không hard center crop**), lọc thẻ giá kệ nhỏ (`15.95`, `28`, `0`), hỗ trợ `NormalizedProductRoi` do người dùng chọn đè, báo `focusAmbiguous` khi có 2 cụm sản phẩm cạnh tranh, và giữ nguyên ảnh gốc cho `TransactionMediaRepository`.
- **Before/After trên 12 ảnh Real16 (`MoneyLens_QA_Device`):**
  - Đã lọc sạch được nhiễu cục bộ trên `PM01` (bỏ `"0 BRAVO"` -> `"BRAVO\nAPPLE\nJUICE"`), `NEW01` (bỏ `"RAVO, BÃANO"`), `NEW02` (bỏ thẻ giá `"28"`), `NEW05` (bỏ `"28"`), `NEW06` (lọc nhiễu số).
  - **Hạn chế còn tồn tại:** Trên ảnh kệ dày đặc có hộp nền nằm ngay phía trên cùng cột dọc (`PM03` `"alpro"` phía trên Oatly, `NEW02` `"nnocent"` góc trên phải Tropicana, `NEW07` `"anil"` góc trên trái Valio), các chữ nền vẫn nằm trong vùng `±0.30` chiều ngang và được xếp trước theo thứ tự `top-to-bottom`, nên `quickProductName` vẫn bị nhiễu ở 3/12 ảnh này. Cần nâng cấp ở SS-05 bằng **bounding-box object detection** tách riêng sản phẩm chính trước khi OCR.

---

## 4. Pretrained Embedding Research, Model License & Visual Memory Prototype (Task D, E, F)

- **Mô hình nghiên cứu & lựa chọn:** Google MediaPipe **`mobilenet_v3_small.tflite`** (`https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite`).
  - **License:** **Apache 2.0** (cả framework `com.google.mediapipe:tasks-vision:0.10.21` và trọng số `.tflite`).
  - **Kích thước thực tế:** `4,117,670` bytes (**3.93 MiB**), SHA-256 `BBBB4C51A55A53905AF1DAEC995CA1AAE355046F8839BB8C9F5CE9271394BC40`, input `224x224` float32, L2-normalized.
- **Prototype đã triển khai ([ProductVisualMemory.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductVisualMemory.kt)):**
  - `ProductImageEmbedderPort` + `MediaPipeProductImageEmbedder`
  - `VisualSimilarityMatcher` (cosine similarity trên vector L2-normalized)
  - `ProductVisualMemoryRepository` (lưu tại `files/smart_snap/visual_memory/<account_hash>/vectors.json`)
- **Matching Safety & Account Isolation (Task F):**
  - Cô lập chặt theo `accountKey` (hash SHA-256 24 ký tự); không chia sẻ giữa tài khoản; không đồng bộ lên Cloud; đã được loại trừ khỏi Android Cloud Backup qua `<exclude domain="file" path="smart_snap" />` trong [backup_rules.xml](file:///D:/doan2/app/src/main/res/xml/backup_rules.xml#L8).
  - Kiểm tra `modelVersion` và `preprocessingVersion` trước khi so sánh; xóa vector khi xóa memory entry (`deleteByMemoryId`).
  - **Không bao giờ** tự xác nhận SKU chỉ từ cosine similarity (`requiresUserConfirmation = true`), không đánh đồng cosine `0.90` = 90% confidence, không tự áp giá lịch sử.
  - Đã kiểm chứng đầy đủ các invariant này trên JVM qua `Ss04aUnitFocusAndVisualMemoryTest` (**3/3 PASS**).

---

## 5. Kết quả Before/After Real16 Regression trên Emulator (`MoneyLens_QA_Device`)

Chạy `SmartSnapRealImageEvaluationTest` trên `MoneyLens_QA_Device` (Android 17 `ps16k` x86_64, [ss04a_android_after_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/ss04a_android_after_results.json)):
- **Quick Scan + Smart Product Focus (12/12 ảnh):**
  - Độ trễ (`quickScanMs`): Min `2,810 ms`, Mean `4,592.2 ms`, Median `3,881.5 ms`, Max `12,599 ms` *(tăng so với baseline `1,691.8 ms` do chạy trên emulator sau khi nạp thêm `tasks-vision` native/assets)*.
  - Cải thiện lọc thẻ giá kệ và text rác biên ngoài trên `PM01`, `NEW01`, `NEW02`, `NEW05`; chưa loại bỏ hoàn toàn chữ sản phẩm nền cùng cột dọc (`PM03`, `NEW02`, `NEW07`).
- **MediaPipe Visual Embedding Runtime trên `MoneyLens_QA_Device`:**
  - **Trạng thái:** **`NOT_VERIFIED_ON_16KB_EMULATOR`** — `MediaPipeProductImageEmbedder.embed(...)` trả về `null` (`embedInferenceMs = -1`) trên emulator Android 17 `16KB page-size x86_64` (`Unable to strip libmediapipe_tasks_vision_jni.so`), nên **Top-1 / Top-3 visual retrieval latency và tỷ lệ truy hồi trên Real16 chưa đo được trên runtime 16KB này**. Không giả lập hoặc suy đoán kết quả.

---

## 6. Public Dataset Research, SS-05 Training Strategy & Smart Basket Readiness (Task G)

- **Nguồn dữ liệu công khai đã xác minh:**
  1. **Open Food Facts** (`ODbL` / `CC-BY-SA`): Hàng triệu sản phẩm kèm EAN/UPC barcode (lọc mã `893...` Việt Nam) -> làm catalog & pre-training classification/embedding.
  2. **ViFoodLabel** (Mendeley Data, nghiên cứu học thuật): Ảnh chụp điện thoại bao bì thực phẩm đóng gói Việt Nam + JSON 9 trường -> kiểm thử OCR/chữ tiếng Việt.
  3. **RPC — Retail Product Checkout** (`CC BY-NC-SA 4.0`, phi thương mại): 83,739 ảnh, 200 SKU, có bounding box đa sản phẩm -> nền tảng cho **SS-05 Smart Basket**.
  4. **SKU-110K** (Academic/Non-commercial): 11,743–11,762 ảnh kệ siêu thị, >1.7M bbox 1 lớp (`object`) -> pretrain detector tách vùng từng sản phẩm trên kệ (giải quyết triệt để lỗi nền kệ của `BUG-REAL16-02`).
  5. **Products-10K** (Non-commercial): >150,000 ảnh, 10,000 SKU -> metric learning cho Product Embedding.
- **Chiến lược SS-05 & Smart Basket Readiness:**
  - Không dùng Real16 cho training/calibration.
  - Bước tiếp theo (SS-04 / SS-05): (1) Tách đối tượng chính bằng lightweight detector (`SSD-MobileNetV2` / `EfficientDet-Lite` Apache 2.0 hoặc `YOLO11n` AGPL-3.0 cho đồ án) để crop từng sản phẩm trước khi OCR & embedding; (2) Thay `tasks-vision` bằng **LiteRT (`com.google.ai.edge.litert`)** hỗ trợ chuẩn 16KB page-size Android 15–17 nếu tiếp tục dùng `mobilenet_v3_small.tflite`.

---

## 7. Remaining Limitations

1. `MediaPipeProductImageEmbedder` chưa chạy được trên emulator Android 17 `ps16k` (`16KB page-size`); cần kiểm tra trên thiết bị/emulator 4KB hoặc chuyển sang LiteRT (`litert` AAR hỗ trợ 16KB).
2. Smart Product Focus dựa trên heuristic OCR bounding box vẫn bị chữ hộp nền cùng cột dọc lọt vào ở 3/12 ảnh kệ siêu thị (`PM03`, `NEW02`, `NEW07`); cần object detector ở SS-05 để tách đối tượng chính.
3. Chưa có tập ảnh chụp sản phẩm Việt Nam độc lập (12+ ảnh) để đo generalization accuracy thực tế.
