# MoneyLens · SS-06 Gate 4A.3 · Real-world Product Parser Validation

**BLOCKED_DATASET_INTAKE · INSUFFICIENT_SAMPLE.** Thư mục `D:\MoneyLens-Pilot-Private\incoming` chưa tồn tại tại thời điểm kiểm tra bằng Android Studio và Windows. Không có ảnh DEVELOPMENT thực tế đủ điều kiện. Dừng ở Phase A.

## Kiểm kê và split

| Cohort | Đủ điều kiện | Mục tiêu |
|---|---:|---:|
| PRODUCT | 0 | 12 |
| RECEIPT | 0 | 7 |
| BARCODE | 0 | 6 |
| BASKET | 0 | 3 |
| NEGATIVE | 0 | 2 |
| **Tổng query** | **0** | **30** |
| Gallery | 0 | Tối thiểu 4 |

Manifest pilot hiện có giữ trạng thái `READY_FOR_DATASET_INTAKE`, gallery và holdout đều trống. Không gán split mới. Chưa có tệp để băm SHA-256, so trùng/gần trùng, đối chiếu quyền sử dụng, ground truth, phiên chụp độc lập của gallery/query hoặc corpus phát triển/huấn luyện. Công cụ `inspect-pilot.ps1` yêu cầu thư mục đầu vào hiện hữu, nên lượt này không chạy intake và không tạo inventory ảnh rỗng. [Hướng dẫn intake và gán split](../evaluation/real-images/gate4a1-pilot/README.md) · [Manifest pilot](../evaluation/real-images/gate4a1-pilot/manifest.json)

## Benchmark và an toàn

Manual ROI, automatic ROI, bốn cấu hình V1/V2 × màu/enhanced, accuracy, phân loại lỗi và latency đều `NOT_RUN`. Không có mẫu số thực tế để tính tỷ lệ. Gate 4A.2 vẫn là bằng chứng regression trên sáu ảnh tổng hợp. Kết quả cũ được giữ ở các artifact cũ. [Gate 4A.2](SS-06-gate4a2-product-parser-v2-report.md) · [Chẩn đoán Gate 4A.1](SS-06-gate4a1-local-recognition-diagnostics-report.md)

Đã đọc entry `QuickScanEngine.compareProductLayout`, phần gọi candidate trong `ProductScanParser` và trạng thái xác nhận của `ProductLayoutParser`. Không thay đổi mã nguồn hoặc pipeline. Không khởi động AVD, chạy lại regression hay tạo CSV/JSON kết quả lần này. Không gọi Gemini, gửi ảnh Google, xác minh quota, thay Billing, động đến one-shot claim hoặc kết nối DB production. Dừng ở Phase A theo điều kiện đầu vào.

## Quyết định và Gate 4A.4

**KEEP_V1 · INSUFFICIENT_SAMPLE.** V2 tiếp tục là candidate. Chưa có căn cứ chọn OCR màu làm mặc định riêng cho PRODUCT. Gate 4A independent holdout và Gate 3D thật vẫn BLOCKED.

Mở lại đánh giá khi có ít nhất một ảnh PRODUCT thuộc DEVELOPMENT với quyền sử dụng, nhãn tay, hash và nguồn chụp đã xác nhận. Ưu tiên 12 ảnh PRODUCT. So trùng với corpus cũ và xác nhận ảnh gallery/query chụp độc lập trước khi chạy. Dùng cùng OCR output cho V1/V2 trong từng nhánh, báo riêng manual ROI và automatic ROI, giữ số ca từ chối trong mẫu số thích hợp. Chạy regression an toàn ở lượt thực thi có dữ liệu.

## Git

HEAD trước lượt này `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Dấu vân tay staging trước lượt `1e7ce1cc6e8fe02c5a2bcea75eb12e7067f2ebaf`. Dấu vân tay porcelain trước lượt `68148b6f7ffa0433fb21317d6839f252a8cd39fb`. Sau lượt, HEAD và staging trùng mốc trước. Porcelain sau lượt là `ca655e5a204c8600421abb5e3492bce11f086026`; khi bỏ đúng đường dẫn báo cáo này, dấu vân tay khớp mốc trước. Báo cáo là tệp duy nhất được bổ sung.
