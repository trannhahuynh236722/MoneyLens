# SS-06 Gate 4A.3-P.1 · Recognition provenance và Parser V1

## Tóm tắt và trạng thái Git ban đầu

MoneyLens Mobile tại `D:\doan2`, branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Đọc bốn artifact Gate P, mã nguồn hiện tại và diff liên quan. `ReceiptReviewScreen.kt` đã có thay đổi tracked từ trước; các thay đổi Gate này được áp dụng trên đúng nội dung đang có. Parser, Quick Scan và các lớp SmartSnap đang là file untracked từ các gate trước. [Chẩn đoán Gate P](SS-06-gate4a3p-physical-device-recognition-diagnostics-report.md) · [Git trước/sau](../../qa/ss06-gate4a3p1/git-state-before-after.txt)

## Kiến trúc, attempt ID và trace

`QuickScanEngine.runQuickScan` xác lập UUID cho mỗi lượt PRODUCT. Review truyền UUID xuyên Quick Scan, Hybrid, merge và UI. `recognitionAttemptId` nullable để tương thích bản nháp cũ. Trace QA do Review tạo theo thao tác rõ ràng **Quét lại và lưu trace QA cục bộ**. Release kiểm tra `BuildConfig.DEBUG` cả ở cổng khởi tạo và lưu. Debug mặc định tắt. Các lần quét Receipt và các lần tự động quét lại không bật trace.

Mỗi stage có UUID, sequence, hash đầu vào khi có, SHA-256 của JSON evidence đầu ra, duration khi đo được, status và mã lỗi đã giới hạn. Không đẩy log exception, API hoặc analytics. Mã nhận diện QA không phụ thuộc DB hay Cloud. [Trace schema](../../qa/ss06-gate4a3p1/recognition-trace.schema.json)

### Ảnh, OCR và labeling

- **CAPTURE** băm bytes của tệp nguồn mà Quick Scan thực sự mở, lưu kích thước, định dạng MIME, số byte, tag EXIF và góc xoay Review yêu cầu. Metadata camera capture độc lập với EXIF chưa được truyền đến điểm này.
- **ORIENTATION** băm bitmap đã áp dụng EXIF và display rotation. Do không chạy lại ảnh vật lý, chưa xác minh hiện tượng double rotation trên thiết bị. Góc áp dụng và hai thành phần được ghi riêng để lần QA sau kiểm tra.
- **ROI/PREPROCESSING** dùng chung hàm tính pixel bounds với crop runtime. Trace ghi rõ nguồn ROI, tọa độ chuẩn hóa và pixel, phiên bản detector, score định vị khi có một detection, cùng hash ARGB riêng của ROI màu và ROI enhanced. Barcode và labeler dùng cùng ROI màu. Ảnh sau resize giữ kích thước thực tế trong digest.
- **OCR/IMAGE_LABELING** dùng đúng một OCR pass. Trên ML Kit, trace giữ native text, block text/geometry, line boxes, chuỗi flatten, parser input sau lọc và biểu diễn chuẩn hóa cùng các hash. Không tạo confidence OCR khi chưa có trong dữ liệu thu thập. Labeler có riêng input hash, kích thước, threshold và scores thật. Generic labels không được dùng để xác nhận SKU.

### Parser, ứng viên và confidence

V1 chỉ lấy hãng từ dictionary hiện có. Bỏ đường lấy ứng viên tên thứ hai khi lookup thất bại. Các dòng tên chưa gán vai trò được giữ trong extraction/draft và có thể hiện dưới dạng ứng viên cần xác nhận. Trace ghi tên/hãng/biến thể/quy cách cùng nguyên văn và biểu diễn chuẩn hóa các dòng. Không thêm alias dành riêng cho NIVEA/Creme và không sửa chính tả OCR. Barcode và tên heuristics chưa đủ để tăng lên IDENTIFIED nếu thiếu hãng và còn ứng viên tên chưa phân giải. Memory khớp theo tài khoản vẫn dùng chính sách hiện có. Đường giá và xác nhận giao dịch nằm ngoài trace và giữ nguyên.

### UI, user edit và cô lập bất đồng bộ

Hai phần OCR lấy đúng `productRawOcr` và `rawOcrPreview` với nhãn riêng. Legacy draft thiếu OCR gốc chỉ hiển thị đầu vào parser. Review kiểm tra cancellation và UUID trước khi commit kết quả local. Cloud callback hiện có thêm kiểm tra UUID và trạng thái đang quét ở điểm chuẩn bị và nhận kết quả, bên cạnh kiểm tra login/ROI. Không chạy Cloud để kiểm thử. Merge giữ user edit. Snapshot QA ghi tên/hãng/biến thể, nguồn Parser/Memory và cờ edit, bỏ nội dung title/merchant do người dùng nhập. Snapshot là thời điểm mapping của lượt đã yêu cầu, không ghi lịch sử chỉnh sửa sau đó.

### Private storage, retention và lỗi ghi

Trace JSON ở `noBackupFilesDir/product-recognition-qa/attempt-<uuid>.json`. Luồng ghi tạo file tạm và đổi tên khi hoàn tất. Giữ tối đa năm trace, dọn trace quá bảy ngày khi mở Review debug hoặc lưu trace mới. Cleanup chỉ chạm tệp có tên theo quy ước module trong thư mục này. Không có tác vụ chạy nền để dọn khi app chưa được mở. Lỗi tạo hash/ghi trả về thất bại cục bộ, không thay đổi kết quả nhận diện hoặc retry qua Cloud. JSON chứa OCR nhạy cảm tiềm tàng nên nằm trong vùng riêng, ngoài backup. Lượt này lưu metadata, hash và dữ liệu giai đoạn bằng text; không sao chép ảnh gốc hoặc bitmap vào kho QA.

## Cô lập V2, kiểm thử và an toàn

`ProductLayoutParser.kt` giữ nguyên và V1 vẫn là mặc định. Không chạy AVD, thiết bị thật hay cài APK. Chỉ compile/build cục bộ và chạy JVM qua cache offline. Không có upload, gọi Gemini/external AI, thay Billing, truy cập DB, tạo transaction hoặc thay đổi Admin Web. [Ma trận parser](../../qa/ss06-gate4a3p1/parser-regression-matrix.csv)

Gradle offline hoàn tất thành công với `:app:assembleDebug` và `:app:compileReleaseKotlin`. `:app:testDebugUnitTest` ghi nhận **43 PASS / 43 được chạy, 0 FAIL, 0 SKIP**. Phạm vi lọc gồm RecognitionProvenance, ProductLayoutParser, Focus/Visual Memory, Quick Scan, Hybrid/Fusion, Product Memory và Basket/Receipt. Kết quả chỉ xác minh built artifact và hành vi JVM. Compose trên thiết bị, luồng CameraX/ML Kit thực tế và bật/tắt trace trên máy thật chưa được kiểm thử.

## Git sau triển khai và trạng thái bàn giao

**PARTIAL_IMPLEMENTATION**. Mã đã build và 43 test JVM đã PASS. HEAD và branch giữ nguyên qua hai snapshot. Hash staged diff đổi từ `1e7ce1cc6e8fe02c5a2bcea75eb12e7067f2ebaf` thành `8677c8c0665dde380443d5b0d77be46d384e3430`. File test mới `RecognitionProvenanceTest.kt` xuất hiện ở trạng thái `AM`. Không có lệnh staging được thực thi trong gate này. Chưa xác định nguồn thay đổi index và giữ lại hiện trạng để owner đối chiếu. Hash porcelain đổi từ `110cf748e361866d13361eef1a8bbbf402a58cde` thành `ac3f5d97cf7b5e0fcdad881435a3b3a31008b03c` ở snapshot trước khi tạo tệp Git evidence. Gate chưa được nghiệm thu.

## Tệp và giới hạn

- Runtime: `ProductScanParser.kt`, `QuickScanEngine.kt`, `ProductRoiEvidence.kt`, `SmartSnapModels.kt`, `HybridRecognitionEngine.kt`, `ReceiptReviewScreen.kt`. Thêm `ProductRecognitionTrace.kt` và `RecognitionUiProvenance.kt`.
- Test: thêm `RecognitionProvenanceTest.kt`. Bàn giao báo cáo này và ba artifact dưới `qa/ss06-gate4a3p1`.
- Chưa có xác nhận thực tế thao tác Compose và file QA trên thiết bị. Phiên NIVEA gốc vẫn thiếu ảnh. JSON hash cho biết hai input có giống nhau hay không nhưng không thể tái tạo ảnh. Nếu owner cần replay, cần giữ riêng bản gốc đã duyệt và đối chiếu SHA-256 với trace.
- Gate tiếp theo cần owner duyệt: QA vật lý riêng với một attempt có trace, thu bản gốc riêng tư và đối chiếu hash người dùng chọn với OCR/labeling. Giữ Gate 4A.3 blocked cho tới khi có đủ dữ liệu theo điều kiện độc lập.
