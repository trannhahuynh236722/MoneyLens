# SS-06 Gate 4A.3-P.2.1 · Trace recovery và offline parser comparison

**HOST_DEVICE_BRIDGE_UNAVAILABLE.** Owner đã hoàn thành lượt nhận diện Purité trên điện thoại thật. Hai lần kiểm tra ADB của phiên này thấy 0 thiết bị. Kết quả chỉ mô tả quyền truy cập hiện tại của phiên. Chưa xác định được trace có tồn tại trên điện thoại hay không.

## Thu hồi và xác minh bằng chứng

Hai đường dẫn kiểm tra `D:\MoneyLens-Pilot-Private\gate4a3p2` và `D:\doan2\qa\ss06-gate4a3p2` chưa tồn tại khi kiểm tra. `local.properties` và ADB trên PATH cùng trỏ tới Android SDK cục bộ. Source Gradle khai báo `applicationId = "com.moneylens.app"`, không có applicationId suffix trong file đã đọc. Phiên này chưa xác minh được APK/cấu hình thực tế đã cài, serial, model, quyền `run-as` hay khả năng đọc thư mục QA từ Device Explorer.

Đã đối chiếu báo cáo P, P.1, P.1.1, P.2, schema và ma trận hồi quy với source hiện tại. Source P.1 chỉ ghi trace Product trong debug khi opt-in, tại `noBackupFilesDir/product-recognition-qa/attempt-<uuid>.json`, tối đa năm lượt và retention bảy ngày. JSON không kèm ảnh. Retention, loại APK và opt-in là điều kiện của feature, chưa xác định điều kiện nào đã áp dụng trong lượt này.

Không có JSON ứng viên nên chưa xác minh UUID, timestamp dự kiến 18:30–18:33 ngày 14/12/2026, stage sequence/UUID, schema, ROI, orientation, hash ảnh hoặc hash evidence. Không copy trace, không tạo SHA-256 hoặc snapshot replay giả. Nếu khôi phục được trace, `outputHash` phải đối chiếu JSON evidence và được đánh giá riêng với digest ảnh nguồn, bitmap ROI và đầu vào OCR/labeling.

## OCR, ROI và parser

**OWNER_SCREENSHOT_OBSERVED.** Owner báo cáo cả OCR gốc và đầu vào parser đều hiển thị lần lượt `PURITÉ`, `DE PROVENCE`, `PREMIUM PERFUME`, `SHO3THUNDERARNS`. UI hiển thị tên `PREMIUM PERFUME`, hãng trống, ba ứng viên chưa phân vai, nhãn `Tableware`, giá chưa biết, confidence thấp và cần xác nhận. Chưa liên kết được UI, OCR và parser qua UUID. Lượt Quick Scan không được ghép với Smart Basket.

**INSUFFICIENT_LAYOUT_EVIDENCE.** Thiếu bounding boxes, kích thước ảnh, coordinate frame và ảnh gốc. Chưa đo được căn hàng, khoảng cách dọc, chiều cao chữ, panel adjacency, ROI contamination hoặc lỗi tập trung ở chữ nhỏ. Giữ nguyên văn dòng OCR thứ tư.

**SOURCE_VERIFIED.** `ProductScanParser.parse` chọn tên qua `scoreTitleLine`, tìm hãng bằng `detectBrand` trên văn bản đã nối và giữ lại ứng viên khác. Công thức điểm thưởng độ dài và thứ tự, trừ chữ số. Với các dòng owner cung cấp, `PREMIUM PERFUME` có điểm nguồn 44, cao hơn `DE PROVENCE` (40) và `PURITÉ` (36). Đây là suy luận giải thích lỗi gán descriptor thành tên, chưa phải kết quả thực thi. V1 không có đường dùng hình học để ghép hai dòng thương hiệu.

**SOURCE_VERIFIED.** `ProductLayoutParser.classifyText` phân vai ứng viên theo tín hiệu văn bản. `panelAround` dùng geometry để liên kết các dòng cùng panel. Khả năng xác lập một cụm chữ nhiều dòng và khả năng kết luận cụm đó là hãng cần được đo riêng. Chưa có bằng chứng V2 xử lý Purité tốt hơn.

**PARSER_REPLAY_UNAVAILABLE.** V1 và V2 đều chưa chạy vì không có đầu vào OCR gắn với attempt đã xác minh. Bảng CSV ghi rõ NOT_RUN cho từng trường. Không tạo hộp giả, không dùng Memory, không chạy lại OCR hoặc Quick Scan. Không chạy JVM suite, Gradle hay instrumentation. Không có số PASS/FAIL/SKIP của phiên này.

## Hybrid, UI và Basket

- `QuickScanEngine` dùng ROI màu để chạy labeling và ROI enhanced để OCR khi có vùng phù hợp. V1 không lấy generic label làm tên hoặc hãng. `CategorySuggestionEngine` có thể dùng label làm tín hiệu danh mục, nhưng rules hiện tại không có literal `TABLEWARE`. Không thể xác định label có bắt nguồn từ nền lọt vào crop.
- Chưa xác minh Hybrid assessment, nguồn name/brand/variant, Memory match, user edit hoặc UI mapping của attempt. Không suy ra một parser confidence từ trạng thái UI.
- `SmartBasketEngine` dùng OCR toàn khung để xếp hạng vùng, rồi OCR từng crop, chạy V1 và có thể tra Memory. Trong `SmartBasketAndReceiptCards.kt:206`, chỉ báo `Vùng #…` hiển thị `(det.detectionScore * 100).toInt()`. Nếu 36% thuộc chỉ báo này như mô tả, đây là điểm vùng detector. Chưa có trace Basket độc lập để xác minh ROI, OCR hoặc nguồn tên của item.

## Git và an toàn

Root `D:/doan2`, branch `main`. HEAD và staged diff hash khớp Gate P.2 và giữ nguyên trong hai snapshot của gate này. Hash trạng thái đầu phiên khác Gate P.2. Snapshot cuối loại đúng đường dẫn deliverable của P.2.1 và khớp hash đầu phiên. Chi tiết và số lượng file nằm trong [Git evidence](../../qa/ss06-gate4a3p2.1/git-state-before-after.txt).

Không sửa source hoặc test, không thay đổi index hay lịch sử Git. 0 Gemini request, external AI request, Cloud upload, Billing change, truy cập hoặc sửa DB, transaction, cài APK, scan vật lý mới hoặc scan AVD. Chỉ tạo báo cáo và các artifact QA ghi trạng thái bằng chứng.

## Ưu tiên kiến trúc và bước tiếp theo

1. Ưu tiên **Parser** sau khi có trace. Đánh giá cách giữ descriptor tách khỏi tên sản phẩm và gom các dòng cùng panel thành ứng viên hãng, với trạng thái chưa xác định khi thiếu bằng chứng.
2. Chỉ ưu tiên OCR hoặc ROI nếu trace cho thấy lỗi chữ nhỏ, sai thứ tự đọc hoặc nền lọt vào crop. Chỉ ưu tiên Fusion nếu dữ liệu cùng UUID chứng minh parser hợp lý nhưng downstream đổi nguồn hoặc giá trị hiển thị.

Nếu cần owner hỗ trợ, dùng **Android Studio → Device Explorer** trên phiên đang có thiết bị để mở thư mục hiện có `/data/user/0/com.moneylens.app/no_backup/product-recognition-qa/` và dùng **Save As** lưu đúng tệp `attempt-<uuid>.json` của lượt Purité vào `D:\MoneyLens-Pilot-Private\gate4a3p2\recovered`. Dừng tại P.2.1, chờ bằng chứng và owner duyệt.
