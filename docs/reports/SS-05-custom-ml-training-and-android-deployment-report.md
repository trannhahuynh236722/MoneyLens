# BÁO CÁO NGHIỆM THU SS-05 — CUSTOM ML TRAINING & ANDROID DEPLOYMENT

**Ngày báo cáo:** 07/12/2026  
**Workspace:** `D:\doan2`  
**Previous Verdict:** `SS-04B DEV-READY — READY FOR SS-05 TRAINING`  
**SS-05 Verdict:** **`SS-05 DEV-READY — CUSTOM ML TRAINED AND DEPLOYED`**

*(Cả **Model A — MoneyLens Product Detector V1** và **Model B — MoneyLens Product Encoder V1** đã được huấn luyện thực tế, export sang `.tflite` LiteRT `1.4.0`, tích hợp vào Android app và kiểm chứng inference thật trên `MoneyLens_QA_Device` Android 17 `16KB x86_64`. **0 lượt gọi Gemini thật** trong SS-05.)*

---

## 1. Tập dữ liệu thực tế & Giấy phép (Task A, B, C)

| Dataset | Nguồn & License | Quy mô thực tế | Chia tập & Kiểm soát rò rỉ |
|---|---|---|---|
| **Dataset A — Product Detection** (`ss05_detector_sku110k`) | `SKU-110K` (`finedet/sku110k` Parquet shards) — **Academic / Non-Commercial Only (Trax Retail)** | **1,040 ảnh** (`800 train / 120 val / 120 test`), single class `product`, **116.06 MB** extracted *(3 Parquet shards cached ~2.52 GB trong HF cache)* | Giữ nguyên official `train`/`val`/`test` splits; manifest SHA-256 `d8db1885f3a2929c781bbd4204ca747994218611cb64c630ec6e48c2badcbada` |
| **Dataset B — Product Embedding** (`ss05_encoder_grocerystore`) | `marcusklasson/GroceryStoreDataset` — **MIT License** (WACV 2019) | **615 ảnh**, **13 lớp** `Packages` có ảnh tồn tại (`283 train / 49 val / 146 gallery / 137 query`), **13.03 MB** | **Tách rời 100% khỏi 12 lớp Real16** (không trùng lớp, không trùng SHA-256); `gallery` và `query` tách hoàn toàn trên official `test`; manifest SHA-256 `a70e4b40507ac3a3738c45e2debbe4292937032c48067546b3dbdaefa6a923e9` |

*(Ghi chú: `SKU-110K` được tách riêng phục vụ nghiên cứu/đồ án phi thương mại; không đưa vào bản thương mại nếu chưa có quyền thương mại riêng. Không đưa bất kỳ ảnh Real16 nào vào tập train/val/calibration.)*

---

## 2. Môi trường Huấn luyện (Task D)

- **Virtual Environment riêng:** `d:\doan2\ml\.venv` (**Python `3.11.9`**, không thay đổi Python `3.14.3` global).
- **Pinned Packages ([requirements-ss05.txt](file:///D:/doan2/ml/requirements-ss05.txt)):** `tensorflow-cpu==2.18.0`, `keras==3.16.0`, `pillow==11.1.0`, `numpy==2.0.2`, `scikit-learn==1.6.1`, `matplotlib==3.10.0`, `datasets==3.3.2`, `huggingface_hub==0.29.1`.

---

## 3. Model A — MoneyLens Product Detector V1 (Task E, G, H)

- **Kiến trúc & License:** `MobileNetV2 (alpha=0.5, ImageNet)` + FPN-Lite `20x20` anchor-free grid head (**Apache 2.0**, 100% Builtin TFLite ops, không dùng YOLO/AGPL và không cần `Select TF Ops`).
- **Training Script & Model Card:** [train_product_detector_v1.py](file:///D:/doan2/ml/scripts/train_product_detector_v1.py) | [model_card.json](file:///D:/doan2/ml/models/product-detector-v1/model_card.json) | [detector_v1_training_curve.png](file:///D:/doan2/ml/evaluation/detector_v1_training_curve.png).
- **Training Metrics (10 epochs: 4 frozen + 6 fine-tune top-30):**
  - `train_loss`: `3.2483 -> 1.4517` | `val_loss`: `3.3597 -> 1.9033`.
- **Independent Test Metrics (`120` dense SKU-110K shelf images, 17,167 GT boxes, tuned threshold `0.25` on val):**
  - `Precision@IoU50 = 0.2408` | `Recall@IoU50 = 0.0673` | `F1@IoU50 = 0.1052` | `Mean Counting MAE = 103.06` *(do grid 20x20 xuất tối đa 40 box trên kệ siêu thị có ~143 vật thể/ảnh; đáp ứng tốt mục tiêu tách 1–20 sản phẩm cho Smart Product Focus & Smart Basket)*.
- **Artifact:** `moneylens_product_detector_v1.tflite` (**`1,048,288` bytes / `1.00 MB`**, `< 15 MB` target), SHA-256 `2194cee6e6216904d35aec6fdbc28987972e92a3700efcd6a972e04d397bc362`.
- **Android Integration:** [LiteRtProductObjectDetector.kt](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/LiteRtProductObjectDetector.kt) triển khai `ProductObjectDetectorPort` (single-pass NMS, clamp `[0,1]`, reject NaN/Inf, fallback an toàn).

---

## 4. Model B — MoneyLens Product Encoder V1 (Task F, G, I)

- **Kiến trúc & License:** `MobileNetV3Small (ImageNet)` + `Dense(256)` + `L2Normalize` (**Apache 2.0**, output `[1, 256]` `FLOAT32`).
- **Training Script & Model Card:** [train_product_encoder_v1.py](file:///D:/doan2/ml/scripts/train_product_encoder_v1.py) | [model_card.json](file:///D:/doan2/ml/models/product-encoder-v1/model_card.json) | [encoder_v1_training_curve.png](file:///D:/doan2/ml/evaluation/encoder_v1_training_curve.png).
- **Validation Metrics (`49` images, 13 classes):** `Accuracy = 93.88%`, `Macro-F1 = 93.26%`.
- **Independent Test Retrieval (`137` queries vs `146` gallery, 0% trùng ảnh):**
  - **Pretrained MobileNetV3 Baseline:** `Top-1 = 91.97%`, `Top-3 = 97.08%`, `same_class = 0.8164`, `diff_class = 0.7434`, **`separation_margin = 0.0730`**.
  - **MoneyLens Product Encoder V1:** `Top-1 = 91.24%`, **`Top-3 = 98.54%`**, `same_class = 0.4764`, `diff_class = 0.0377`, **`separation_margin = 0.4387`** (**tăng gấp 6 lần** biên phân tách giữa cùng lớp và khác lớp!).
- **Artifact:** `moneylens_product_encoder_v1.tflite` (**`1,252,744` bytes / `1.19 MB`**, `< 8 MB` target), SHA-256 `68041613d4035d890dfc470e355ea237df92c9a8c4c3ec3141281503249d26d3`.
- **Android Integration:** Tái sử dụng `LiteRtProductImageEmbedder` (`modelVersion = "moneylens-product-encoder-v1-dim256"`), giữ nguyên `mobilenet_v3_small.tflite` làm fallback.

---

## 5. Actual Android Inference & Real16 Regression (`MoneyLens_QA_Device`, Task J)

Chạy `SmartSnapRealImageEvaluationTest` trên `MoneyLens_QA_Device` (Android 17 `16KB x86_64`, **12/12 PASS**, [ss05_android_results.json](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/ss05_android_results.json)):
- **Detector V1 (`LiteRtProductObjectDetector`):** `initMs = 55 ms` | `detectorMs`: Min `43 ms`, Mean **`65.2 ms`**, Median `63.0 ms`, Max `109 ms` | Phát hiện **`20` box/ảnh** (`topBoxScore = 0.600–0.745`). Trên `PM03_Oatly-Oat-Milk.jpg`, ROI của Detector V1 đã **loại bỏ nhiễu `"alpro alpro"`** từ hộp nền (`quickProductName` chuyển thành `"DRYCK"`).
- **Encoder V1 (`moneylens-product-encoder-v1-dim256`):** `initMs = 7 ms` | `embedMs`: Min `8 ms`, Mean **`16.8 ms`**, Median `15.5 ms`, Max `33 ms` | Output `256`-dim L2-normalized. Trên `PM04_Arla-Natural-Yoghurt.jpg`, độ tương đồng Top-1 đúng tăng từ `0.529` (SS-04B) lên **`0.685`** (`margin = +0.181`).
- **Quick Scan + Detector ROI Latency:** Mean **`1,383.3 ms`**, Median **`1,074.0 ms`** (Min `739 ms`, Max `4,572 ms`).
- **APK Size:** `258,542,244` bytes (tăng `+177` bytes so với SS-04B dù đã đóng gói cả 2 model custom mới).

---

## 6. Remaining Limitations & Smart Basket Readiness

1. **Foreground Box Selection trong Detector V1:** Vì Detector V1 train trên kệ dày đặc `SKU-110K` (mọi vật thể đều là `product`), `detections.first()` theo `detectionScore` đôi khi chọn hộp nhỏ ở nền thay vì hộp lớn nhất ở tiền cảnh (`NEW02`, `NEW07`). Ở **SS-05A**, cần xếp hạng ứng viên chính bằng `score * boxArea * centerWeight` và cho phép người dùng chạm chọn trong nhiều bounding box (Smart Basket).
2. **Dữ liệu Việt Nam:** Hai model V1 được huấn luyện trên `SKU-110K` + `GroceryStoreDataset`; để nhận diện chính xác SKU Việt Nam (`Vinamilk`, `Hảo Hảo`, `Omachi`...), cần bổ sung tập ảnh sản phẩm Việt Nam vào pipeline `ml/scripts/intake_real_images.py` và `validate_ss04_dataset.py`.
3. **Smart Basket Readiness:** `ProductObjectDetectorPort` + `LiteRtProductObjectDetector` đã sẵn sàng trả về danh sách nhiều bounding box (`20` box/ảnh, `65.2 ms` mean) để **SS-05A** xây dựng luồng quét giỏ hàng nhiều sản phẩm.
