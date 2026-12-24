# BÁO CÁO NGHIỆM THU SS-04B — LITERT RUNTIME, VISUAL MEMORY INTEGRATION & CUSTOM ML READINESS

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Previous Verdict:** `SS-04A CONDITIONAL-PASS`  
**SS-04B Verdict:** **`SS-04B DEV-READY — READY FOR SS-05 TRAINING`**

*(Ghi chú phạm vi: **0 lượt gọi Gemini thật** trong SS-04B. Verdict `DEV-READY` xác nhận runtime LiteRT `1.4.0` thực hiện inference embedding thật, lưu trữ cô lập theo tài khoản và truy hồi ứng viên hoạt động trên Android 17 16KB runtime; tập Real16 chỉ là development regression và **không** được dùng để huấn luyện hay tuyên bố độ chính xác tổng quát hóa).*

---

## 1. Root Cause của lỗi MediaPipe (Task A)

Kiểm tra trực tiếp trên `MoneyLens_QA_Device` và APK `app-debug.apk` trước khi chuyển đổi:
- **Thiết bị / Emulator:** `adb shell getconf PAGE_SIZE` = **`16384`** (16 KB); `ro.product.cpu.abi` = **`x86_64`** (`x86_64,arm64-v8a`).
- **Nguyên nhân gốc (Native library incompatibility):** `com.google.mediapipe:tasks-vision:0.10.21` đóng gói `libmediapipe_tasks_vision_jni.so` chỉ có `arm64-v8a`, `armeabi-v7a`, `x86` (**thiếu hoàn toàn `x86_64`**), và ELF `PT_LOAD` segments của bản `arm64-v8a` có `p_align = 0x1000` (4 KB) thay vì `0x4000` (16 KB). Kết quả là `dlopen` thất bại khi khởi tạo native JNI trên runtime 16 KB `x86_64` và bị `runCatching` trả về `null`.

---

## 2. LiteRT Dependency, ELF Compatibility & Model Metadata (Task B)

- **Dependency đã cài ([app/build.gradle.kts](file:///D:/doan2/app/build.gradle.kts#L110-L112)):**
  - `com.google.ai.edge.litert:litert:1.4.0`
  - `com.google.ai.edge.litert:litert-api:1.4.0`
  - *(Đã gỡ bỏ hoàn toàn `com.google.mediapipe:tasks-vision:0.10.21`.)*
- **ELF Alignment xác minh từ `app-debug.apk`:**
  - `lib/arm64-v8a/libtensorflowlite_jni.so`: `PT_LOAD_ALIGNS = ['0x4000', '0x4000', '0x4000']` (**16 KB**)
  - `lib/x86_64/libtensorflowlite_jni.so`: `PT_LOAD_ALIGNS = ['0x4000', '0x4000', '0x4000']` (**16 KB**)
- **Model Asset & Metadata xác minh từ runtime ([LiteRtProductImageEmbedder](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductVisualMemory.kt#L38-L169)):**
  - Asset: `app/src/main/assets/mobilenet_v3_small.tflite` (**Apache 2.0**, `4,117,670` bytes, SHA-256 `BBBB4C51A55A53905AF1DAEC995CA1AAE355046F8839BB8C9F5CE9271394BC40`).
  - Input Tensor: **`[1, 224, 224, 3]` (`FLOAT32`)** — RGB bilinear resize `224x224`, chuẩn hóa `[0.0, 1.0]` (`(px - 0.0f) / 255.0f`).
  - Output Tensor: **`[1, 1024]` (`FLOAT32`)** — vector **1024 chiều**, L2-normalized.
  - Version keys: `modelVersion = "litert-mobilenet_v3_small-float32-v1"`, `preprocessingVersion = "rgb-0to1-bilinear224-v1"`.
- **APK Size Delta:** Từ `258,543,944` bytes (MediaPipe) giảm xuống **`258,542,067` bytes** (**-1,877 bytes**).

---

## 3. Actual Model Inference, Offline Verification & Latency Recovery (Task C & E)

Chạy `SmartSnapRealImageEvaluationTest` trên `MoneyLens_QA_Device` (`16KB x86_64`, CPU 4 threads, offline, [ss04b_litert_real16_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/ss04b_litert_real16_results.json)):
- **Model Init Time:** **`91 ms`** (`TENSOR_SPEC: OK: in=[1, 224, 224, 3](FLOAT32) out=[1, 1024](FLOAT32) initMs=91`).
- **Embedding Inference (`12/12` ảnh thành công):** Min **`1 ms`**, Mean **`1.3 ms`**, Median **`1.0 ms`**, Max **`2 ms`**; `embedDim = 1024`; norm kiểm tra trong `[0.99, 1.01]`, không có NaN/Infinity/zero vector.
- **Quick Scan Latency Before vs After:**
  - SS-03 V2.3 Baseline: Mean `1,691.8 ms`, Median `1,469.5 ms`, Max `3,156 ms`.
  - SS-04A (MediaPipe broken): Mean `4,592.2 ms`, Median `3,881.5 ms`, Max `12,599 ms`.
  - **SS-04B (LiteRT 1.4.0):**
    - Toàn bộ 12 ảnh (gồm cold start ảnh 1): Min `790 ms`, Mean **`1,080.2 ms`**, Median `1,015.5 ms`, Max `1,902 ms`.
    - Warm (ảnh 2–12): Min `790 ms`, Mean **`1,005.5 ms`**, Median `993 ms`, Max `1,228 ms` (đạt mục tiêu `< 3,000 ms`, `0` scan > `8,000 ms`).

---

## 4. Visual Memory Integration & Safety (Task D)

- Đã nối `ProductVisualMemoryBridge.learnConfirmedVisualEmbedding(...)` vào cả 2 luồng xác nhận giao dịch thành công trong [AiConfirmationScreen.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/ui/screens/camera/AiConfirmationScreen.kt#L104-L110), chạy bất đồng bộ trên `Dispatchers.Default`, chỉ chạy sau `ConfirmScanOutcome.Confirmed` / `ReceiptSaveResult.Success`, **không** làm mất giao dịch hay ảnh gốc nếu embedding lỗi.
- `HybridRecognitionEngine` nhận thêm `visualMemoryRepository` và `imageEmbedder` tùy chọn, cô lập hoàn toàn theo `accountKey`, `modelVersion`, `preprocessingVersion`, không tự xác nhận SKU và không tự áp giá từ visual similarity.
- **Targeted Tests:** `Ss04aUnitFocusAndVisualMemoryTest` + `ProductMemoryRepositoryTest` (**8/8 PASS**).

---

## 5. Real16 Top-1 / Top-3 Results & Conflict Analysis (Task F)

Kết quả truy hồi trực quan **Visual-Only** (chưa crop đối tượng chính, dùng generic ImageNet `mobilenet_v3_small.tflite`) trên 12 ảnh Real16:
- **4 ảnh `memory_test`:**
  - `PM04` (`Arla Natural Yoghurt`): **Top-1 ĐÚNG** (`Arla Yoghurt Naturell 1000g`, cosine `0.529`, margin `+0.110`).
  - `PM01` (`Bravo Apple Juice`): Top-1 = `Arla Yoghurt` (`0.517`), **Top-3 ĐÚNG** (`Bravo Apple Juice` ở vị trí #3, cosine `0.423`).
  - `PM02` (`Arla Medium-Fat Milk`, `LOW_QUALITY_REFERENCE`) & `PM03` (`Oatly`, `LOW_QUALITY_REFERENCE`): không lọt Top-3 (`Arla Yoghurt` dẫn đầu `0.528` và `0.446` do nền kệ lạnh giống nhau).
- **8 ảnh `unseen_to_product_memory` (`NEW01`–`NEW08`):**
  - `NEW01` (`Bravo Orange Juice`) khớp Top-1 với `Bravo Apple Juice` (`0.434`, margin `+0.011`) -> chứng minh generic embedding **không phân biệt đủ sâu hương vị/biến thể cùng thương hiệu** nếu không có OCR/Variant conflict check.
  - `NEW04` (`Arla Standard Milk`) khớp `Arla Yoghurt` (`0.427`), `NEW05` (`Alpro Soy Milk`) khớp `Sommarmjölk` (`0.436`), `NEW06`–`NEW08` khớp `Arla Yoghurt` (`0.429–0.520`).
- **Kết luận khoa học:** Visual-only retrieval dùng generic ImageNet backbone chỉ phù hợp **gợi ý ứng viên phụ trợ (requires user confirmation)**; để tách `Bravo Apple` vs `Bravo Orange` hoặc `Arla Medium-Fat` vs `Arla Standard`, SS-05 cần **crop vùng sản phẩm chính (`ProductObjectDetectorPort`)** kết hợp **fine-tune metric learning trên dataset bán lẻ**.

---

## 6. Dataset Selection, Object Detector Contract, Training Env & Consent (Task G–J)

- **Dataset Selection & Licenses:**
  - **Open Food Facts** (`ODbL` database / `CC-BY-SA` ảnh — lưu ý điều kiện Share-Alike khi phân phối lại; barcode `893...` chỉ là prefix GS1 Việt Nam, cần kiểm tra thêm metadata `countries_tags`/`lang` để xác nhận hàng bán tại VN).
  - **ViFoodLabel** (Mendeley Data, nghiên cứu học thuật — ưu tiên cho OCR & bao bì thực phẩm Việt Nam).
  - **RPC** (`CC BY-NC-SA 4.0`, phi thương mại) & **SKU-110K** (Academic/Non-commercial, >1.7M bbox) — ưu tiên cho **SS-05 Smart Basket object detection**.
  - **Products-10K** (Non-commercial research) — metric learning cho Product Embedding.
- **Object Detector Contract ([ProductObjectDetector.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/ProductObjectDetector.kt)):** Định nghĩa `ProductObjectDetectorPort` + `DetectedProductObject(objectId, boundingBox, detectionScore, optionalCategory)` dùng chung cho Smart Product Focus và Smart Basket. Đề xuất ưu tiên **SSD-MobileNetV2 / EfficientDet-Lite0** (Apache 2.0, export LiteRT sạch license) hoặc **YOLO11n/v8n** (AGPL-3.0 cho đồ án học thuật mở).
- **Training Environment (Task I):** Giữ nguyên Python `3.14.3` global; tạo riêng `ml/.venv` với **Python 3.11 hoặc 3.12**; huấn luyện transfer learning trên **Kaggle / Google Colab Free GPU** (vì máy local Ryzen 5 5625U / AMD Radeon iGPU không có CUDA) rồi export `.tflite` INT8/FP16 về Android LiteRT `1.4.0`.
- **Training Consent Design (Task J):** Đã định nghĩa [training_consent_schema.json](file:///D:/doan2/ml/configs/training_consent_schema.json) — tách biệt hoàn toàn với transaction confirmation & Gemini Cloud consent (`defaultOptIn=false`, `accountScopedIsolation=true`, thu hồi consent chặn export tương lai và không tự tuyên bố xóa ảnh hưởng khỏi model đã train).

---

## 7. Remaining Limitations

1. Generic ImageNet `mobilenet_v3_small.tflite` chưa được fine-tune trên sản phẩm bán lẻ và chưa có foreground object detector crop, nên Top-1 trên Real16 còn thấp (`1/4` `memory_test`) và nhạy cảm với nền kệ siêu thị.
2. Chưa có tập 12+ ảnh sản phẩm Việt Nam thực tế độc lập để đo generalization accuracy sau khi tích hợp LiteRT.
3. Smart Product Focus dựa trên heuristic OCR bounding box vẫn còn hạn chế ở 3 ảnh kệ dày đặc (`PM03`, `NEW02`, `NEW07`), sẽ được giải quyết ở SS-05 bằng `ProductObjectDetectorPort`.
