# MoneyLens Custom ML Foundation (SS-04 Preparation)

Thư mục `ml/` là nền tảng chuẩn bị dữ liệu và đánh giá cho giai đoạn **SS-04 (Custom Machine Learning)**, **SS-05 (Smart Basket)** và **SS-06 (Real Device & Smart Receipt)** — tách biệt hoàn toàn khỏi tập benchmark độc lập **SS-03 V2.3**.

---

## 1. Cấu trúc thư mục

- `ml/datasets/`: Manifest và metadata dataset đã xác minh (ảnh thô nằm trong `raw/` được `.gitignore` loại trừ).
- `ml/scripts/`:
  - `intake_real_images.py`: Tiếp nhận ảnh từ `docs/evaluation/real-images/incoming/`, xoay theo EXIF, xóa metadata, tính SHA-256, chống trùng và sinh manifest SS-03 V2.3.
  - `validate_ss04_dataset.py`: Kiểm tra schema, phát hiện trùng lặp, kiểm tra rò rỉ dữ liệu với tập SS-03 V2.3 và chia `train/val/test` theo nhóm `(capture_session, derived_from_image_id)`.
- `ml/configs/dataset_schema.json`: Định nghĩa schema 17 trường bắt buộc và chính sách chống rò rỉ dữ liệu.
- `ml/evaluation/`: Nơi lưu kết quả đánh giá riêng theo 4 nhóm: `seen_in_train`, `unseen_product`, `different_packaging_version`, `unknown_product`.
- `ml/models/`: Nơi lưu artifact model export (`.tflite` bị ignore trong Git).

---

## 2. Đề xuất Công nghệ ML (Phù hợp phần cứng hiện tại)

**Môi trường đo được trên máy phát triển:**
- **OS / Python:** Windows, Python `3.14.3` (`pillow 13.0.0`).
- **CPU:** AMD Ryzen 5 5625U (6 cores / 12 threads).
- **GPU:** AMD Radeon Graphics (2 GB VRAM, **không có NVIDIA CUDA**).
- **RAM / Disk:** `13.86 GB` RAM; ổ `C:` còn `56.44 GB`, ổ `D:` còn `58.29 GB`.

**Phương án đề xuất (miễn phí, chạy tốt trên CPU / cloud Colab miễn phí, deploy LiteRT/TFLite trên Android):**
1. **Product Classification:** Fine-tune backbone nhẹ (`MobileNetV3-Small/Large` hoặc `EfficientNet-Lite0`) bằng transfer learning -> export **LiteRT / TFLite** INT8/FP16 chạy on-device < 30 ms.
2. **Object Detection (Smart Basket nhiều sản phẩm):** `YOLO11n` / `YOLOv8n` hoặc `SSD-MobileNetV2` -> export **TFLite**, huấn luyện trên tập đa sản phẩm khi có đủ bounding box ở SS-04/SS-05.
3. **Product Embedding / Image Matching (Mở rộng Product Memory):** Dùng backbone nhẹ (`MobileNetV3` / `EfficientNet-Lite` embedding layer) trích xuất vector đặc trưng L2-normalized + cosine similarity so với bộ nhớ sản phẩm trên thiết bị, giúp nhận diện sản phẩm mới mà không cần retrain toàn bộ classifier.
4. **Mobile Inference:** **Google LiteRT (TensorFlow Lite)** qua Android NNAPI / XNNPACK CPU delegate, kết hợp ngưỡng confidence để chuyển fallback sang Gemini Hybrid khi không chắc chắn.

*(Chưa chốt một kiến trúc cố định và chưa cài thư viện nặng hoặc huấn luyện model cho đến khi có dữ liệu thực tế ở SS-04.)*
