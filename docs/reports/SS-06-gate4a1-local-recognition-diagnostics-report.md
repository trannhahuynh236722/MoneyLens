# MoneyLens · SS-06 Gate 4A.1 · Chẩn đoán nhận diện cục bộ

**Chẩn đoán regression hoàn tất. READY_FOR_DATASET_INTAKE.** Gate 4A vẫn BLOCKED vì chưa có holdout hợp lệ. Không sửa parser, tiền xử lý hoặc ngưỡng để tối ưu sáu ảnh tổng hợp.

## Vì sao hãng đúng 0/6

ML Kit trên bitmap màu đọc đúng chuỗi hãng **6/6**. Bitmap OCR xám/tăng tương phản đọc đúng **5/6**. Trong đó QA02 đọc “Vườn Mẫu” thành “Vườn Mầu”. Sau OCR, không chuỗi hãng nào được nhận dạng bởi từ điển hãng hiện tại. Parser chấm tên bằng số chữ cái, chữ số và thưởng dòng sớm, không dùng kích thước/vị trí box để gán vai trò. Fallback hãng lấy ứng viên tên thứ hai, trừ khi nó trùng tên đã chọn. Kết quả là bốn ca lấy tên sản phẩm làm hãng, hai ca bỏ hãng dù OCR đọc được.

| Ảnh | OCR tiền xử lý đáng chú ý | Parser thực tế | Phân loại |
|---|---|---|---|
| QA01 | Vườn Mẫu · Trà sen · it đường | Tên/hãng bị đảo. Chuẩn hóa biến thể vẫn ra Ít đường. | **C** |
| QA02 | Vườn Mầu · Trà sen · Không đường | Tên/hãng bị đảo. Bitmap màu đọc đúng Vườn Mẫu. | **C, D** |
| QA03 | Bếp Mẫu · Nước mo · Vi gừng | Tên/hãng bị đảo. Cả hai bitmap đọc Nước mo. Bitmap màu đọc Vị gừng, parser vẫn để biến thể trống. | **A, B, C, D** |
| QA04 | Hạt Mẫu · Sữra đậu nành · Nguyên vị | Bitmap màu đọc đúng tên. Tên đã chọn cũng là ứng viên thứ hai nên fallback hãng trả null. Nguyên vị nằm ngoài tập mẫu hiện tại. | **B, D** |
| QA05 | Đồi Mẫu · Cà phê rang · Rang đậm | Tên đúng. Fallback hãng trả null. OCR đọc được Rang đậm, parser bỏ trống biến thể. | **B** |
| QA06 | Gạo Mẫu · Bánh gạo · Vị mè | Tên/hãng bị đảo. OCR đọc được Vị mè, parser bỏ trống biến thể. | **B, C** |

**E và F.** A/B dùng đúng ROI tay `[0,0,1,1]`, giữ cả bốn dòng ở 640×560. Box hãng nằm khoảng y=88–130, tên y=209–261, biến thể y=302–362, quy cách y=414–451. Đây là bố cục sáu fixture, không phải quy tắc gán nhãn chung. Detector V2 chạy riêng trả **NO_OBJECT 6/6** trên nhãn tổng hợp, nên luồng ROI tự động có thể yêu cầu chọn vùng. Điều này không giải thích việc đảo trường trong replay đã chọn toàn khung. Router offline ở trạng thái thiếu bằng chứng **6/6**, Memory trống, không dùng confidence làm thước đo đúng/sai.

Replay giữ nguyên **identity 0/6, tên 1/6, hãng 0/6, biến thể 2/6, quy cách chuẩn hóa 6/6, giá chưa biết null 6/6**. Nhánh OCR màu là đối chứng, chưa thay vào pipeline. Chênh chữ QA02/QA04 và QA03 cho thấy ảnh hưởng của biến đổi pixel trong lượt đo, chưa chứng minh ưu thế trên ảnh thật. [Ảnh gốc](../../qa/ss06-gate3d/contact-sheet.png) · [OCR, box, ứng viên, ROI và profile](../../qa/ss06-gate3d/gate4a1-ocr-and-profile.json) · [So sánh từng trường](../../qa/ss06-gate3d/gate4a1-field-comparison.csv)

## Hiệu năng trên MoneyLens_QA_Device

Dùng wall time, median thông thường và p95 nearest-rank. Đây là lượt đầu của tiến trình instrumentation, không có đảm bảo cache hệ điều hành hoặc dịch vụ ML Kit ở trạng thái cold. Đo tách công đoạn sau pipeline nên không cộng các số vào wall time. OCR, barcode và labeling chạy đồng thời.

| Mẫu | n | Median ms | P95 quan sát ms |
|---|---:|---:|---:|
| Lượt đầu QA01 | 1 | 2.735 | Không đủ mẫu |
| Năm ảnh khác sau lượt đầu | 5 | 1.552 | 1.675 |
| Năm lần lặp cùng QA01 cuối chuỗi | 5 | 945 | 1.322 |

Lượt đầu đo preprocessing 71 ms, OCR 2.289 ms, barcode 949 ms, labeling 1.953 ms. OCR là nhánh dài nhất được ghi. Latency lịch sử **11.744 ms không tái hiện**. Lượt cũ không có timestamps từng stage nên không quy được chính xác nguyên nhân. Lượt mới ghi nhận tải pipeline ML Kit chiếm phần lớn hơn decode hoặc parser. Detector được bỏ qua trong đo chính với ROI tay.

| Đo phụ trên sáu ảnh sau warm-up | Median ms | P95 quan sát ms |
|---|---:|---:|
| Decode / EXIF / orientation-resize | 2,35 / 0,27 / 0,02 | 16,66 / 0,72 / 0,04 |
| Contrast / toàn preprocessing có quality và ảnh đầu ra | 3,61 / 30 | 19,14 / 94 |
| Detector init / tổng detector | 30,5 / 149 | 43 / 611 |
| Tạo OCR client / OCR bitmap tiền xử lý | 0,43 / 416 | 18,62 / 704 |
| Tạo đối tượng encoder / embedding gồm lazy init | 0,05 / 38,38 | 3,44 / 215,21 |
| Parser / Memory lookup / Router gồm Memory | 6,94 / 1,48 / 10,31 | 9,49 / 9,44 / 24,07 |

Chi tiết từng ảnh và thời gian barcode/labeling nằm trong JSON. Không dùng các mẫu nhỏ này để công bố SLA hoặc accuracy thực tế.

### Thử tái sử dụng tuần tự

Một fixture QA01 đã warm-up chung, năm cặp fresh/reused, đổi thứ tự mỗi cặp. OCR text, số box detector và số chiều embedding giữ nguyên trong thử nghiệm. Thời gian tính bằng ms (median / p95 nearest-rank).

| Công đoạn | Tạo mới mỗi lượt | Dùng lại |
|---|---:|---:|
| Khởi tạo OCR client | 0.37 / 0.75 | 0.01 / 0.02 |
| OCR process | 278.25 / 538.4 | 260.89 / 280.63 |
| Detector tổng | 101.39 / 191.79 | 83.62 / 111.26 |
| Detector init | 25 / 78 | 0 / 0 |
| Encoder tổng | 42.14 / 112.02 | 25.48 / 28.98 |
| Encoder init | 8 / 50 | 0 / 0 |

Tái sử dụng trên một luồng có thể giảm chi phí init LiteRT. Chênh median OCR process nhỏ trong phép thử, trong khi chi phí lấy OCR client đã thấp. Thiết lập test không đo resident memory, hàng chờ concurrency hay lifecycle nhiều phiên. Chưa đổi cách sở hữu client/interpreter của runtime. [Profile từng cặp](../../qa/ss06-gate3d/gate4a1-serial-reuse-profile.json)

## Intake và kiểm thử

- Pilot mở nhận **30 query + 4 gallery**, hiện **0 ảnh mới đã duyệt**. Có manifest, mẫu nhãn, checklist, mã ID và script tạo contact sheet, SHA-256, exact/dHash duplicate review. Smoke dùng 3 ảnh tổng hợp gồm một cặp cùng bytes, phát hiện 1 nhóm trùng và xác minh lại SHA-256 thành công. Hồ sơ ảnh riêng để ngoài Git. [Bộ intake](../evaluation/real-images/gate4a1-pilot/README.md) · [Ground truth template](../evaluation/real-images/gate4a1-pilot/ground-truth-template.csv) · [Manifest](../evaluation/real-images/gate4a1-pilot/manifest.json)
- AVD instrumentation **2/2 PASS** qua hai lượt: chẩn đoán sáu fixture và profile tái sử dụng tuần tự QA01. Targeted JVM filters cho Fusion, Product Focus và Quick Scan **BUILD SUCCESS**. Replay Fusion qua DTO mock đã lưu giữ nguyên nội dung Memory và Price Observation hai tài khoản cô lập sau khi xóa cache và đọc lại từ đĩa, mỗi tài khoản 1 entry và 1 observation trước/sau. Đây là snapshot Android offline, không chạy luồng tài chính. [Snapshot](../../qa/ss06-gate3d/gate4a1-fusion-observation-snapshot.json)
- Ưu tiên tiếp theo là thu dữ liệu thật và khóa nguồn/quyền/split. Kiểm tra quy tắc gán vai trò theo bằng chứng layout trên DEVELOPMENT trước, rồi xác nhận không tác động ROI, giá và các ca Receipt dùng chung nếu sau này đổi preprocessing. Không tối ưu ngưỡng trên holdout.

Dừng tại Gate 4A.1. Không có Gemini request, ảnh gửi Google, quota check, thay đổi Billing, one-shot claim hay kết nối DB production. Chỉ assemble APK instrumentation nội bộ để đo AVD.
