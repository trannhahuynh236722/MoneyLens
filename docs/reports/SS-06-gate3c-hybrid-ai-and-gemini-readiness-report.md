# MoneyLens · SS-06 Gate 3C · Hybrid AI và Gemini Readiness

Ngày 13/12/2026 · Asia/Saigon

**QA tích hợp đạt. Số lượt Gemini thật trong Gate 3C: 0.** Luồng Product Review đã chạy qua AVD, HTTP QA, Spring Boot và MariaDB với FAKE_QA. Quyền gửi ảnh tới Gemini thật và quota thực tế của dự án còn chờ xác minh riêng.

## Kiến trúc trước và sau

Gateway, quota, credit, consent audit và provider dispatch đã có từ SS-03. Product Focus luôn trả trạng thái Cloud không khả dụng. Review cũ dùng hai khung cắt giữa thay cho ROI Product Focus, và Android gửi `PRODUCT_DEEP_ANALYSIS` trong khi gateway chấp nhận `DEEP_OBJECT`. HTTP E2E phát hiện lệch contract trước bước reserve credit.

Quick Scan giữ đường OCR, barcode, image labeling và embedding trên cùng ROI đã được nghiệm thu. Khi xác định được SKU từ bằng chứng cục bộ và Product Memory, Review giữ kết quả local. Khi thiếu tên, biến thể hoặc quy cách, Review có thể đề xuất phân tích sâu sau khi người dùng chọn vùng một sản phẩm. Nút mở hộp thoại xem crop và đọc trạng thái dịch vụ. Điều kiện gửi gồm phiên đang hoạt động, crop khớp vùng đã duyệt, đủ quota/credit, kiểm tra ảnh đạt và bốn xác nhận rõ ràng về gửi ảnh, đủ tuổi, nội dung crop và khu vực đủ điều kiện.

Ảnh JPEG mới bỏ EXIF/GPS. Raw OCR và barcode chỉ dùng kiểm tra trên thiết bị; payload Review chứa ảnh crop và consent theo hash, không có OCR hay barcode hint. Lỗi công cụ kiểm tra crop chặn gửi. Hóa đơn, nhiều mã, thiếu ROI được chọn và vùng không đủ chất lượng bị chặn trước dispatch. Đổi ROI hoặc phiên vô hiệu hóa consent và kết quả của request cũ. Dữ liệu Product Review được lưu vào Inbox trước dispatch để còn sau lỗi hoặc dừng app. Cloud result hiện trong Review để người dùng duyệt.

## Quyết định router

| Tình huống | Quyết định |
|---|---|
| SKU đủ bằng chứng trên thiết bị hoặc người dùng đã chốt ứng viên Memory | Dùng local. |
| Sản phẩm mới/chưa rõ biến thể, ảnh đủ rõ, ROI một sản phẩm đã chọn | Đề xuất Phân tích sâu. |
| Chưa chọn ROI, nhiều vật thể chưa phân biệt hoặc nhiều barcode | Yêu cầu chọn lại một vùng. |
| Mờ, hóa đơn, dấu hiệu nhạy cảm hoặc không kiểm tra được | Chặn gửi. |
| Hết quota/credit, offline hoặc provider tắt | Giữ Review local. |
| Đã chọn phân tích nhưng chưa xác nhận crop/tuổi/khu vực/quyền gửi | Chờ consent. |
| Kết quả Cloud mâu thuẫn với tên, hãng, biến thể hoặc quy cách local | Giữ giá trị local, hiển thị ứng viên Cloud và yêu cầu xác nhận thủ công. |

Review giữ field đã sửa và barcode local, kể cả khi request đang chạy. Kết quả Cloud đi qua StructuredResponseValidator rồi Result Fusion. Đề xuất giá từ Cloud không điền số tiền giao dịch. Giá thiếu bằng chứng tiếp tục là null. Đường lưu hiện có vẫn yêu cầu xác nhận giao dịch trước khi có thể học giá; Cloud không gọi đường lưu giao dịch, ví hoặc Product Memory.

## Consent và provider reliability

Khóa idempotency của Review ổn định theo tài khoản, draft và hash crop qua mở lại app. POST không tự retry, kể cả khi server trả 401. Android chỉ nhận kết quả về đúng login/ROI còn hiệu lực. Gateway giữ fingerprint, reserve/commit/release và lease hiện có. Với GEMINI, allowlist hash QA riêng và payload không chứa text hint là điều kiện trước reserve. Allowlist mặc định rỗng. Cơ chế này ngăn gửi ảnh người dùng tùy ý tới Gemini thật. Kiểm tra OCR/barcode và preview hỗ trợ phát hiện rủi ro trong QA, chưa phải xác minh độc lập rằng ảnh tùy ý không có mặt người hoặc dữ liệu riêng tư.

| Trường hợp | Hành vi hoặc bằng chứng |
|---|---|
| Thành công | Mock loopback và FAKE_QA, phản hồi có cấu trúc, đúng một dispatch trong ca AVD. |
| 429 | Mô phỏng backend, giữ giới hạn dự án và áp dụng cooldown. Android trả trạng thái hết lượt/tạm giới hạn. |
| 503 | Android test xác minh fallback tắt/không khả dụng. Mock loopback trả HTTP 503 thật cho adapter; đúng một dispatch 503 được ghi, credit ứng dụng được trả và quota provider không được hoàn. Chưa đo 503 từ Google. |
| Timeout hoặc mất kết nối | Android test IOException không tự POST lại. Backend test timeout đi vào `UNKNOWN_OUTCOME`; dịch vụ giữ lịch sử dispatch và quota đã dùng. |
| JSON sai, trường lạ, thiếu cấu trúc, unit không hỗ trợ | Validator từ chối dữ liệu không hợp lệ. Kết quả hợp lệ nhưng thiếu bằng chứng hiển thị thông báo và giữ Review. |
| Lease, restart và chạy đồng thời | MariaDB integration kiểm tra replay qua tái tạo service, thu hồi lease, phản hồi trễ và atomic concurrency/quota. |
| Hủy hoặc đổi phiên/ROI | UI bỏ kết quả đến muộn khi không còn đúng phiên/vùng hoặc hộp thoại đã đóng. JVM đã kiểm tra đổi tài khoản trong lúc chờ và hủy coroutine không gửi lại. Chưa tái hiện toàn bộ hoán vị hủy/đổi phiên đang dispatch trên AVD. |

## Mock HTTP E2E

AVD qua loopback 8082 tới Spring Boot, MariaDB Testcontainers 10.4.32, provider FAKE_QA. Dùng tài khoản QA A=101 và B=202. Màn Review mở crop của một bản nháp local tổng hợp. Khi chưa consent, nút gửi bị khóa và credit A vẫn 10. Sau consent và HTTP thành công, credit A còn 9, credit B giữ 10, ví A giữ 500.000 ₫ và số giao dịch giữ 0. Giá chưa biết vẫn null, Product Memory rỗng. SQL độc lập ghi 1 request SUCCEEDED, 1 dispatch SUCCEEDED HTTP 200, 1 consent audit, 1 RESERVE, 1 COMMIT và 0 giao dịch. Mock báo 280 token input và 120 token output, đây là số telemetry giả lập.

Ảnh AVD · [Xem crop và consent](../../qa/ss06-gate3c/consent.png) · [Kết quả trong Review](../../qa/ss06-gate3c/review.png).

## Model readiness và Free Tier

- `gemini-3.5-flash-lite` nhận ảnh, hỗ trợ structured output và thinking. Cấu hình ưu tiên của benchmark là `minimal`. Standard Free Tier công bố miễn phí input/output. Giá Standard Paid hiện công bố 0,30 USD input và 2,50 USD output trên một triệu token, gồm thinking ở output. Chưa có ngày ngừng được công bố. [Model](https://aistudio.google.com/docs/models/gemini-3.5-flash-lite) · [Giá](https://ai.google.dev/gemini-api/docs/pricing#gemini-3.5-flash-lite) · [Vòng đời](https://ai.google.dev/gemini-api/docs/deprecations)
- `gemini-3.8-flash` nhận ảnh và structured output, thinking `low/medium/high`. Standard Free Tier công bố miễn phí input/output. Giá Standard Paid hiện là 0,75/3,75 USD trên một triệu token tới hết 31/12/2026, rồi 1,50/7,50 USD. Chưa có ngày ngừng được công bố. [Model](https://aistudio.google.com/docs/models/gemini-3.8-flash) · [Giá](https://ai.google.dev/gemini-api/docs/pricing#gemini-3.8-flash) · [Vòng đời](https://ai.google.dev/gemini-api/docs/deprecations)
- Tài liệu model ghi endpoint `gemini-2.5-flash` cũ chuyển tiếp sang `gemini-3.5-flash-lite`. Provider hiện có tái sử dụng được cho các model đã cấu hình qua `generateContent`, JSON schema và thinking. [Danh sách model](https://ai.google.dev/gemini-api/docs/models)
- Hạn mức của dự án chưa được đọc bằng quyền xác thực. Các số từ SS-03 là lịch sử và giới hạn nội bộ, không phải quota còn lại hôm nay. Phải xác minh project Free Tier, RPM/TPM/RPD và tình trạng Billing trước benchmark. [Hạn mức Gemini API](https://ai.google.dev/gemini-api/docs/rate-limits)
- Điều khoản dịch vụ miễn phí hạn chế gửi dữ liệu cá nhân, bí mật hoặc nhạy cảm, và Google có thể dùng nội dung theo điều khoản Unpaid Services. Consent ứng dụng không thay thế điều khoản đó. Gate 3C không phê duyệt upload ảnh người dùng tùy ý. [Gemini API Terms](https://ai.google.dev/gemini-api/terms)

Mục tiêu sau duyệt là 0 VND với Free Tier đã xác minh. Ví dụ so sánh, 6 ảnh × 1.200 input + 1.024 output token cho Flash-Lite tương đương khoảng 0,01752 USD ở đơn giá Paid Standard, chưa gồm dịch vụ khác. Đây là kế hoạch tính chi phí, không phải quyền dùng Billing.

## Benchmark chuẩn bị cho lần nghiệm thu tiếp theo

[Manifest](../evaluation/gate3c-qa-products/manifest.json) có sáu ảnh nhãn hàng tổng hợp do MoneyLens tạo, gồm chữ rõ/chữ nhỏ, biến thể gần nhau và đơn vị ml, cl, dl, kg, g. Mỗi mục có ground truth và SHA-256 của JPEG cố định. Quyền tạo fixture đã biết; trạng thái duyệt gửi provider vẫn pending. Đây là tập benchmark có kiểm soát, chưa thay thế ảnh bao bì Việt Nam chụp thực tế có quyền sử dụng đã được xác nhận.

[Preflight offline](../evaluation/gate3c-qa-products/preflight.py) đã kiểm tra cả sáu hash, giới hạn kích thước, định dạng và metadata. [Worksheet](../evaluation/gate3c-qa-products/worksheet.csv) chuẩn bị so sánh Quick Scan, Quick Scan + Memory và Hybrid trên cùng crop, theo từng field, token, latency, số lượt và lỗi. Không suy ra accuracy từ JSON Real16 đã mất.

Runner test dùng lại Gateway trên MariaDB QA, được biên dịch và xác minh skip khi chưa cấp phép. Đường mới chỉ nhận approval file riêng cho Gate 3C, tối đa 8 hash nằm trong manifest mới, quota đã xác minh, Billing tắt và chỉ Flash-Lite. Kết quả dự kiến ghi vào tệp mới trong `backend/target`; không ghi đè lượt đã xuất. Gate này không có approval file và không mở khóa runner.

## Tệp và xác minh

- Android · `ReceiptReviewScreen.kt`, `HybridRecognitionEngine.kt`, `HybridModels.kt`, `CloudImageCropPreparer.kt`, `QuickScanEngine.kt`, `HybridCloudAnalysisRepository.kt`, `SmartResultFusion.kt`, `SmartSnapHybridDtos.kt`.
- Backend · `HybridAnalysisOrchestrator.java`, `FakeGeminiProvider.java`.
- Test/QA · `CloudPrivacyAndHybridRepoTest.kt`, `StructuredResponseValidatorTest.java`, `SmartSnapGate1QaTest.kt`, `QaFinanceServerRunner.java`, `FinanceQaSchemaSupport.java`, `HybridAnalysisOrchestratorTest.java`, `SmartSnapHybridMariaDbIntegrationTest.java`, `Real16GeminiBenchmarkTest.java`.
- Deliverables · ảnh AVD trong `qa/ss06-gate3c/`; bộ fixture, manifest, preflight và worksheet trong `docs/evaluation/gate3c-qa-products/`.

Backend targeted **24/24** đạt, gồm 5 integration MariaDB và mock Gemini qua loopback. Android JVM **20/20** đạt. AVD **3/3** đạt, gồm Product Review FAKE_QA, Product Focus cùng crop và Smart Receipt V3 review regression. Hai entry benchmark Gemini thật đều skip. Không gọi Google Gemini, không bật Billing, không thay encoder/model cục bộ, CameraX, parser Smart Receipt hoặc schema production.

Git trước Gate 3C có 275 dòng trạng thái ngắn. Sau khi thêm thư mục ảnh QA, Git có 276 dòng; một số tệp đã nằm trong thư mục untracked nên được gộp. Index và lịch sử Git giữ nguyên. Backend QA, container MariaDB và adb reverse 8082 được dọn sau khi kiểm thử.
