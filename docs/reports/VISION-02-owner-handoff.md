# VISION-02 · Bàn giao owner

**VISION_02_QA_INTEGRATION_READY · 4/4 milestone đạt**

M1–M4 đạt trong phạm vi QA cô lập. Gemini khóa, production tắt. Các checkpoint trước được giữ để đối chiếu.

## Checkpoint Android ban đầu (lịch sử)

QA01 đã chạy từ Android Retrofit đến controller backend trong harness loopback rồi về màn review. App đề xuất **Trà sen ít đường**, danh mục **Đồ uống** và để trống giá. Kiểm thử đã sửa tên, danh mục, nhập 25.000 VND và xác nhận thử đúng một lần trong bộ nhớ.

**21/21 backend, 21/21 Android JVM, 3/3 emulator** trong hai lượt. Debug APK build thành công và Kotlin Release biên dịch thành công. SHA-256 APK `e29c4a009e53f6d29d55f2817dba1a62d635ab27cda0d71ca21d2a19bb5637c3`. [Ảnh QA](../../qa/vision-02/screenshots-overview.png) · [Kết quả replay](../../qa/vision-02/integrated-replay-evidence.json)

QA cần hai cờ `moneylens.isolatedQa=true` và `moneylens.visionProductQa=true`. Backend QA bật profile `vision-qa`, chọn `REPLAY_QA` hoặc `FAKE_QA`. Production chưa bật. Không có request Gemini, upload, thay đổi Billing hay ghi transaction thật.

Còn thiếu mapping category tài khoản, cấu hình currency và xác nhận SmartSnap qua repository cô lập. Camera/gallery đầu vào, xoay màn hình thực tế và điều kiện lỗi mạng trên wire chưa được nghiệm thu. Chế độ Gemini của đường mới đang bị khóa trong khi chờ nối consent và quota guard.

Batch tiếp theo chỉ là đề xuất năm ảnh QA tổng hợp với SHA-256 và điều kiện đồng thuận theo ảnh. [Manifest chờ duyệt](../../qa/vision-02/proposed-live-batch.json) · [Báo cáo kỹ thuật](VISION-02-android-integration-report.md)
## Checkpoint bổ sung

Bằng chứng bổ sung thay thế phần mô tả khoảng trống phía trên. M1 và M2 đạt trong phạm vi QA cô lập. Android dùng danh mục số qua CategoryService, hai hồ sơ QA VND/USD có timezone riêng, và SmartSnap confirmation qua Spring loopback với JWT QA. Kiểm tra lưu lặp trả cùng giao dịch cho cùng key và payload. Kho chỉ tồn tại trong bộ nhớ, Spring harness xác minh vắng DataSource.

M3 PARTIAL. Sáu test fake transport đạt. Gemini vẫn bị khóa. Quyền draft/claim bền vững và transport giới hạn response/cancellation chưa tích hợp. M4 PARTIAL. Các lượt chạy lại xác minh camera ảo, mở/hủy picker, Activity recreation và mất kết nối tới backend cục bộ. Các ca system picker chọn/chọn lại, xoay thực, session/lifecycle và lỗi wire còn thiếu bằng chứng như ghi trong báo cáo kỹ thuật.

Tiến độ 2/4. Tình trạng `VISION_02_QA_INTEGRATION_PARTIAL`. Lượt đối chiếu phát sinh 0 Gemini request và 0 cloud upload. [Ảnh QA bổ sung](../../qa/vision-02/completion-screenshots-overview.png) · [Bảng batch chờ duyệt](../../qa/vision-02/completion-proposed-live-batch.md) · [Safety audit và hash APK](../../qa/vision-02/completion-safety-audit.json)

Lượt kiểm tra hiện tại xác minh SHA-256 của APK Debug khớp audit. Gradle offline báo thành công cho assembleDebug, assembleDebugAndroidTest và compileReleaseKotlin, 75 task up-to-date. Ca system picker chọn album QA trả `OK (0 tests)` với bản test đã cài trước đó. Sau khi cài lại cả hai APK lên MoneyLens_QA_Device, runner tìm thấy lớp test nhưng không trả kết quả trong khoảng 77 giây và phiên shell bị dừng. Ca này còn thiếu kết quả.

Lượt tiếp tục giữ trạng thái PARTIAL. Backend đạt 8/8 test cho đường fake transport sau khi yêu cầu phê duyệt theo đúng JPEG đã sanitize. Claim bền vững và route ảnh QA còn thiếu. Runner AVD tìm đúng một ca chọn album, bắt đầu rồi hết giới hạn 55 giây trước khi có kết quả. Năm hash ảnh nguồn và hash APK Debug khớp hồ sơ. Gemini 0 request, production vẫn tắt. Chi tiết và giới hạn xác minh nằm trong báo cáo tích hợp.

## M3 hoàn thành trong QA

Tiến độ VISION-02 hiện là **3/4**, trạng thái tổng thể **VISION_02_QA_INTEGRATION_READY · 4/4 milestone đạt**

M1–M4 đạt trong phạm vi QA cô lập. Gemini khóa, production tắt. Các checkpoint trước được giữ để đối chiếu.

## Checkpoint Android ban đầu (lịch sử). Route ảnh QA đã chạy qua Spring Tomcat với JWT, consent theo đúng ảnh nguồn và payload đã sanitize, claim trên đĩa, quota Hybrid, HTTP mock loopback và validator của Product Vision. Kết quả tạo draft review với số tiền chưa biết. Kho QA không có giao dịch sau nhận dạng.

Regression offline **30/30**. Có bằng chứng từ chối user/token/ảnh không khớp, claim đồng thời và sau restart Spring, giới hạn response khi đọc, không theo redirect và hủy qua API. Kho test dưới `backend/target` và Spring không có DataSource. Gemini vẫn khóa, production tắt, 0 Gemini request và 0 upload. M4 và batch live không được chạy trong lượt này. [Chi tiết cấu hình và bằng chứng](VISION-02-android-integration-report.md)

## M4 · Kết quả lượt AVD

M4 vẫn **PARTIAL**. Picker mở và chạy được đến Collections, nhưng ca chọn ảnh không thấy album QA qua accessibility. Lượt sau sửa kết thúc sau 26,248 giây với lỗi selector thay cho watchdog 55 giây. Chưa có bằng chứng URI, SHA-256 ảnh đã chọn, chọn lại hoặc hủy sau khi đã có ảnh.

Compose trên MoneyLens_QA_Device đạt 5/5 ca mục tiêu. Hai ca loopback đạt, gồm lỗi HTTP cho nhập thủ công và replay ghi đúng một giao dịch QA. Luồng ảnh chọn trước có 4 click semantics, 2 thao tác nhập text và 0 thao tác picker. Android JVM đạt 17/17. Debug APK, AndroidTest và Kotlin Release build thành công. Các ca orientation thật, stale session và các lỗi wire còn thiếu được liệt kê trong báo cáo tích hợp. [Báo cáo và bằng chứng M4](VISION-02-android-integration-report.md) · [Ảnh xác nhận lưu QA](../../qa/vision-02/m4-replay-screenshots/06-confirmation-success.png)

## Blocker M4 hiện tại

**VISION_02_QA_INTEGRATION_PARTIAL · 3/4.** MediaStore xác nhận fixture QA01 đã publish, đúng album, kích thước, MIME, byte và SHA-256. Photo Picker v17 trên MoneyLens_QA_Device không hiện album QA trong Collections sau khi cuộn. Vì vậy vẫn thiếu chọn ảnh, xác minh URI trả về, import qua picker, chọn lại và hủy khi đã có ảnh. Chưa đo luồng đầy đủ từ picker tới xác nhận.

Xoay thật, Home/return và wire fault đã có kết quả PASS. Wire test xác minh một POST mỗi kịch bản, lỗi rõ ràng, giữ ảnh và cho nhập tay. Đổi phiên QA trong lúc request chờ cũng đã kiểm tra qua phản hồi thật từ loopback. Android Debug QA phân loại EOF khi đọc JSON là phản hồi sai định dạng. JVM 17/17, Debug APK, AndroidTest APK và Kotlin Release build thành công. Không chạy Gemini, không chạy batch, production giữ tắt. [Bằng chứng chi tiết và giới hạn](VISION-02-android-integration-report.md)

## M4-A.1 hoàn thành

Photos trên AVD QA đã chọn và trả URI cho đúng QA01 và QA02. App đọc được cả hai URI và lưu private image đúng từng byte, đúng SHA-256. QA02 xuất hiện trong review và hủy lần mở picker tiếp theo giữ nguyên file QA02. Ca đo dùng Spring REPLAY_QA và kho QA cô lập đạt 1/1 trong 79,711 giây.

**Đo từ gallery đến xác nhận QA01:** 5 click trong app, 2 tương tác picker, 2 thao tác nhập text, 5 lệnh cuộn Compose, 0 lần cuộn picker. Picker launch đến callback import là 19,2 giây. Phép đo preselected ở checkpoint cũ vẫn được giữ riêng. Đây là số đo instrumentation.

**VISION_02_QA_INTEGRATION_READY · 4/4 trong phạm vi QA.** Điều kiện chạy Gemini thật vẫn là mục riêng, với owner phê duyệt payload và live batch. Production tắt, 0 request Gemini và 0 cloud upload. [Bằng chứng và lần lỗi/rerun](../../qa/vision-02/m4-photos-tab-discovery/README.md) · [Kết quả đo](../../qa/vision-02/m4-photos-tab-discovery/review-measurement/picker-results.json)






