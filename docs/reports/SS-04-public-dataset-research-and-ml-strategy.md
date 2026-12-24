# BÁO CÁO NGHIÊN CỨU DATASET CÔNG KHAI & CHIẾN LƯỢC CUSTOM ML — SS-04

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Trạng thái SS-03 V2.3 Benchmark:** **`PENDING_LABEL_CONFIRMATION_AND_REMAINING_IMAGES`** (1 ảnh mới đã intake nhưng chưa xác nhận nhãn/privacy; `0/16` lượt gọi Gemini mới được tiêu thụ)

---

## 1. Kết quả Tiếp nhận Ảnh Thật (Task A)

- **Số ảnh trong `docs/evaluation/real-images/incoming/`:** **1 ảnh** (`matTruocWZd.jpeg`, `26,662 bytes`).
- **Kết quả chạy `python ml/scripts/intake_real_images.py`:** `scanned=1 ingested=1 duplicates=0 invalid=0`.
  - **Image ID:** `img_7f0d823840db`
  - **Normalized path:** `docs/evaluation/real-images/normalized/img_7f0d823840db.jpg` (`900x900`, `JPEG`, EXIF orientation `1`, đã xóa toàn bộ metadata).
  - **SHA-256 (normalized):** `31b9fc6bc736e372907fd98c452a15cb39dc08193dd2b5d267e0a4555905cbc3`
  - **Thumbnail:** `docs/evaluation/real-images/thumbnails/img_7f0d823840db_thumb.jpg`
  - **Trạng thái hiện tại:** `label_status = NEEDS_LABEL_REVIEW`, `privacy_approved = false` (trong `docs/evaluation/real-images/labels-draft.csv`).
- **Đề xuất nhãn nháp cho chủ dự án xác nhận (chưa phải Ground Truth):**
  - Quan sát trực tiếp từ ảnh: Lon nước ngọt màu xanh dương có logo **`pepsi.`** ở mặt trước, nền trắng, không hiển thị dung tích hay mã vạch ở mặt trước, không có PII/hóa đơn.
  - Gợi ý điền để chủ dự án xác nhận: `product_name = Nước ngọt Pepsi`, `brand = Pepsi`, `variant = Nguyên bản` (hoặc xác nhận lại), `package_size` / `package_unit =` *(chủ dự án xác nhận thực tế từ lon, ví dụ 320ml/330ml)*, `category = Ăn uống`, `group = unseen_test`, `label_status = VERIFIED`, `privacy_approved = true`.
- **Số lượng còn thiếu cho bộ SS-03 V2.3:** Cần thêm **4 ảnh `memory-reference`**, **4 ảnh `known-test`**, và **7 ảnh `unseen-test`** (nếu `img_7f0d823840db` được xác nhận vào `unseen-test`).

---

## 2. Trạng thái Android Emulator & Runner (Task B & C)

- **AVD `MoneyLens_QA_Device`:** Đã kiểm chứng khởi động thành công trên Windows với tăng tốc phần cứng **`WHPX(10.0.26300)`** (`EMULATOR_READY=True`, `emulator-5554 device`). *(Lưu ý: tiến trình emulator tự đóng khi kết thúc command không chạy dạng daemon; khi chạy benchmark thật cần khởi động emulator ở chế độ daemon/background).*
- **Đóng gói APK & Test APK:** `:app:packageDebug` và `:app:packageDebugAndroidTest` (bao gồm `SmartSnapRealImageEvaluationTest.kt`) đã biên dịch và đóng gói thành công.
- **Benchmark thật:** **Chưa chạy** (`0/16` lượt gọi Gemini mới; không giả lập kết quả ML Kit).

---

## 3. Nghiên cứu Public Datasets cho SS-04 & SS-05 (Task D)

| Dataset | Nguồn chính thức | Giấy phép & Ràng buộc | Quy mô & Lớp | Annotation / Bounding Box | Mức độ phù hợp với MoneyLens (VN) |
|---|---|---|---|---|---|
| **Open Food Facts** | `world.openfoodfacts.org` / AWS `s3://openfoodfacts-images` | **ODbL** (database text) & **CC-BY-SA** (ảnh). Cho phép nghiên cứu & thương mại nếu ghi nguồn và Share-Alike | Hàng triệu ảnh & sản phẩm có **EAN/UPC barcode**, brand, tên, thành phần | Metadata JSON/CSV theo barcode; **không có bbox** sẵn | **Rất cao** cho mapping **Barcode + Brand/Variant**, lọc theo sản phẩm Việt Nam (`893...`) và bổ sung tập ảnh sạch |
| **ViFoodLabel** | Mendeley Data (`data.mendeley.com`) | Giấy phép nghiên cứu học thuật (xác minh trang Mendeley trước khi tái phân phối) | Ảnh chụp điện thoại bao bì thực phẩm đóng gói tại **Việt Nam** | JSON ground-truth 9 trường (tên sản phẩm, thành phần, NSX/HSD...); **OCR/KIE** | **Rất cao** cho nhận diện chữ tiếng Việt trên bao bì thực phẩm nội địa và kiểm thử OCR/Hybrid |
| **RPC (Retail Product Checkout)** | `rpc-dataset.github.io` / GitHub | **CC BY-NC-SA 4.0** (chỉ nghiên cứu **phi thương mại**) | **83,739 ảnh** (53,739 single-product + 30,000 multi-product checkout), **200 SKU** | **Có bounding box** + category + SKU đa sản phẩm chồng lấp | **Cao** cho **SS-05 Smart Basket** (bài toán nhiều sản phẩm trên khay/giỏ hàng trong phạm vi đồ án) |
| **SKU-110K** | `github.com/eg4000/SKU110K_CVPR19` | **Academic / Non-Commercial Research Only** (Trax Retail) | **11,743–11,762 ảnh**, **>1.7 triệu bbox**, **1 lớp** (`object`) | **Có bounding box** dày đặc trên kệ siêu thị | **Trung bình–Cao** để pretrain **detector tách từng sản phẩm** trước khi phân loại/embedding ở SS-05 |
| **Products-10K** | JD AI Research (`arxiv.org` / Kaggle) | **Non-commercial / Research & Educational** | **>150,000 ảnh**, **10,000 SKU** (thực phẩm, đồ gia dụng, 3C...), gồm ảnh studio + ảnh khách chụp | Nhãn phân loại SKU phân cấp đồ thị; **không có bbox** | **Trung bình** để học **Product Embedding** (metric learning) phân biệt fine-grained SKU |

**Khuyến nghị kết hợp dataset:**
- **SS-04 (Single Product & Embedding):** Kết hợp **Open Food Facts** (subset sản phẩm mã vạch Việt Nam `893...` + đồ uống/gia vị phổ biến) + **ViFoodLabel** + **tập ảnh tự chụp 20–30 SKU Việt Nam phổ biến** (do các dataset quốc tế thiếu mì gói, sữa hộp, nước mắm Việt Nam đặc trưng).
- **SS-05 (Smart Basket Multi-Product Detection):** Pretrain detector tách vật thể bằng **SKU-110K** (1 lớp `object`) hoặc **RPC** (phi thương mại trong đồ án), sau đó fine-tune trên ảnh giỏ hàng đa sản phẩm Việt Nam.

---

## 4. Chiến lược Custom ML & Tương thích Phần cứng (Task E)

### Phần cứng hiện tại & Tương thích Python
- **Máy phát triển:** AMD Ryzen 5 5625U (6 cores / 12 threads), **13.86 GB RAM**, AMD Radeon Graphics (2 GB VRAM, **không có NVIDIA CUDA**), ổ `D:` trống **58.29 GB**.
- **Tương thích Python:** Máy hiện cài **Python `3.14.3`**. Tuy nhiên, **TensorFlow / LiteRT Model Maker và PyTorch bản ổn định** hỗ trợ tốt nhất trên **Python `3.11` hoặc `3.12`** (Python 3.14 mới chỉ có ở nightly/RC).
  - **Khuyến nghị môi trường:** Không cài framework ML nặng vào Python 3.14 global; tạo **virtual environment riêng (`ml/.venv`) dùng Python `3.11` hoặc `3.12`** khi bước sang SS-04.

### So sánh kiến trúc & Giấy phép (Không mặc định YOLO là duy nhất)

| Nhiệm vụ | Kiến trúc đề xuất | Giấy phép Model & Trọng số | Khả năng chạy Android (LiteRT/TFLite) | Ghi chú triển khai |
|---|---|---|---|---|
| **A. Product Classification** | **MobileNetV3-Small/Large**, **EfficientNet-Lite0** | **Apache 2.0** (thân thiện thương mại & học thuật) | Rất nhanh (< 30 ms CPU/XNNPACK) | Transfer learning làm baseline SS-04 cho 20–50 SKU phổ biến |
| **B. Product Embedding / Similarity** | **MobileNetV3 / EfficientNet-Lite embedding head** (cosine similarity) | **Apache 2.0** | Rất nhanh; lưu vector nhỏ gọn | Mở rộng **Product Memory** bằng vector hình ảnh, nhận diện SKU mới không cần retrain toàn bộ |
| **C. Object Detection (Smart Basket)** | **SSD-MobileNetV2 / EfficientDet-Lite0** vs **YOLOv8n / YOLO11n** | SSD-MobileNet / EfficientDet-Lite: **Apache 2.0**.<br>Ultralytics YOLOv8/11: **AGPL-3.0** (miễn phí cho đồ án/nghiên cứu mở; **cần Enterprise License** nếu đóng mã nguồn thương mại) | Cả hai xuất được sang **TFLite / LiteRT** INT8/FP16 | Chọn **SSD-MobileNetV2 / EfficientDet-Lite** nếu ưu tiên license Apache 2.0 sạch; chọn **YOLO11n/v8n** nếu ưu tiên độ chính xác trên vật thể nhỏ trong đồ án học thuật |
| **D. Barcode/OCR-Assisted** | **ML Kit Barcode + OCR + Product Memory + Embedding** | Google ML Kit Terms (miễn phí on-device) | Đã tích hợp sẵn trong MoneyLens | Giảm tải cho classifier ở các SKU có bao bì giống nhau (chỉ khác dung tích/hương vị) |

### So sánh Huấn luyện Local CPU vs Cloud GPU Miễn phí
- **Local CPU (Ryzen 5 5625U, 14 GB RAM, không CUDA):** Đủ để tiền xử lý ảnh, trích xuất embedding trên tập nhỏ (< 2,000 ảnh), kiểm thử inference TFLite/ONNX; **không phù hợp** để train detector (`SSD-MobileNet`/`YOLO`) hoặc fine-tune nhiều epoch vì chậm hơn GPU 10–30 lần.
- **Cloud GPU Miễn phí (Google Colab T4 16 GB / Kaggle T4x2 hoặc P100):**
  - *Google Colab Free:* Giới hạn thời gian session (~4–12h tùy tải, idle timeout ~90 phút, không cố định GPU).
  - *Kaggle Notebooks Free:* ~30 giờ GPU/tuần (P100/T4), ổn định cho pipeline huấn luyện có tái lập.
  - **Chiến lược:** Chuẩn bị & validate dataset tại local (`D:\doan2\ml\`), đóng gói tập train sạch (không PII, không chứa ảnh SS-03 V2.3), huấn luyện trên **Kaggle/Colab Free GPU**, xuất `.tflite` (INT8/FP16) về `ml/models/` để kiểm thử trên Android.

---

## 5. Kế hoạch Dataset Theo Nhiều Mức (Task F)

| Mức độ | Số lớp (SKU) | Ảnh / lớp | Tổng ảnh | Known / Unknown | Nguồn & Quy trình gán nhãn | Chia tập & Kiểm soát rò rỉ | Tài nguyên & Metrics |
|---|---|---|---|---|---|---|---|
| **1. Proof of Concept (POC)** | 10 SKU VN | 15–20 | 150–200 | 8 known + 2 unknown | Ảnh tự chụp đa góc + Open Food Facts/ViFoodLabel; gán nhãn bán tự động qua `intake_real_images.py` + xác nhận thủ công | 70% train / 15% val / 15% test; **nhóm theo `capture_session` & `SKU`**; chặn near-duplicate SHA-256; **cách ly 100% ảnh SS-03 V2.3** | ~200 MB; CPU local hoặc Colab 10 phút; Top-1 Acc, Unknown rejection, Latency |
| **2. Academic Demonstration (Bảo vệ đồ án)** | 30–50 SKU VN | 30–50 | 1,000–2,500 | 30–40 known + 10 unknown + biến thể dung tích/vị | Kết hợp ảnh tự chụp theo session + Open Food Facts (mã `893...`) + ViFoodLabel + RPC/SKU-110K (cho detector) | 70/15/15 theo **`capture_session`**, tách riêng cohort *bao bì khác phiên bản* & *unknown*; augmentation (xoay nhẹ, sáng/tối, blur nhẹ) chỉ áp dụng lên **train** | ~1–2 GB; Kaggle/Colab Free T4 (1–2 giờ); Top-1/Top-5 Acc, Variant/Size Acc, mAP@0.5 (detection), FPR trên unknown |
| **3. Extended Evaluation** | 100+ SKU | 50–100 | 5,000–10,000 | Đa dạng biến thể & thương hiệu nội/ngoại | Public datasets + bộ ảnh cộng tác có consent rõ ràng (`training_consent_verified=true`) | Kiểm tra leakage chéo với mọi tập benchmark SS-03/SS-05; phân tầng theo độ khó & điều kiện ánh sáng | ~5–10 GB; Kaggle Free (nhiều session); Macro-F1, AUROC cho Open-Set Unknown Rejection, mAP@0.5:0.95 |

---

## 6. Remaining Owner Actions

1. Mở `docs/evaluation/real-images/labels-draft.csv`, xác nhận nhãn thực tế và đặt `label_status = VERIFIED`, `privacy_approved = true` cho ảnh `img_7f0d823840db` (`matTruocWZd.jpeg` — lon Pepsi).
2. Chép thêm tối thiểu **11 ảnh chụp thật** nữa (để đủ **4 `memory-reference` + 4 `known-test` + 8 `unseen-test`**) vào `docs/evaluation/real-images/incoming/`, chạy `python ml/scripts/intake_real_images.py`, xác nhận nhãn rồi chạy `--apply-labels`.
3. Khi đã đủ ảnh và nhãn xác nhận, chạy benchmark 4 pipeline trên `MoneyLens_QA_Device` (khởi động dạng daemon) và Gemini thật (`0/16` lượt gọi đã giữ nguyên).
