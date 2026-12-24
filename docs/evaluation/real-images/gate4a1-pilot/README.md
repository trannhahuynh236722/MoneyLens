# Pilot ảnh thật · Gate 4A.1

**READY_FOR_DATASET_INTAKE** · Mục tiêu 30 ảnh query + tối thiểu 4 ảnh gallery. Có thể chụp bằng camera thường và chuyển file gốc sang máy.

- [ ] 12 ảnh sản phẩm Việt Nam (PRODUCT)
- [ ] 7 ảnh hóa đơn (RECEIPT)
- [ ] 6 ảnh barcode (BARCODE)
- [ ] 3 ảnh giỏ nhiều SKU (BASKET)
- [ ] 2 ảnh nhiễu hoặc phi hóa đơn (NEGATIVE)
- [ ] 4 ảnh tham chiếu SKU, chụp riêng (GALLERY)

## Nộp ảnh

1. Đặt thư mục input **ngoài repository**, ví dụ `D:\MoneyLens-Pilot-Private\incoming`. Dùng tên `P001.jpg` (sản phẩm), `R001.jpg` (hóa đơn), `C001.jpg` (barcode), `B001.jpg` (giỏ), `N001.jpg` (nhiễu) hoặc `G001.jpg` (gallery). Mỗi tên chỉ có một file. Tên file chỉ mang ID, giữ tên gốc và nguồn trong bảng nhãn nếu cần.
2. Chụp thẳng, chéo và trong nhiều điều kiện sáng. Với hóa đơn, loại thông tin cá nhân, mã thanh toán và dữ liệu nhạy cảm trước khi nộp. Gallery và query cùng SKU phải là hai lần chụp độc lập, không dùng ảnh crop hoặc ảnh cùng bytes. Giữ các SKU chưa có trong gallery.
3. Sao chép [Ground truth mẫu](ground-truth-template.csv) sang thư mục riêng rồi điền bằng mắt, trước khi chạy AI. Tự xác nhận quyền sử dụng. Để trống trường chưa biết, dùng `expected_no_price=true` khi ảnh thực sự không có giá. Ghi dòng hàng, VAT và giảm giá của hóa đơn hoặc vùng/hộp và số vật thể của giỏ vào cột `details_json`. Giữ barcode dạng chuỗi để không mất số 0 đầu.
4. Chạy công cụ dưới đây sau khi rà soát ảnh. Công cụ tạo inventory, SHA-256, dHash và contact sheet cục bộ. Lần sau chạy với inventory cũ để xác minh hash. Không dùng kết quả trùng/gần trùng để tự duyệt split.

```powershell
powershell -NoProfile -File .\docs\evaluation\real-images\gate4a1-pilot\inspect-pilot.ps1 -InputDir D:\MoneyLens-Pilot-Private\incoming -OutputDir D:\MoneyLens-Pilot-Private\review
```

Thêm `-ExpectedInventory D:\MoneyLens-Pilot-Private\review\inventory.json` và chọn OutputDir mới để kiểm tra ID/hash khi nộp lại. File nhận diện ảnh gần trùng chỉ là danh sách cần xem bằng mắt. So theo cả phiên chụp, sourceImageId, crop và dữ liệu train/regression đã biết. Contact sheet chứa pixels ảnh đầu vào, giữ riêng.

## Khóa split

- **DEVELOPMENT** dùng chẩn đoán. **REGRESSION** giữ các fixture đã biết. **CALIBRATION** dùng chọn threshold. **INDEPENDENT_HOLDOUT** chỉ dùng sau khi khóa đầu vào, nhãn và pipeline.
- QA01–QA06, Real16 và các ảnh đã dùng chỉnh Smart Receipt giữ cohort cũ. Những ảnh pilot dùng chẩn đoán hoặc chọn threshold chuyển sang DEVELOPMENT/CALIBRATION.
- Dùng [manifest](manifest.json) để ghi split sau khi soát quyền và trùng lặp. Gallery là tập tham chiếu, ghi riêng. Có thể dùng [intake sản phẩm có sẵn](../README.md) để chuẩn hóa ảnh product ở bản sao cục bộ. Giữ pipeline intake cũ riêng khỏi hóa đơn và không dùng `--apply-labels` để cập nhật split pilot.
