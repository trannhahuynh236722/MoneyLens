# MoneyLens · SS-06 Gate 4A · Independent local benchmark

**BLOCKED · INSUFFICIENT_SAMPLE.** Kiểm kê xác nhận 0 ảnh đủ điều kiện holdout độc lập. Các ảnh đã dùng để phát triển hoặc đánh giá trước đây được giữ trong cohort lịch sử tương ứng.

| Nguồn | Số mẫu | Phân loại |
|---|---:|---|
| QA01–QA06, nhãn sản phẩm tổng hợp có ground truth khóa | 6 file | REGRESSION, đủ điều kiện benchmark cục bộ sáu fixture |
| SS-05A sparse eval, ảnh giỏ tổng hợp có bounding box | 60 file | REGRESSION, đã dùng đánh giá detector |
| GroceryStore Real16 | 16 hồ sơ | REGRESSION, 4 gallery, 4 known query, 8 unseen query đã dùng trong benchmark trước. Không xác nhận file JPEG tương ứng qua kiểm kê IDE |
| Smart Receipt V3, ba ảnh dùng phân tích lỗi | 3 hồ sơ | DEVELOPMENT, không nhập lại ảnh riêng tư |
| Calibration và Independent Holdout | 0 đủ điều kiện | Chờ dữ liệu mới và nhãn khóa |

Còn thiếu **40 ảnh sản phẩm Việt Nam, 25 hóa đơn, 20 barcode, 10 giỏ nhiều sản phẩm và 5 ảnh nhiễu hoặc phi hóa đơn**. Mỗi nhóm cần nguồn, quyền sử dụng, ground truth và SHA-256. Dùng manifest intake hiện có để kiểm tra hash và provenance trước khi cấp split. Soát ảnh crop/chụp lại gần trùng trước khi đóng tập. Cần ảnh gallery chụp độc lập với query, phân biệt SKU known/unseen và đối chiếu Encoder V1 với tập huấn luyện.

## Hồi quy cục bộ trên sáu ảnh tổng hợp

Một lượt instrumentation PASS trên MoneyLens_QA_Device (emulator-5554) với ML Kit và Quick Scan hiện có. Sáu hash trùng manifest. Soát 66 JPEG cục bộ cho kết quả 0 nhóm trùng SHA-256 và 14 cặp ứng viên gần trùng theo dHash 64 bit, ngưỡng Hamming ≤ 5. Những cặp này cần rà soát trực quan nếu dùng để quyết định split.

| Chỉ số | Kết quả |
|---|---|
| Định danh đầy đủ gồm tên, hãng, biến thể và quy cách | 0/6 |
| Tên | 1/6 đúng, 5/6 sai |
| Hãng | 0/6 đúng, 4/6 sai, 2/6 thiếu |
| Biến thể | 2/6 đúng, 4/6 thiếu |
| Quy cách in, đơn vị và lượng chuẩn hóa | 6/6 ở cả ba trường |
| Giá quan sát chưa biết và số tiền gợi ý giữ null | 6/6 |
| Trạng thái router | 6/6 RECOMMENDED_INCOMPLETE, Memory QA rỗng |
| Quick Scan | Lượt đầu 11.744 ms. Năm lượt sau median 3.447 ms, p95 nearest-rank 4.179 ms. INSUFFICIENT_SAMPLE cho mục tiêu hiệu năng |

QA01–QA03 và QA06 có dấu hiệu gán nhầm hãng sang trường tên và ngược lại. QA03/QA04 còn sai ký tự hoặc dấu và QA03–QA06 thiếu biến thể. Đây là ưu tiên P1 cho việc phân biệt lỗi OCR với lỗi gán field bằng replay offline có bounding box. Latency là ưu tiên P2, cần đo lại với nhiều lượt cold/warm cùng điều kiện. Không sửa thuật toán dựa trên lần đo này.

## Chỉ số độc lập

Identity, brand, variant, size/unit, barcode, printed total, item precision/recall, detector precision/recall, counting MAE, Memory Top-1/Top-3 và latency đều **NOT_EVALUABLE** ở cohort độc lập. Mẫu số hiện tại là 0. Các mục tiêu 90% identity, 95% printed total, 98% barcode và p95 dưới 3 giây chưa được đánh giá. Số liệu regression lịch sử chỉ dùng làm ngữ cảnh, không đưa vào tử số hoặc mẫu số holdout.

## Backlog theo mức ưu tiên

- **P0** · Giữ đối chiếu giá, credit và tài khoản trong QA. Thêm ground truth giá không xuất hiện, barcode ngoài ROI và phi hóa đơn để đo false attribution và rò rỉ.
- **P1** · Thu và khóa ảnh rõ, khó đọc, cắt thiếu, có phản xạ và nhiều SKU. Tách lỗi OCR/preprocessing, ROI, detector recall, barcode, Product parser, Memory/Encoder, receipt classification/layout và Basket theo từng ảnh.
- **P2** · Đo cold/warm trên cùng AVD và cùng phiên bản runtime. Ghi P50/P95 cùng mẫu số. Đánh giá confidence và UI từ các ca thực tế sau khi có đủ dữ liệu.

Không đổi threshold, parser hay model. Không gửi ảnh ra Cloud. HEAD và staging khớp trước/sau theo báo cáo Gate 3D.2. Dừng ở Gate 4A.

[Manifest và checklist intake](../../qa/ss06-gate3d/gate4a-dataset-manifest.json) · [Per-image JSON](../../qa/ss06-gate3d/gate4a-per-image-benchmark.json) · [Field-level CSV sáu fixture](../../qa/ss06-gate3d/gate3d2-local-baseline.csv) · [Quy trình intake](../evaluation/real-images/README.md)
