# BÁO CÁO XÁC MINH BỘ ẢNH BỔ SUNG GROCERYSTORE REAL16 — SS-03 V2.3

**Ngày báo cáo:** 06/12/2026  
**Workspace:** `D:\doan2`  
**Verdict:** **`GROCERYSTORE-REAL16-READY`**

> **Lưu ý phạm vi:** Đây là **bộ dữ liệu thử nghiệm bổ sung** (sản phẩm siêu thị Thụy Điển), **không** thay thế tập ảnh chụp sản phẩm Việt Nam và **không** đưa vào tập huấn luyện SS-05.

---

## 1. Kết quả Kiểm tra & Tải 16/16 Ảnh

- **Script đã sửa:** [download_moneylens_real16.py](file:///D:/doan2/ml/scripts/download_moneylens_real16.py)
- **Kiểm tra URL trước khi tải:** `16/16` URL trả về `HTTP 200` trên repository gốc `marcusklasson/GroceryStoreDataset` (0 URL lỗi).
- **Tải thành công:** **`16 / 16`** ảnh JPEG hoàn chỉnh (bắt đầu `0xFFD8`, kết thúc `0xFFD9`).
- **ZIP archive:** [MoneyLens_Real16_Grocery.zip](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/MoneyLens_Real16_Grocery.zip) — `testzip() == None` (0 lỗi), gồm đủ **16 ảnh + `manifest.csv` + `README.txt`** (`18` entries).

---

## 2. Kiểm tra Split, Đổi tên Nhóm & SHA-256

Đã sửa split cho 4 cặp Product Memory (`PM01`–`PM04`) để **toàn bộ `reference` lấy từ `official train`** và **toàn bộ `memory_test` lấy từ `official test`**, đồng thời đổi nhóm `new_products` thành **`unseen_to_product_memory`** (không tuyên bố là ML unseen classes):

| Nhóm | ID | Class | Official Split | SHA-256 (Original JPEG) |
|---|---|---|---|---|
| `reference` | `PM01` | `Bravo-Apple-Juice` | `train` (`_001`) | `f50ca2533d60df1d844ea0837ad5cf1e4825590cc332018a3036efc73ed5d8cc` |
| `reference` | `PM02` | `Arla-Medium-Fat-Milk` | `train` (`_001`) | `81b520fffcee1303b2083ffb814bfba391f52f1d2189effb7af37f6696cd9c80` |
| `reference` | `PM03` | `Oatly-Oat-Milk` | `train` (`_001`) | `d7062606844dad60ecdfe51dc5651d05eb5734f57b9cf0290f679937c2994871` |
| `reference` | `PM04` | `Arla-Natural-Yoghurt` | `train` (`_001`) | `c0351c6b3863ae6b7f12d6ea8b736b8ee3ba3fdfb6f708b8fdbb1a38bafddbc1` |
| `memory_test` | `PM01` | `Bravo-Apple-Juice` | `test` (`_005`) | `b3f3ef9a3b03210bd76214103a7bcc891ad5a06661480e4d7c124a9958d5de2a` |
| `memory_test` | `PM02` | `Arla-Medium-Fat-Milk` | `test` (`_005`) | `2a5d289d63cd9e067089afc9f22a0aaca2df236ac1aea4d48e1210601a925de4` |
| `memory_test` | `PM03` | `Oatly-Oat-Milk` | `test` (`_005`) | `dbdce2cee36a4bed3e8b0f9ac24bacd5459153825942d8f8e541ac5371931f8f` |
| `memory_test` | `PM04` | `Arla-Natural-Yoghurt` | `test` (`_010`) | `76cdfe80186e75022a1bf1b103d40a2ac80ec0cc54f0f45dba027906d621591e` |
| `unseen_to_product_memory` | `NEW01` | `Bravo-Orange-Juice` | `test` (`_001`) | `418a15ad061436676d2c333b9a0539a75a70caf75c18d86e3204cf6b9d3f925a` |
| `unseen_to_product_memory` | `NEW02` | `Tropicana-Apple-Juice` | `test` (`_001`) | `9b10fcb0414664d583d17e31cdd688197e25fb95b83adf1df1e64c2f8df790e3` |
| `unseen_to_product_memory` | `NEW03` | `God-Morgon-Orange-Juice` | `test` (`_001`) | `41c7189747b037ba29275eb21c99837d61ed5b1da72d91ecfdafe299e2ecc6b2` |
| `unseen_to_product_memory` | `NEW04` | `Arla-Standard-Milk` | `test` (`_001`) | `4387af3ddb2a3ee4f7352fdbca190fb85b207bc6fc88eb92213ffb37a8922745` |
| `unseen_to_product_memory` | `NEW05` | `Alpro-Fresh-Soy-Milk` | `test` (`_001`) | `e414129c8ac514432de0da25d0652c4aaffcd906a6df9b52551aebf35a295673` |
| `unseen_to_product_memory` | `NEW06` | `Yoggi-Strawberry-Yoghurt` | `test` (`_001`) | `d189624640e42192d6e9dbdebfb2b56beae59253efb936a50d2796a095dc2ddb` |
| `unseen_to_product_memory` | `NEW07` | `Valio-Vanilla-Yoghurt` | `test` (`_001`) | `4e26b83e528dec5dbfbc8abfd3818e10f38d5aa244470cd73f4d2ce6cdf00f5e` |
| `unseen_to_product_memory` | `NEW08` | `Arla-Sour-Cream` | `test` (`_001`) | `24108d2f34219ddf503cb277f9828558e41a6ef8018082122a77481827a45117` |

- **Kiểm tra trùng lặp:** `16/16` SHA-256 khác nhau hoàn toàn; tất cả cặp `reference` vs `memory_test` đều khác SHA-256.

---

## 3. License & Provenance

- **Nguồn:** `https://github.com/marcusklasson/GroceryStoreDataset`
- **Giấy phép:** **MIT License** (đã xác minh trực tiếp từ `LICENSE` trên repository gốc).
- **Trích dẫn khoa học:** Marcus Klasson, Cheng Zhang, Hedvig Kjellström, *"A Hierarchical Grocery Store Image Dataset with Visual and Semantic Labels"*, **WACV 2019**.
- **Lưu trữ nguyên bản:** Giữ nguyên ảnh gốc, [manifest.csv](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/MoneyLens_Real16_Grocery/manifest.csv) và [README.txt](file:///D:/doan2/docs/evaluation/real-images/grocerystore-real16/MoneyLens_Real16_Grocery/README.txt).

---

## 4. Tích hợp Intake & Khả năng sử dụng cho từng Pipeline

- **Tích hợp vào MoneyLens Intake:** Đã chạy `python ml/scripts/intake_real_images.py` (`ingested=16`), tạo ảnh chuẩn hóa loại metadata & thumbnail; toàn bộ 16 ảnh đang ở trạng thái **`label_status = NEEDS_LABEL_REVIEW`** và **`privacy_approved = false`** (không tự phê duyệt privacy hay ground truth).
- **Khả năng sử dụng theo từng Pipeline (sau khi chủ dự án xác nhận nhãn & `privacy_approved=true`):**
  - **Pipeline A (`Quick Scan Only`):** Chạy được ML Kit OCR / Image Labeling trên ảnh thật (lưu ý: bao bì chữ Thụy Điển/tiếng Anh, mặt trước nhiều ảnh không có barcode).
  - **Pipeline B (`Quick Scan + Product Memory`):** Phù hợp kiểm thử 4 cặp `PM01`–`PM04` (`reference` train → `memory_test` test) để đo tái nhận diện & tránh gọi Cloud.
  - **Pipeline C (`gemini-3.5-flash-lite`) & Pipeline D (`gemini-3.8-flash`):** Chạy được đối chứng trên nhóm `memory_test` + `unseen_to_product_memory` trong hạn mức `0/16` lượt gọi đã duyệt (chưa gọi Gemini ở bước này).
  - **SS-05 Training Dataset:** **Cấm đưa 16 ảnh này vào tập huấn luyện SS-05.**
