# SS-06 Gate 2 — Chẩn đoán trước kiểm thử Vivo V20

**Ngày 12/12/2026, giờ Việt Nam · Workspace D:\doan2 · Gate 1 PASS theo báo cáo trước.**  
**Kết quả: BLOCKED cho kiểm thử thiết bị thật.** Đã hoàn tất đối chiếu mã nguồn và xác định các điều kiện chặn QA hiện tại. Hai tình huống OCR do chủ dự án cung cấp là bằng chứng quan sát, chưa được chạy lại.

## 1. Thiết bị và Android

Hai lần chạy `adb devices -l` trong lượt này chỉ thấy `emulator-5554`, model `sdk_gphone16k_x86_64`. Không có Vivo V20 ở trạng thái `device`, `unauthorized` hoặc `offline`. [Báo cáo Gate 2A](SS-06-gate2a-physical-camera-report.md) từng ghi nhận thiết bị báo model `V2022`; chưa có thông tin nhà sản xuất hoặc xác nhận đó là Vivo V20 của lượt này. Mã model lịch sử chưa đủ để gán serial hiện tại.

| Hạng mục Vivo V20 | Kết quả |
|---|---|
| Serial, nhà sản xuất, model từ Android | BLOCKED |
| Phiên bản Android, API, ABI | BLOCKED |
| Camera trước/sau và quyền CAMERA | BLOCKED |
| Package MoneyLens đã cài, versionName/versionCode, PID | BLOCKED |
| Wi-Fi, IP, route, reverse mapping và cấu hình QA của APK đang cài | BLOCKED |

## 2. CameraX và màn hình đen

- [CameraScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt#L76) kiểm tra thiết bị/quyền và lấy provider bất đồng bộ. `isInitializing` chuyển về false khi nhận provider, trước lúc bind và trước khung hình đầu tiên. Vì vậy trạng thái UI có thể hết tải dù preview chưa stream. Quyền được đọc qua `remember(context)`, nên cần kiểm tra thực tế đường từ chối rồi cấp lại quyền.
- [CameraScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt#L181) bind Preview và ImageCapture theo lifecycle. Đổi ống kính làm effect chạy lại. Code unbind trước khi kiểm tra ống kính đích rồi bind lại, tạo khả năng có khoảng trống preview trong lúc đổi. Nếu đích không khả dụng, nhánh đó thoát sau khi đã unbind. Có xử lý lỗi provider/binding ở UI và unbind khi dispose.
- [CameraScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt#L730) chuyển kết quả `onImageSaved` hoặc `onError` sau `takePicture`. Source chỉ xác nhận callback tồn tại. Chưa có log thời gian init, camera permission, bind, rear/front, khung hình đầu, capture, release, timeout hay crash từ Vivo. [Logcat Gate 2A lưu trong repo](../../qa/ss06-gate2a/emulator-20261211-2255/app-logcat-excerpt.txt) là evidence emulator.
- **Chưa phân loại được màn hình đen.** Một lần chuyển ngắn kết thúc ở `STREAMING` và khung hình thật phù hợp với chuyển trạng thái; đen kéo dài sau bind, không stream hoặc lặp lỗi cần chẩn đoán riêng. Chưa mở hoặc đổi camera trên Vivo, chưa đo latency và chưa xác nhận lỗi CameraX, HAL hay lifecycle trên máy.

## 3. Hóa đơn 27.000 ₫

| Quan sát do chủ dự án cung cấp | Đường xử lý trong mã và điều kiện để xác nhận |
|---|---|
| Tổng đúng 27.000 ₫ | [ReceiptScanParser.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/ReceiptScanParser.kt#L38) gom tổng rõ ràng theo từ khóa, đọc số trên cùng dòng hoặc dòng kề, khử trùng giá trị tổng và dùng parser cơ sở khi thiếu tổng rõ ràng. Cần text OCR nguyên gốc để xác nhận nhánh đã chọn; một kết quả đúng chưa chứng minh độ chính xác chung. |
| Merchant `OVO` đáng ngờ | [ReceiptParser.kt](../../app/src/main/java/com/moneylens/app/data/ocr/ReceiptParser.kt#L58) ưu tiên từ khóa merchant ở sáu dòng đầu, sau đó lấy dòng đầu qua lọc trong năm dòng đầu; chuỗi ba chữ như `OVO` có thể qua nhánh dự phòng. `ReceiptScanParser` chuyển merchant từ parser này vào draft. Cần ảnh gốc, text có thứ tự dòng và tên cửa hàng đối chiếu để phân biệt OCR đọc sai với parser chọn sai. |
| Ghi chú lặp số tổng | [ReceiptScanParser.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/ReceiptScanParser.kt#L48) thu dòng chữ có giá sau lọc từ khóa và giới hạn tóm tắt ở năm dòng. [QuickScanEngine.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L351) nối trực tiếp các dòng đó vào `note`; `evidenceNotes.distinct()` xử lý một trường riêng. Dòng tổng bị OCR làm mất từ khóa hoặc nhãn tổng ngoài bộ từ khóa có thể lọt vào note. Chưa có text/draft để xác nhận dòng nào lọt, hoặc note đến từ lần phân tích/merge nào. |
| Dòng sản phẩm thiếu | [SmartReceiptEngine.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/SmartReceiptEngine.kt#L129) parse raw text thành item có cấu trúc bằng quy tắc dòng, mẫu số lượng × đơn giá và nhận diện giá cuối dòng. [ReceiptReviewScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L340) parse lại `rawOcrPreview` cho review, đồng thời lấy ghi chú từ draft sau merge. Giới hạn năm dòng áp dụng cho tóm tắt. Cần đối chiếu từng dòng ảnh → OCR → item có cấu trúc → UI để tìm nơi mất dòng cụ thể. |

## 4. Ảnh ổi và chữ nền

- [QuickScanEngine.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L303) vào nhánh Receipt theo `scanType`, gọi parser rồi tạo `RECEIPT_SCAN`. Không có cổng xác nhận ảnh là hóa đơn ở nhánh này trước khi đưa text/merchant vào draft. Thiếu giá dẫn đến `PARTIAL` hoặc `UNCLEAR_IMAGE` theo điều kiện; trường merchant, note và text vẫn có thể hiện. `BuddyState` và `analysisStatus` là tín hiệu UI/kết quả, chưa đủ để xác nhận loại tài liệu. VAT vẫn có thể null khi thiếu dòng thuế hợp lệ.
- [ImagePreprocessor.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/ImagePreprocessor.kt#L40) xử lý ảnh cho Quick Scan, gồm hiệu chỉnh hướng, giới hạn kích thước, đánh giá chất lượng và tùy đường xử lý có tăng tương phản OCR. [QuickScanEngine.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L47) dùng ML Kit Text Recognition với bitmap, còn [ReceiptOcrEngine.kt](../../app/src/main/java/com/moneylens/app/data/ocr/ReceiptOcrEngine.kt#L71) có đường OCR riêng cũng dùng ML Kit. OCR nhận chữ trên bao bì là hành vi phù hợp với nhận dạng văn bản. Chưa có cặp ảnh gốc/ảnh xử lý/khung chữ để quy lỗi cho resize, tương phản hoặc crop.
- [SmartSnapModels.kt](../../app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapModels.kt#L194) giữ raw preview và evidence riêng. SmartReceipt có provenance `OBSERVED` và `DERIVED` cho item; [ReceiptReviewScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L1106) còn xét provenance khi xử lý item quan sát được. Provenance mô tả nguồn hoặc cách suy ra trường, tự nó không xác thực tài liệu, merchant hay VAT.
- **Xác nhận từ mã:** thiếu kiểm tra loại tài liệu trước khi phân tích Quick Scan Receipt và điều kiện lọc chưa chặn mọi chữ ngữ cảnh. **Giả thuyết cần replay:** đoạn chữ cụ thể đã đi qua bộ lọc nào, ngưỡng nào đáng thay đổi, và ảnh xử lý có làm mất chi tiết dòng hàng hay không.

## 5. Backend và kết nối QA

| Kiểm tra | Kết quả |
|---|---|
| Cổng 8082 | `Get-NetTCPConnection -LocalPort 8082 -State Listen` không có dòng kết quả. Backend QA hiện không lắng nghe. |
| MariaDB QA | `docker ps` không có container đang chạy. `docker ps --all` xác nhận `moneylens-qa-mariadb-d1b` ở trạng thái `Exited (0)`. |
| URL build | [app/build.gradle.kts](../../app/build.gradle.kts#L35) khóa isolated QA vào `http://127.0.0.1:8082/`; debug thường có thể override, mặc định `http://127.0.0.1:8081/`. Base URL APK Vivo chưa xác minh. [Debug network config](../../app/src/debug/res/xml/debug_network_security_config.xml) cho phép cleartext cho các tên/địa chỉ dev được khai báo, gồm loopback và địa chỉ emulator `10.0.2.2`. |
| USB/LAN | [Gate 1](SS-06-gate1-qa-e2e-acceptance-report.md) sử dụng backend bind loopback qua `adb reverse tcp:8082 tcp:8082`. Loopback trên điện thoại trỏ về điện thoại; đường LAN trực tiếp không khả dụng với cấu hình bind/URL QA hiện hành. Ngay cả reverse cũng cần Vivo được ADB nhận và host có listener. Chưa đo IP, route, firewall hoặc reachability LAN từ Vivo. |
| Category API | Mã định tuyến `GET /api/v1/finance/categories` theo JWT subject, có lọc type và archived. Chưa có HTTP response vì QA đã dừng. [CategoryController.java](../../backend/src/main/java/com/moneylens/backend/category/CategoryController.java#L25) · [CategoryRepository.java](../../backend/src/main/java/com/moneylens/backend/category/CategoryRepository.java#L42) |
| Expense fixtures | [FinanceQaSchemaSupport.java](../../backend/src/test/java/com/moneylens/backend/qa/FinanceQaSchemaSupport.java#L157) khai báo 10 shared active, 11 user 101 active, 12 user 202 active, 13 user 101 inactive. Với subject QA tương ứng user 101 và mặc định chỉ active, kỳ vọng 10/11, loại 12/13. Chưa xác minh dữ liệu đang có trong DB hoặc API thực tế. |

## 6. Ưu tiên và kiểm thử mục tiêu

| Mức | Bước tiếp theo sau khi được duyệt | Điều kiện kiểm thử |
|---|---|---|
| P0 · Điều kiện chạy | Kết nối và ủy quyền USB đúng Vivo V20. Xác nhận APK và endpoint isolated QA. Khôi phục QA theo quy trình Gate 1 khi được phép, ưu tiên USB reverse để giữ backend bind loopback. | Kiểm tra serial, manufacturer/model, API/ABI, package/version/PID, quyền và thiết bị Camera2. Xác nhận listener 8082 và MariaDB QA trước khi thử HTTP. Từ Vivo kiểm tra Category GET type EXPENSE với tài khoản fixture, HTTP 200 và bộ ID theo mục 5; kiểm tra lỗi có thể hiểu được khi mất reverse/QA dừng. Nếu có yêu cầu LAN riêng, cần cấu hình QA LAN cô lập được duyệt và thử từ phone qua IP host, với kết quả listener, route, firewall và HTTP tách riêng. |
| P1 · Camera | Đo trước khi sửa. Nếu tái hiện đen kéo dài, gắn trạng thái preview với stream và xem lại thứ tự kiểm tra lens/bind/unbind. | Lặp 5 cold open và 10 lần rear → front → rear, lưu Logcat theo serial và đồng hồ video từ thao tác tới khung hình đầu. Thử deny/grant lại, background/foreground, rời và mở lại màn hình. Chụp ảnh QA vào draft, xác nhận callback success, ảnh đọc được/đúng hướng; thử lỗi ghi có kiểm soát bằng test harness để xác nhận callback error và có thể thử lại. Đối chiếu provider, session, release, lỗi và crash; đặt ngưỡng latency sau khi có baseline Vivo. |
| P1 · Receipt false positive | Thêm kiểm tra độ phù hợp tài liệu trước khi tự điền các trường Receipt, giữ đường nhập tay. | Replay ảnh ổi và ảnh bao bì có giá, rồi so với hóa đơn thật, hóa đơn mờ/crop và ảnh xoay. Ảnh phi hóa đơn không tự điền merchant/item/tổng/VAT như dữ liệu hóa đơn đã xác nhận; VAT và tổng chưa biết giữ rỗng. Kiểm tra cả UI fallback và draft/provenance, chỉ dùng OCR local. |
| P1 · Merchant và item | Replay bản gốc 27.000 ₫ trước khi chọn sửa merchant fallback, mẫu dòng hàng hay tiền xử lý. | Xác nhận tổng 27.000, merchant theo nhãn ảnh gốc hoặc cần xác nhận nếu bằng chứng yếu, đủ dòng có chứng cứ; thử dòng tách tên/giá, số lượng × đơn giá, giá xuống dòng và VAT không in. Kiểm tra review giữ chỉnh sửa người dùng, item suy ra vẫn có provenance phù hợp. |
| P2 · Note và evidence | Lọc dòng tổng/thanh toán khỏi item summary trước khi dựng note; giữ raw OCR và evidence để đối chiếu. | Replay nhiều dòng 27.000 (tổng, khách trả, thành tiền), hai tổng khác nhau, và hai item cùng giá nhưng khác tên. Note không lặp tổng; item hợp lệ không bị gộp theo giá; tổng mâu thuẫn yêu cầu xác nhận. |

P0 ở đây là điều kiện chặn nghiệm thu. Chưa có đủ log hoặc replay để ghi lỗi CameraX hay preprocessor cụ thể là P0. Nhiệm vụ tiếp theo là **thu một bộ evidence có định danh Vivo V20**, gồm ADB + Logcat/video mở và đổi camera, cùng ảnh gốc và OCR thô của hai ca. Sau đó xác minh QA GET theo đường được duyệt và chỉ mở phần triển khai có điều kiện tái hiện rõ.

## 7. Git trước và sau

`git --no-optional-locks status --porcelain=v1 -uall`, branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`.

| Porcelain | Trước | Sau |
|---|---:|---:|
| ` M` | 63 | 63 |
| `A ` | 2 | 2 |
| `AM` | 13 | 13 |
| `??` | 820 | 821 |
| Tổng | 898 | 899 |

Chênh lệch danh sách status là báo cáo này. Diff đã stage trước lượt: 15 tệp, +710. Diff chưa stage trước lượt: 76 tệp, +14.793/-1.977. So sánh status theo đường dẫn và mã trạng thái, không phải so sánh nội dung từng byte.

Lượt này chỉ ghi báo cáo. Không có thao tác sửa ứng dụng, model, Git index, dữ liệu hay hợp đồng API. Không khởi động backend/container, không gọi endpoint, Gemini hoặc production, không tạo/xóa giao dịch. Dừng ở preflight.

