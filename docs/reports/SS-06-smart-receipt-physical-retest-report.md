# SS-06 — Kiểm thử lại Smart Receipt trên điện thoại thật

**Ngày 12/12/2026, giờ Việt Nam · Workspace `D:\doan2` · `main` / `6fa0c67`**

**Build và xác minh APK PASS. Cài đặt và kiểm thử lại ảnh thật BLOCKED.** Hai lần chạy `adb devices -l`, trước build và sau xác minh APK, đều trả danh sách rỗng. Chưa xác minh được model/serial, ứng dụng đang cài, version code hoặc chữ ký của thiết bị. Không cài APK, không khởi động QA backend và không thu dữ liệu trên điện thoại trong lượt này.

## APK QA

- [MoneyLens-SS06-SmartReceipt-QA-0648f2f3.apk](../../app/build/outputs/apk/qa/MoneyLens-SS06-SmartReceipt-QA-0648f2f3.apk). Bản cố định theo hash, tách khỏi tên `app-debug.apk` dùng chung cho các build sau.
- Build từ working tree hiện tại bằng `gradlew.bat --offline -Pmoneylens.isolatedQa=true :app:assembleDebug` và dependency insight cho CameraX. Gradle xác nhận task build thành công, các task APK up-to-date. Không chạy suite test. Mốc 44 JVM và 2 instrumentation PASS thuộc lần [nghiệm thu QA trước](SS-06-smart-receipt-accuracy-fix-report.md).
- Package `com.moneylens.app`, versionName `1.0`, versionCode `1`, debuggable, min API 29, target API 36. APK có `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`. Kích thước 224.493.145 byte.
- SHA-256 APK `0648f2f343e96757fdc7f6c7fde82d2771695487af7880756f498419b0e8f2f4`.
- `apksigner verify --verbose --print-certs` xác thực chữ ký APK v2, một signer Android Debug, RSA 2048. SHA-256 chứng chỉ `8c570f58545c19d81cbd999927ae3c227b681914ab2c2c9d8f35eeb8a9f83161`.
- DEX trong APK chứa endpoint `http://127.0.0.1:8082/`, cùng dấu vết mã của bản sửa đã nghiệm thu như `receiptReadingOrder`, `getReceiptAnalysis` và thông báo chưa nhận diện được hóa đơn. Metadata trong chính APK và Gradle đều xác nhận CameraX core, camera2, lifecycle, video và view phiên bản **1.4.1**.
- Host không có listener TCP 8082 trong lần kiểm tra. Quick Scan và Review cục bộ có thể dùng để kiểm tra OCR. Các chức năng cần QA API sẽ phụ thuộc vào backend QA và USB reverse trên đúng serial khi môi trường QA được bật riêng.

## Điều kiện cài đè giữ dữ liệu

Sau khi chủ dự án kết nối và ủy quyền USB debugging, xác nhận thiết bị đích theo serial, model và trạng thái `device` qua ADB. Với ứng dụng đang có, đọc thông tin package/version bằng `dumpsys package com.moneylens.app`, lấy đường dẫn base APK bằng `pm path com.moneylens.app`, rồi đối chiếu chứng chỉ của base APK bằng `apksigner`. Xác nhận đây là cài đặt QA được phép cập nhật. Khi cùng package, chữ ký tương thích, version code hiện tại không cao hơn và Android/ABI phù hợp, dùng `adb -s SERIAL install -r <APK_QA>`. Sau cài, mở Snap Inbox và kiểm tra bản nháp trước khi tạo dữ liệu test mới. Nếu gặp lệch chữ ký, version, hay định danh, dừng ở bước cài đè để giữ nguyên ứng dụng và dữ liệu.

## Checklist kiểm thử cho chủ dự án

Dùng ảnh hoặc hóa đơn QA được phép kiểm thử. Giữ cùng ảnh gốc cho các lần đối chiếu. Thao tác đến Review hoặc lưu bản nháp QA vào Snap Inbox. Dừng trước xác nhận giao dịch tài chính và dùng Quick Scan cục bộ.

| Ca | Thao tác và điều kiện đạt | Bằng chứng trước | Kết quả ảnh thật sau |
|---|---|---|---|
| Trà sữa 27.000 ₫ | Quét cùng hóa đơn. Review có đúng một món trà sữa, tổng in và tổng dòng đều 27.000 ₫, ghi chú không lặp tổng. HĐ 1013003, giờ 18:07, ngày 10/12/2026 và thông tin thanh toán không thành món hay giá. | Chủ dự án từng thấy 6 dòng và tổng chi tiết 112.810 ₫. | BLOCKED |
| Ảnh ổi ở chế độ hóa đơn | Quét đĩa ổi có chữ bao bì. Kiểm tra cảnh báo chưa nhận diện, nút chụp lại và chụp sản phẩm, cùng form nhập tay. Merchant, món, tổng và VAT không tự điền từ chữ nền. | Chữ nền từng được hiểu là merchant; thiếu tổng và VAT. | BLOCKED |
| Hóa đơn nhiều món | Dùng hóa đơn có đối chiếu tay, ưu tiên hai món khác nhau cùng giá. Kiểm tra tên, số lượng, đơn giá nếu in, số dòng, tổng in và giảm giá/VAT nếu có. Nếu có hai tổng hợp lệ mâu thuẫn, app cần người dùng chọn hoặc nhập số tiền. | Chưa có ảnh chuẩn trước sửa trong lượt này. | BLOCKED |
| Snap Inbox và Quick Scan | Lưu bản nháp QA. Ghi lại merchant đã sửa, ghi chú, trạng thái, nguồn và số tiền để trống. Thoát/mở lại app và mở đúng draft. Các trường giữ nguyên. Bấm riêng **Chạy lại Quick Scan** và kiểm tra dữ liệu người dùng đã chỉnh vẫn được giữ, giá chưa biết vẫn để trống. | Trạng thái và nội dung từng có thể thay đổi khi mở lại. | BLOCKED |
| Chụp sản phẩm | Chuyển sang Product, chụp sản phẩm có nhãn rõ. Kiểm tra gợi ý theo bằng chứng ảnh, nhãn hoặc barcode nếu có. Khi không thấy giá thì để trống. Dừng ở review. | Chưa có bộ ảnh đối chứng trước sửa. | BLOCKED |

## Bằng chứng khi có Vivo và ảnh hợp lệ

1. Ghi serial đã xác minh, package/version, hash APK, tên ca và thời điểm bắt đầu. Thu Logcat theo PID của MoneyLens và cửa sổ thời gian của ca. Lọc lỗi OCR, xử lý bitmap và CameraX. Giữ Logcat gốc trên thiết bị và chỉ trích phần liên quan.
2. Trong Review, mở **Xem văn bản gốc từ ảnh** và lưu raw OCR của đúng ảnh QA sau khi che thông tin nhạy cảm. Ghi lại ảnh màn hình breakdown, số item, tổng in, tổng tính, trạng thái và nguồn. Logcat có thể không chứa OCR thô. Khi có quyền đọc dữ liệu app, chỉ trích draft QA đã định danh và các trường `receiptAnalysis`, `diagnostics` liên quan.
3. Thu `preprocessMs`, `ocrMs`, `totalMs` nếu draft QA có diagnostics. Có thể đo riêng thời gian từ khi chụp/chọn ảnh tới khi kết quả hiện bằng đồng hồ video. Giữ hai loại số đo riêng và ghi rõ ca nào là lượt đầu hoặc lượt chạy lại.
4. Đối chiếu ảnh, raw OCR, kết quả parser và UI để định vị lỗi. Đánh dấu từng ca PASS hoặc FAIL sau khi có bằng chứng vật lý. Các fixture QA chỉ hỗ trợ hồi quy phần parser.

## Vấn đề còn mở

Lỗi 112.810 ₫, chữ nền của ảnh ổi và thay đổi khi mở lại bản nháp đã có kết quả QA từ lượt trước, nhưng chưa xác minh lại trên ảnh và thiết bị thật. Chưa có lỗi vật lý mới được tái hiện hoặc dữ liệu latency/Logcat để đối chiếu. Lượt này chỉ build và tạo báo cáo, không sửa source, CameraX hoặc model, không gọi Gemini, không bật Billing, không truy cập production, không xác nhận giao dịch hay xóa dữ liệu. Giữ nguyên Git và dừng ở mốc bàn giao APK.

