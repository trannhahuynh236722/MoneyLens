# MoneyLens · SS-06 Gate 3D.2 · Benchmark evidence completion

**Gate 3D.2 · CONDITIONAL PASS.** Gate 3D Final vẫn **BLOCKED**. Lượt này chỉ dùng QA offline và loopback mock. Không xác minh lại quota, không gửi ảnh ra Google, không gọi Gemini thật và không tạo one-shot claim thật. Các artifact của Gate 3D Final được bảo toàn.

## Provider evidence

Adapter có sink HTTP opt-in cho benchmark. Runner ghi body đã che key và mẫu credential nhận biết được, HTTP status, correlation ID và latency trước khi phân tích envelope và trước hậu kiểm SQL. Runner giữ structured output trước validator, outcome sau validator, token input/output khi provider cung cấp và mã lỗi. Production sử dụng phương thức cũ với sink tắt. Không log request headers hoặc response body của người dùng.

Test mới chuẩn bị ba lượt loopback độc lập với payload tổng hợp: HTTP 200 hợp lệ, HTTP 503 và HTTP 200 malformed JSON. Hàm Gateway mock kiểm tra evidence đã tồn tại rồi chủ động ném lỗi SQL giả lập. Runner vẫn ghi kết luận dừng. Kết quả thực tế của lượt test được ghi bên dưới.

## Offline Fusion và financial safety

Android JVM **4/4 PASS** cho `HybridRecognitionAndFusionTest`. Ca mới đưa DTO tổng hợp vào `SmartResultFusion` thực tế, xác nhận đồng thuận 250 mL ↔ 25 cl, xung đột giữ định danh local và yêu cầu review, giữ barcode và title do người dùng sửa, giá chưa rõ giữ null, không tự học Product Memory. Sau lượt JVM đầu tiên, ca loopback được chạy riêng và xuất artifact HTTP/validator. Lượt Gradle chạy lại PASS và log xác nhận đường replay Android đã đọc đúng file đó. Biến thể đồng thuận và mâu thuẫn được tạo bằng cách sửa bản sao DTO đã xác thực, luôn ghi MOCK. Không chấm accuracy Gemini thật từ các ca này.

MariaDB QA harness kiểm tra trước/sau ở hai tài khoản tổng hợp. Phạm vi gồm giao dịch, opening balance của ví không có hoạt động tài chính, credit, consent, dispatch và số reserve quota. Memory test dùng repository rỗng cô lập phía Android. Snapshot xác nhận giao dịch A/B đều 0 → 0, opening balance 500.000/700.000 ₫ giữ nguyên, credit A 9 → 9, B 9 → 8 sau một commit và một release ở hai lượt loopback. Dispatch và consent của B đều 1 → 3. Account reservation của A giữ 1, của B 1 → 3. Project reservation 2 → 4. Credit B giữ nguyên qua ca 503. Ownership test từ chối truy cập chéo. Chưa có snapshot Price Observation xuyên runtime.

## Kiểm thử và bằng chứng

- Lượt Maven đầu hết thời gian ở bước compile. Lượt chạy lại bằng JDK 21 **9/9 PASS**, gồm 8 runner test và 1 MariaDB Testcontainers 10.4.32 integration test. Ba ca loopback đều xác minh body, trạng thái và correlation ID đã lưu trước exception hậu kiểm. Ca hợp lệ ghi 17 input token, 9 output token gồm thinking, và validator ACCEPTED. Ca 503 xác minh redaction. Ca malformed giữ lại body và mã lỗi parse.
- Instrumentation trên MoneyLens_QA_Device **1/1 PASS**, bao phủ sáu JPEG đúng hash. Tên 1/6, hãng 0/6, biến thể 2/6, quy cách và lượng chuẩn hóa 6/6. Giá chưa biết giữ null 6/6. Memory retrieval không đánh giá được với gallery rỗng. Gemini NOT_RUN.
- HEAD trước/sau `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Dấu vân tay staging sau lượt này `e97724dc9c1641350cecd3257508153b53a97c44`, khớp mốc trước. Working tree chứa thay đổi code kiểm thử và artifact mới. One-shot claim thật vẫn chưa tồn tại.

[Mock evidence verification](../../qa/ss06-gate3d/gate3d2-mock-evidence-verification.json) · [Financial snapshot A/B](../../qa/ss06-gate3d/gate3d2-financial-snapshot.json) · [Fusion MOCK](../../qa/ss06-gate3d/gate3d2-fusion-mock.json) · [CSV sáu fixture](../../qa/ss06-gate3d/gate3d2-local-baseline.csv) · [Gate 4A](SS-06-gate4a-independent-local-benchmark-report.md)
