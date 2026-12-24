# BÁO CÁO NGHIỆM THU — SS-03 V2.3 RESUME & SS-04 DATASET PREPARATION

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Verdict SS-03 V2.3:** **`CONDITIONAL-PASS — ADDITIONAL REAL IMAGE EVALUATION REQUIRED`**  
**Verdict SS-04 Preparation:** **`READY FOR DATASET INTAKE (FOUNDATION COMPLETE, NO MODEL TRAINED)`**

---

## 1. Image Intake Readiness (Task A)

Đã tạo đầy đủ không gian tiếp nhận ảnh chụp sản phẩm thật và bảo vệ Git:
- `docs/evaluation/real-images/incoming/`
- `docs/evaluation/real-images/memory-reference/`
- `docs/evaluation/real-images/known-test/`
- `docs/evaluation/real-images/unseen-test/`
- Hướng dẫn chi tiết tiếng Việt cho chủ dự án: [README.md](file:///D:/doan2/docs/evaluation/real-images/README.md) (không bắt buộc đổi tên từng ảnh thủ công; quy định loại trừ hóa đơn/PII).
- [.gitignore](file:///D:/doan2/.gitignore#L59-L68) đã chặn commit ảnh thô, ảnh trong `incoming/`, `originals/`, `normalized/`, `thumbnails/`, `ml/datasets/raw/`, và model `.tflite`/`.onnx`.

---

## 2. Dataset Intake Tool (Task B)

- Công cụ Python: [intake_real_images.py](file:///D:/doan2/ml/scripts/intake_real_images.py) (chạy trên Python `3.14.3` + Pillow `13.0.0` có sẵn, không cài thêm thư viện).
- Chức năng đã kiểm chứng thực thi (`python ml/scripts/intake_real_images.py` -> `[INTAKE] scanned=0 ingested=0 duplicates=0 invalid=0`):
  - Kiểm tra định dạng (`JPEG`/`PNG`/`WEBP`) và giải mã ảnh thực tế.
  - Đọc EXIF orientation (`exif_transpose`), loại bỏ toàn bộ EXIF/GPS/XMP, giữ bản gốc tại `originals/`.
  - Sinh ảnh chuẩn hóa với tên ẩn danh (`img_<sha256[:12]>.jpg`), tính SHA-256, phát hiện trùng lặp, tạo thumbnail review 320x320.
  - Sinh `labels-draft.csv` với `label_status = NEEDS_LABEL_REVIEW` và `privacy_approved = false` (không tự phê duyệt gửi Cloud, không lấy OCR/Gemini làm ground truth).
  - Chế độ `--apply-labels` phân chia ảnh đã xác minh vào `memory-reference/`, `known-test/`, `unseen-test/` và cập nhật [ss03-v2-3-ground-truth-manifest.json](file:///D:/doan2/docs/evaluation/ss03-v2-3-ground-truth-manifest.json).

---

## 3. Android Runtime & ML Kit Evaluation Runner (Task C)

- **Kiểm tra môi trường Android SDK / Emulator:**
  - Android SDK, `adb`, `emulator.exe`: **Có sẵn**.
  - AVD đã cài đặt: **`MoneyLens_QA_Device`** (system images `android-37.0/google_apis_playstore_ps16k/x86_64`, `android-37.2/google_apis_ps16k/x86_64`).
  - Hardware acceleration: **`WHPX(10.0.26300) is installed and usable`**.
  - Dung lượng ổ đĩa trống: `C: 56.44 GB`, `D: 58.29 GB`.
- **Android Instrumentation Runner:** Đã tạo [SmartSnapRealImageEvaluationTest.kt](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/smartsnap/SmartSnapRealImageEvaluationTest.kt) đưa ảnh thật trực tiếp qua `ImagePreprocessor` -> ML Kit OCR/Barcode/Image Labeling -> `QuickScanEngine` -> `ProductMemoryRepository` -> `HybridRecognitionEngine` (không cần mô phỏng camera vật lý).
- **Kiểm chứng biên dịch:** `.\gradlew.bat :app:compileDebugAndroidTestKotlin` -> **`BUILD SUCCESSFUL in 14s`**.

---

## 4. Actual Image Count, Missing Images & Gemini Usage (Task D)

| Hạng mục | Số lượng thực tế | Ghi chú |
|---|---|---|
| Ảnh tham chiếu (`memory-reference`) | **0 / 4** | Thiếu **4** ảnh chụp tham chiếu Product Memory |
| Ảnh kiểm thử sản phẩm đã nhớ (`known-test`) | **0 / 4** | Thiếu **4** ảnh chụp lại cùng sản phẩm |
| Ảnh kiểm thử sản phẩm mới/khó (`unseen-test`) | **0 / 8** | Thiếu **8** ảnh sản phẩm mới/khó |
| Tổng lượt gọi Gemini mới trong SS-03 V2.3 | **0 / 16** | Bảo toàn nguyên `8` Flash-Lite + `8` Flash; không chạy benchmark giả |

---

## 5. SS-04 Dataset Foundation & ML Environment (Task E & F)

- **Cấu trúc `ml/` đã tạo:** `ml/datasets/`, `ml/scripts/`, `ml/configs/`, `ml/evaluation/`, `ml/models/`, [ml/README.md](file:///D:/doan2/ml/README.md).
- **Schema & Công cụ kiểm tra:**
  - [dataset_schema.json](file:///D:/doan2/ml/configs/dataset_schema.json): Định nghĩa 17 trường bắt buộc, 4 evaluation cohorts (`seen_in_train`, `unseen_product`, `different_packaging_version`, `unknown_product`), và chính sách chống rò rỉ dữ liệu.
  - [validate_ss04_dataset.py](file:///D:/doan2/ml/scripts/validate_ss04_dataset.py): Kiểm tra schema, trùng lặp SHA-256, tính nhất quán nhãn, phân bố lớp, chia `train/val/test` theo nhóm `(capture_session, derived_from_image_id)`, và chặn rò rỉ với `ss03-v2-3-ground-truth-manifest.json` (đã chạy kiểm tra -> exit code 0).
- **Phần cứng & Môi trường ML đo được:**
  - Python `3.14.3` (`pillow 13.0.0`), CPU `AMD Ryzen 5 5625U` (6 cores / 12 threads), GPU `AMD Radeon (TM) Graphics` (2 GB VRAM, không có NVIDIA CUDA), RAM `13.86 GB`, ổ `C: 56.44 GB` / `D: 58.29 GB` trống.
- **Đề xuất hướng tiếp cận ML (miễn phí, chạy được trên phần cứng hiện tại & LiteRT/TFLite):**
  - *Product Classification:* `MobileNetV3` / `EfficientNet-Lite0` -> LiteRT/TFLite.
  - *Object Detection (Smart Basket):* `YOLO11n` / `YOLOv8n` hoặc `SSD-MobileNetV2` -> TFLite.
  - *Product Embedding / Image Matching:* `MobileNetV3` / `EfficientNet-Lite` embedding + cosine similarity cho Product Memory.
  - *Mobile Inference:* LiteRT / TensorFlow Lite (XNNPACK / NNAPI), kết hợp Hybrid Gemini khi confidence thấp.

---

## 6. Demo Readiness (Task G) & Remaining Owner Actions

- **Demo Readiness:** Quy trình 8 bước (Quick Scan -> Product Memory -> Hybrid Gemini -> Xác nhận giao dịch QA -> Ghi nhớ -> Nhận diện lại -> Price Memory -> Offline fallback) đã có runner ở mức **repository/service JVM** và Android instrumentation test đã biên dịch; **chưa đạt Android UI E2E trên ảnh thật** vì thiếu ảnh chụp từ chủ dự án.
- **Remaining Owner Actions:**
  1. Chép 16 ảnh chụp sản phẩm thật (4 `memory-reference` + 4 `known-test` + 8 `unseen-test`, không chứa PII/hóa đơn) vào `docs/evaluation/real-images/incoming/`.
  2. Chạy `python ml/scripts/intake_real_images.py`, điền nhãn vào `labels-draft.csv`, rồi chạy `python ml/scripts/intake_real_images.py --apply-labels`.
  3. Cho phép khởi động emulator `MoneyLens_QA_Device` để chạy [SmartSnapRealImageEvaluationTest.kt](file:///D:/doan2/app/src/androidTest/java/com/moneylens/app/smartsnap/SmartSnapRealImageEvaluationTest.kt) (Pipeline A & B) và [SmartSnapV23BenchmarkRunnerTest.java](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/SmartSnapV23BenchmarkRunnerTest.java) (Pipeline C & D, tối đa 16 lượt gọi Gemini).
