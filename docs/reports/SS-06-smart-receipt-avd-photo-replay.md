# SS-06 — Replay ba ảnh qua ML Kit trên AVD

**Ngày 12/12/2026 · MoneyLens_QA_Device, API 37 · APK V2 15389437**

Chạy đúng ba PNG đính kèm qua QuickScanEngine ở chế độ Receipt, gồm tiền xử lý, ML Kit và parser V2. Dùng AVD tạm chỉ đọc. Không thao tác trên điện thoại vật lý hoặc backend. Thời gian là số đo của một lượt theo thứ tự 1 → 2 → 3 và có thể gồm chi phí khởi động OCR.

| Ảnh | Kỳ vọng | Kết quả ML Kit và parser | Kết luận |
|---|---|---|---|
| 1. Hóa đơn Bách Hóa Xanh cận cảnh | Nhận diện hóa đơn hoặc đọc một phần; để trống tổng in vì cuối hóa đơn bị cắt | 38 dòng OCR, gồm tên cửa hàng, `PHIẾU THANH ToAN` và `SL`. Parser trả UNRECOGNIZED, merchant và tổng trống, 0 món. OCR 2.914 ms, cả lượt 3.036 ms. | FAIL phân loại hóa đơn |
| 2. Quả cạnh hóa đơn nhỏ | Nhận diện hoặc đọc một phần hóa đơn trong ảnh. Không điền trường thiếu chứng cứ | 13 dòng OCR. Parser trả UNRECOGNIZED, merchant và tổng trống, 0 món. OCR 2.319 ms, cả lượt 2.361 ms. | FAIL phân loại hóa đơn trong ảnh hỗn hợp |
| 3. Gấu bông có chữ trên áo | Báo chưa nhận diện được hóa đơn, không tự điền trường | OCR 0 dòng. Parser trả UNRECOGNIZED, merchant, tổng và danh sách món đều rỗng. OCR 87 ms, cả lượt 102 ms. | PASS đối chứng phi hóa đơn, riêng ảnh này |

Lượt instrumentation trả OK (1 test). Assertion tự động kiểm tra ảnh 3 và round-trip Snap Inbox. Hai ca hóa đơn được đánh giá FAIL theo bảng, dù lệnh instrumentation chạy thành công. Bản nháp QA ảnh 1 được lưu và đọc lại bằng store mới, giữ ghi chú sửa tay và giá chưa xác định. Chưa kiểm tra khôi phục màn hình sau khởi động lại tiến trình bằng ba ảnh này.

Đối chiếu ảnh 1 cho thấy ML Kit đã đọc được nhãn `PHIẾU THANH ToAN`. Bộ nhãn Receipt V2 hiện có `PHIẾU TÍNH TIỀN` nhưng thiếu `PHIẾU THANH TOÁN`, và nhóm tín hiệu còn lại chưa đủ với ảnh mất vùng tổng kết. Ảnh 2 có vùng chữ nhỏ và ít dòng OCR hơn; cần xem raw OCR tương ứng trước khi quy nguyên nhân cho crop hoặc parser riêng lẻ.

Bộ ảnh này không có hóa đơn trà sữa 27.000 ₫ hoặc ảnh đĩa ổi ban đầu. Kết quả chưa xác minh hai ca đó trên ảnh thật hoặc xác minh CameraX trên Vivo. Lượt này chỉ thêm instrumentation replay, không sửa mã sản phẩm.
