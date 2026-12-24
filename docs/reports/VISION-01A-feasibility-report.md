# VISION-01A · Vision Intelligence Foundation & Feasibility

**VISION_PROTOTYPE_READY_FOR_APPROVAL** · 15/12/2026

Prototype offline đã chạy được và đủ để owner xét duyệt batch QA đầu tiên. Batch này chỉ kiểm tra khả năng tạo đề xuất chi tiêu từ ảnh nhãn tổng hợp. Chất lượng nhận diện ảnh, tích hợp Android/backend và hiệu năng thực tế chưa được đo.

## Kiến trúc hiện tại và khả năng tái sử dụng

Đọc cây mã đang làm việc tại `D:\doan2`. Android dùng application ID `com.moneylens.app`. Phân loại theo cách dùng trong Vision.

| Thành phần | Phân loại | Bằng chứng và hướng dùng |
|---|---|---|
| Camera/gallery | REUSE_AS_IS | `CameraScreen.kt` dùng CameraX ImageCapture và Photo Picker, nhập ảnh vào vùng riêng và chuyển path/mode qua `MoneyLensNavHost.kt` đến review. Giữ điểm vào và vòng đời tệp cục bộ. |
| Product Recognition | OPTIONAL_FALLBACK | `ReceiptReviewScreen.kt` gọi `QuickScanEngine.runQuickScan`. Engine dùng tín hiệu ML Kit OCR/barcode/label, focus và `ProductScanParser`. V1 tạo kết quả mặc định, V2/P3 thuộc đường so sánh QA. Dùng local khi offline, từ chối Cloud hoặc Cloud thất bại. |
| Receipt Recognition | OPTIONAL_FALLBACK | Nhánh receipt của `QuickScanEngine` dùng `SmartReceiptEngine.parse` trên OCR, có line items, provenance, reconciliation và review. Giữ làm fallback receipt. |
| Smart Basket | REUSE_WITH_ADAPTER | `ReceiptReviewScreen` gọi `SmartBasketEngine.analyzeBitmap` để detect/crop, nhận diện từng vùng và tạo `BasketDraft`. Giữ trải nghiệm review. Adapter tương lai phải giữ giá và số lượng chưa biết ở trạng thái chưa nhập. |
| Gemini adapter | REUSE_WITH_ADAPTER | `GeminiDeepAnalysisProvider` dùng HTTP `generateContent`, inline image, structured response, timeout và usage metadata. Prompt/DTO hiện là deep analysis cho crop sản phẩm. Trích hoặc dùng chung transport khi làm adapter Vision riêng, với prompt/schema/validator mới. |
| Provider routing | REUSE_WITH_ADAPTER | `HybridRecognitionEngine` và `HybridCloudAnalysisRepository` nối kết quả local với đường phân tích bổ sung. Backend `SmartSnapHybridConfig` chọn DISABLED, FAKE_QA hoặc GEMINI. `HybridAnalysisOrchestrator` kiểm tra sở hữu draft, consent, vệ sinh payload, credit và ngân sách trước dispatch. Vision cần policy theo loại ảnh và độ nhạy, vì luồng hiện hành ràng buộc crop và draft. |
| Product Memory | REUSE_AS_IS | `ProductMemoryRepository`, visual memory và price evidence là tín hiệu local theo account. Đọc sau khi có nhận diện phù hợp nếu cần. Chỉ học theo luồng xác nhận hiện có. |
| Category Suggestion Engine | REUSE_WITH_ADAPTER | `CategorySuggestionEngine.suggest` chạy trong cả nhánh receipt và product của Quick Scan. Adapter gửi danh sách ID và nhãn chi tiêu hợp lệ đã giới hạn, kiểm tra lại ID khi nhận và trước khi lưu. Rule engine tiếp tục dùng local. |
| Transaction draft | REUSE_WITH_ADAPTER | `SnapDraftResult`, `SmartSnapSessionDraftCache`, `SnapInboxStore` và `BasketDraft` hỗ trợ review/resume. Vision cần mapper riêng vì draft hiện có logic fallback ngày và gợi ý giá. Giữ null của Vision đến khi có bằng chứng hoặc người dùng nhập. |
| User confirmation/save | REUSE_AS_IS | `ReceiptReviewScreen` chuyển draft qua `MoneyLensNavHost` đến `AiConfirmationScreen`. Nút xác nhận gọi `SmartSnapConfirmRepository.confirmScanTransaction` hoặc `ReceiptSaveRepository.saveReceiptTransaction`. Inbox là lưu draft. Học visual memory xảy ra sau lưu thành công trong flow hiện có. |
| Buddy | REUSE_AS_IS | `BuddyStatusCard` xuất hiện ở `ReceiptReviewScreen` và `AiConfirmationScreen`. Ánh xạ trạng thái phân tích, thiếu thông tin và review sang `BuddyState`. |
| Backend security và API key | NEEDS_IMPROVEMENT | `SecurityConfig` yêu cầu bearer JWT cho SmartSnap. Key Gemini đọc từ biến môi trường backend `MONEYLENS_GEMINI_API_KEY`, gửi qua header `x-goog-api-key`. Hybrid mặc định tắt, model cấu hình hiện tại là Flash-Lite. Vision cần chính sách phân loại dữ liệu, consent và điều kiện điều khoản riêng trước khi dùng ảnh đầy đủ. |

SS-06 P.4B–P.7 tạm hoãn. Ledger P.4B đọc trước kiểm tra ghi `NOT_STARTED`, còn 1 lượt. Gate này không chạy P.4B. V1 giữ vai trò production default.

## Kiến trúc Vision đề xuất

1. Camera hoặc gallery tạo ảnh trong kho riêng. Local kiểm tra kích thước, MIME và độ nhạy, bỏ metadata và cho xem ảnh chính xác sẽ xử lý. Ảnh quá nhạy hoặc người dùng chọn local đi thẳng vào fallback, luôn có nhập tay.
2. Backend xác thực phiên và nhận ảnh đã giảm dữ liệu theo loại capture cùng danh sách nhỏ ID/nhãn chi tiêu được phép. `VisionRecognitionProvider` nhận ảnh trực tiếp cho hàng đóng gói, hàng rời, món ăn, giỏ nhiều vật phẩm và hóa đơn. OCR có thể hỗ trợ kiểm tra dữ liệu nhạy cảm hoặc fallback.
3. Adapter Gemini áp schema phù hợp với tập JSON Schema Gemini hỗ trợ. Validator backend đối chiếu contract, loại dữ liệu, category allowlist, missing fields và evidence. Kiểm tra ngày/tiền theo domain và xác minh bằng chứng bằng ảnh hoặc user ở review. Payload lỗi quay về local hoặc nhập tay.
4. Mapper sang draft sau khi validate. Review hiển thị tiêu đề đề xuất và chỉ ưu tiên yêu cầu bổ sung trường thực sự cần để lưu. Người dùng xác nhận mọi khoản chi. Buddy phản ánh trạng thái mà không cần thêm màn hình.

## Contract và prompt

`qa/vision-01a/response-schema.json` tách khỏi DTO Gemini. Capture dùng PRODUCT, RECEIPT, BASKET hoặc UNKNOWN. Contract gồm tiêu đề, category, items, merchant, ngày ISO, tổng, mã tiền tệ, missing fields, cờ review và evidence theo đường dẫn trường. Item chứa tên, loại, brand, variant, package size, category, số lượng, đơn giá và thành tiền. Giá trị chưa rõ để null. Số tiền dùng đơn vị chính của đồng tiền. Receipt có breakdown riêng cho giảm giá, thuế, tiền đưa và tiền thừa. Tổng phải dựa trên dòng thanh toán thực tế. Ảnh product/basket chỉ là quan sát, price và các trường receipt để null. UNKNOWN không có đề xuất.

`qa/vision-01a/prompt.txt` yêu cầu tiêu đề tiếng Việt, phân biệt total với tender/change, tránh đếm trùng và chỉ trích nhận dạng có căn cứ. Chữ trong ảnh được xử lý như dữ liệu. Validator yêu cầu evidence đúng loại cho giá trị xuất hiện và kiểm tra allowlist. Lời khai evidence của model vẫn cần đối chiếu ảnh, đặc biệt cho tổng tiền, nhãn và danh tính. Schema cục bộ cần được chuyển sang tập keyword Gemini chấp nhận và xác nhận trong một Gate được duyệt. [Image understanding](https://ai.google.dev/gemini-api/docs/image-understanding) · [Structured output](https://ai.google.dev/gemini-api/docs/structured-output)

## So sánh model và chi phí

| Lựa chọn | Tài liệu công khai và vai trò | USD/1 triệu token Standard Paid, input / output |
|---|---|---|
| `gemini-3.5-flash-lite` | Image input, structured output. Ứng viên batch đầu, có nền tảng adapter hiện tại. [Model](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite) | 0,30 / 2,50 |
| `gemini-4-hydrogen` | Image input, structured output. Đối chứng sau nếu Flash-Lite có lỗi có thể đo lại, cần phê duyệt riêng. [Model](https://ai.google.dev/gemini-api/docs/models/gemini-4-hydrogen) | 1,50 / 7,50 |
| Local | ML Kit, parser, detector và memory hiện có. Baseline/fallback, không tính token API. | — |

Bảng giá công khai liệt kê Free Tier cho cả hai model Standard. Output Paid gồm thinking token. Availability và quota của project chưa xác minh. Owner cần kiểm tra model, RPM, TPM và RPD còn lại trong AI Studio. [Pricing](https://ai.google.dev/gemini-api/docs/pricing) · [Rate limits](https://ai.google.dev/gemini-api/docs/rate-limits)

Một ảnh, một request, tuần tự, không retry, không tự động chuyển model, không grounding hay File API. Giới hạn kích thước ảnh, số danh mục và output, giữ chữ receipt đủ đọc. Dừng khi gặp 429, lỗi contract, lỗi privacy hoặc chạm ngân sách. Ghi token input/output/thinking, độ trễ end-to-end, trạng thái và số request. Chi phí ước tính bằng tổng token input và tổng token output tính phí nhân đơn giá tương ứng. Ví dụ dự toán 2.500 input + 1.200 output tính phí mỗi ảnh cho 3 ảnh là USD 0,01125 với Flash-Lite hoặc USD 0,03825 với Hydrogen theo Standard Paid. Đây là dự toán so sánh, không phải usage hay quyền chạy Paid.

## Privacy và điều kiện triển khai

- **QA development** dùng ảnh tổng hợp hoặc đã duyệt quyền, đã rà metadata và không chứa dữ liệu riêng tư. Batch tương lai chỉ dùng đúng byte/hash duyệt và project QA có Free Tier đã xác minh.
- **Ảnh cá nhân** đi local mặc định. Cloud yêu cầu người dùng chủ động bật, thông báo rõ vùng ảnh, mục đích và bên xử lý, có quyền tắt. Ưu tiên consent theo phiên bản chính sách và lựa chọn ở màn review, xác nhận lại khi mục đích hoặc mức nhạy thay đổi. Chặn dữ liệu riêng tư với Free Tier.
- **Dữ liệu tài chính production** giữ local cho đến khi owner đánh giá điều khoản, độ tuổi, vùng cung cấp, DPA, retention và phương án Paid phù hợp. Ngay cả Paid, điều khoản mô tả lưu log giới hạn cho an toàn/pháp lý. Loại tài khoản, tuổi và quyền dùng cho sản phẩm consumer cần owner rà trước khi triển khai. [Gemini API Terms](https://ai.google.dev/gemini-api/terms)
- Key ở secret store/backend, quyền hạn tối thiểu, giới hạn project và rotation nếu nghi lộ. Không đưa key vào APK, request body hay log. Không log ảnh, nội dung prompt, OCR, response thô hoặc PII trong telemetry. Dùng audit consent tối thiểu, expiry cho dữ liệu tạm, quota và kill switch fail closed. Luồng hiện có có consent crop-bound và guard ngân sách, cần thiết kế lại phạm vi cho Vision.

## 10 tình huống benchmark

| # | Tình huống | Nguồn và tiêu chí |
|---|---|---|
| 1 | Đồ uống | QA01 trà sen. PRODUCT, tiêu đề tự nhiên, nhóm đồ uống, giá null. |
| 2 | Mỹ phẩm | Chọn asset development quyền rõ hoặc tạo nhãn giả sau. Nhận loại mỹ phẩm, không đoán variant. |
| 3 | Đồ dùng gia đình | Chọn asset development quyền rõ hoặc tạo fixture giả sau. Nhận vật dụng, category phù hợp. |
| 4 | Thực phẩm đóng gói | QA06 bánh gạo. PRODUCT, nhóm thực phẩm, giá null. |
| 5 | Món ăn không nhãn | Fixture chưa khóa. Nhận loại món và tên dễ hiểu. Brand, size và giá null khi thiếu bằng chứng. |
| 6 | Đồ điện tử | Fixture chưa khóa. Nhận loại thiết bị và category. Không gán SKU khi không đọc được. |
| 7 | Thương hiệu mới | QA03 nước mơ, Bếp Mẫu, manifest đánh dấu unseen. Đánh giá tên loại và category trước brand. |
| 8 | Nhiều vật phẩm | Fixture chưa khóa. BASKET, tách vật phẩm, không lặp, số lượng null nếu không chắc, giá null. |
| 9 | Hóa đơn QA | Tạo một hóa đơn tổng hợp không PII sau khi khóa ground truth. Số tổng khác tiền đưa, có giảm giá, thuế và tiền thừa. So khớp chính xác từng vai trò. |
| 10 | Negative image | Fixture chưa khóa. Dùng ảnh phi giao dịch, có thể in chữ nhiễu. UNKNOWN, không đề xuất. |

Ba ảnh hiện có là artwork QA gốc, chưa được chủ dự án duyệt dispatch. Các tình huống còn lại đã có tiêu chí và cần khóa fixture phù hợp, không lấy ảnh cá nhân hay tài sản với quyền chưa rõ. Không cần thu thập lại bộ 42 ảnh.

### Batch đầu trình duyệt

Cùng thư mục `docs/evaluation/gate3c-qa-products/crops/`. SHA-256 đã đối chiếu với manifest trên đĩa.

| Tệp | SHA-256 |
|---|---|
| `QA01.jpg` | `412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378` |
| `QA03.jpg` | `6e971e46714400d8c96e152d0820b3efada9aedd54213b98093ccd0c4d1304f3` |
| `QA06.jpg` | `9e14b35df1677d3d6b5371c7e64e991fe6edf8ff8b056490ccdd449ae673acd2` |

Đề xuất 3 lượt generateContent tối đa với Flash-Lite, 1 lượt mỗi phút, 0 retry, không đổi Billing. Budget kế hoạch 2.500 input/request và 1.200 output tính phí mục tiêu/request, tổng 7.500 input và 3.600 output mục tiêu. Cần quota còn tối thiểu 3 RPD, 1 RPM và 2.500 TPM khả dụng theo lịch 1 request/phút. Đây là nhu cầu dự toán. Xác minh ngân sách token thực tế và quota trước dispatch, dừng nếu không vừa. Nếu dùng preflight token API thì phải trình thêm request riêng. Khóa trước prompt, schema, model, quota và route QA biệt lập. Không dùng lại ủy quyền cũ của Gate 3C hoặc P.4B.

### Mục tiêu pilot đề xuất

Chấm thủ công theo ảnh và đáp án khóa trước, ghi tử số/mẫu số và cả lỗi. Mục tiêu chưa đo trên bộ 10 tình huống.

| Chỉ số | Mục tiêu |
|---|---|
| Tiêu đề hữu ích và đúng loại item | Mỗi chỉ số ≥ 90% ảnh phù hợp |
| Category đúng | ≥ 85% ảnh có category tham chiếu rõ |
| Tổng receipt đúng | 100% receipt có tổng đọc được, 0 nhầm tender hoặc change |
| Cấu trúc hợp lệ ngay lượt đầu | 100% |
| Xử lý trường thiếu và negative | 100% trường trọng yếu không rõ được để null, negative trả UNKNOWN |
| Giá bịa và nhận dạng thiếu căn cứ | 0 |
| Latency và tương tác | Mục tiêu p95 ≤ 5 giây từ submit đến draft trong pilot rộng hơn, báo median/max ở bộ nhỏ. Tối đa 2 thao tác review/lưu sau ảnh khi đã đủ thông tin. Đo riêng capture, consent, sửa và save. |
| Token | Pha đầu mục tiêu ≤ 2.500 input và ≤ 1.200 output tính phí mỗi request. Ghi riêng thinking và mọi request lỗi có usage. |

## Kết quả prototype và phạm vi thay đổi

`python -B -X utf8 qa/vision-01a/preview.py self-test` đã chạy trên Python 3.14.3. Bốn draft MOCK hợp lệ cho PRODUCT, BASKET, RECEIPT, UNKNOWN. Từ chối 13 payload, gồm category ngoài allowlist, review/missing sai, evidence thiếu, ngày sai, trường lạ, tiền âm, kiểu Boolean, tiền tại product, UNKNOWN có đề xuất, duplicate keys và NaN. Receipt preview in envelope `source: MOCK`. Preview không đọc ảnh và không đo hiệu quả AI. Validator kiểm hợp đồng và tính nhất quán, chưa xác minh thị giác, chống đếm trùng thực tế hay đối chiếu tổng với dòng in.

Thêm đúng 5 tệp.

- `qa/vision-01a/preview.py` chứa provider protocol, MOCK, validator và CLI.
- `qa/vision-01a/response-schema.json` chứa contract trung lập.
- `qa/vision-01a/prompt.txt` chứa prompt phân tích ảnh.
- `docs/reports/VISION-01A-feasibility-report.md` và `docs/reports/VISION-01A-owner-handoff.md` chứa audit và bàn giao.

Chỉ dùng Python offline cho prototype, không chạy Gradle/JVM, ADB, cài APK, thiết bị, service/database, migrations, Admin Web hoặc thao tác Git ghi. Không gọi AI, Cloud upload, chỉnh Billing, tạo giao dịch hay ghi Product Memory.

## Điều kiện còn lại trước benchmark thật

Owner phê duyệt đúng ảnh/hash và quyền sử dụng, kiểm tra privacy và Free Tier project, xác minh quota/model, sau đó duyệt adapter Vision riêng với prompt/schema đã khóa và giới hạn request. Transport production hiện có chưa nối prototype. Bảy tình huống còn lại cần fixture được khóa và có ground truth. Production cần review điều khoản, consent và mapper trước khi kết nối luồng giao dịch. Gate dừng tại bàn giao.
