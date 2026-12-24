# MoneyLens V2 · VISION-02 Android QA integration

**VISION_02_QA_INTEGRATION_READY · 4/4 milestone đạt** · 15/12/2026

M1–M4 đạt trong phạm vi QA cô lập. Gemini khóa, production tắt. Các checkpoint trước được giữ để đối chiếu.

Replay QA01 chạy qua Android Retrofit, endpoint Vision QA của backend và màn review trên emulator. App hiển thị **Trà sen ít đường**, **Đồ uống**, để trống số tiền và giữ bước xác nhận. App đã được build cho Debug QA và mã Kotlin Release đã biên dịch. Production chưa kích hoạt tính năng.

## Kiến trúc tích hợp

- Camera và gallery tiếp tục dùng entry SmartSnap hiện có. Khi vào review với mode Product trong Debug bật flag, `ReceiptReviewScreen.kt` gọi màn Vision QA. Các build khác tiếp tục vào luồng review hiện tại. Release dùng entry no-op.
- Android dùng auth snapshot hiện có, Retrofit và OkHttp. Request chỉ chứa SHA-256 của QA01 hoặc khóa fixture FAKE_QA do người dùng chọn. Repository kiểm lại phiên trước khi áp kết quả, không retry POST, không theo redirect. Request scope theo ảnh và phiên đăng nhập, có thể hủy. Ảnh đã chọn được giữ khi lỗi, hủy hoặc nhập tay.
- Backend thêm route `POST /api/v1/smart-snap/vision-product-qa` trong package Hybrid, thừa hưởng Spring Security JWT. Endpoint yêu cầu chọn fixture rõ ràng, chỉ nhận digest đã duyệt hoặc khóa fake và không nhận ảnh. Không dùng credential Gemini, kho dữ liệu tài khoản hay transaction service. `DISABLED` là mặc định, `FAKE_QA` trả dữ liệu tổng hợp, `REPLAY_QA` phát lại candidate text thật đã làm sạch metadata. `GEMINI` từ chối request. Lớp provider trực tuyến, ownership/consent ảnh upload và quota dành cho live Product Vision chưa tích hợp. Các guard Hybrid hiện tại được bảo toàn.
- Validator Java dùng contract năm chuỗi, một final candidate STOP, một text part và tùy chọn thoughtSignature opaque. JSON trùng khóa, field lạ, category ngoài danh sách và dữ liệu giá/giao dịch bị từ chối. Observation được ghi nhãn chưa xác minh. Replay fixture giữ nguyên text từ phản hồi thật có SHA-256 `12c225074ba5be0793a25e8c0a1b7ec438f52fcfe3f272c9b26c4503f737fd7f`, loại signature và metadata riêng tư khỏi tài nguyên server. [Nguồn và baseline](../../qa/vision-02/baseline.json)

## Cấu hình QA

Build với `-Pmoneylens.isolatedQa=true -Pmoneylens.visionProductQa=true`. Flag Vision yêu cầu isolated QA, cố định base URL `http://127.0.0.1:8082/`. Release chỉ biên dịch entry no-op. Trong môi trường backend cô lập, bật profile `vision-qa` và đặt `moneylens.vision.product-mode=REPLAY_QA` hoặc `FAKE_QA`. Chỉ sử dụng QA session và server cô lập. Endpoint hoàn toàn vắng mặt khi profile tắt.

Emulator đã được kiểm thử bằng harness JDK loopback gọi đúng controller và validator của app backend, dùng session tổng hợp và không khởi động Spring database. Kiểm thử này xác minh Android Retrofit thực sự trao đổi với endpoint trong harness. Nó chưa nghiệm thu khởi động toàn bộ backend profile với JWT và cơ sở dữ liệu cô lập.

## Review và xác nhận

Review giữ ảnh, Buddy, tên và danh mục có thể sửa, ngày ghi nhận mặc định theo timezone thiết bị và quan sát có thể mở rộng. Transaction validation hiện hành yêu cầu số tiền dương và danh mục EXPENSE đang hoạt động, có quyền dùng theo user. Wallet tùy chọn. Merchant, ngày mua và brand không cần để xác nhận thử. QA dùng VND như luồng SmartSnap hiện tại. Cấu hình tiền tệ theo tài khoản và ánh xạ category thật vẫn cần nối trước khi dùng ngoài QA.

Fixture ID như `qa-drinks` chỉ ánh xạ sang nhãn QA. Xác nhận thử gọi callback trong bộ nhớ và chặn lần xác nhận tiếp theo. API lưu giao dịch hiện có chưa được nối với màn thử, nên các fixture ID không thể đi vào dữ liệu thật. Trong kịch bản QA, sau khi ảnh có sẵn, người kiểm thử nhấn nhận diện, sửa tên và danh mục, nhập 25.000 VND rồi xác nhận thử một lần. Các chỉnh sửa là dữ liệu kiểm thử, giá gốc từ provider vẫn chưa biết. Không đo số tap từ lúc mở camera hoặc qua system Photo Picker.

## Kết quả kiểm thử

| Hạng mục | Kết quả |
|---|---|
| Backend | 21/21 kiểm thử offline gồm 6 ca mới và 15 hồi quy Hybrid/privacy/validator. Harness wire cũng chạy thành công. |
| Android JVM | 21/21 kiểm thử hồi quy Hybrid/privacy/confirmation. |
| Emulator MoneyLens_QA_Device | 3/3 test trong hai lượt. Kiểm tra QA01 qua loopback, loading, sửa tên/danh mục, amount, ngày ghi nhận, nút lưu bị khóa khi thiếu amount và sau xác nhận, unknown, hủy và nhập tay giữ ảnh. |
| Build | Debug APK và AndroidTest APK thành công. `:app:compileReleaseKotlin` thành công. |
| Phạm vi chưa đo | Camera shutter và system Photo Picker chưa được tự động hóa trong lượt này. Chưa test xoay màn hình thực tế, network failure trên wire hoặc luồng lưu thật với dữ liệu tài khoản cô lập. |

Lượt screenshot đầu có hộp thoại System UI của AVD che review. Sau khi đóng hộp thoại, lượt chạy lại đạt và là nguồn ảnh bàn giao. [Replay đã kiểm tra](../../qa/vision-02/integrated-replay-evidence.json) · [Kết quả emulator](../../qa/vision-02/emulator-instrumentation-repeat.txt) · [5 ảnh màn hình](../../qa/vision-02/screenshots-overview.png)

Debug APK tại `app/build/outputs/apk/debug/app-debug.apk`, SHA-256 `e29c4a009e53f6d29d55f2817dba1a62d635ab27cda0d71ca21d2a19bb5637c3`.

## Tệp thay đổi

| Khu vực | Tệp |
|---|---|
| Backend | `VisionProductContract.java`, `VisionProductQaController.java`, `vision-qa/qa01-replay.json` |
| Android | `app/build.gradle.kts`, `ReceiptReviewScreen.kt`, `VisionProductQaEntry.kt` riêng cho Debug và Release |
| Test | `VisionProductQaTest.java`, `VisionProductQaWireTest.java`, `VisionProductQaUiTest.kt`, bản sao nguyên byte của QA01 trong androidTest assets |
| Bàn giao | `qa/vision-02/` chứa baseline, progress, test evidence, screenshot, safety audit và batch đề xuất |

0 Gemini requests, 0 upload, không thay Billing, không ghi DB owner, transaction hay Product Memory. Chỉ cài APK lên AVD read-only đã xác định theo serial. HEAD, staged/index và ledger các Gate trước khớp baseline. Kiểm tra 2.138 hash được bảo vệ sau khi tách hai tệp Android được sửa có chủ đích. [Safety audit](../../qa/vision-02/safety-audit.json)

## Điều kiện còn lại và batch đề xuất

Hoàn tất ánh xạ category tài khoản với kiểm tra ownership/active/archive, lấy currency từ thiết lập, nối xác nhận SmartSnap qua một repository fake hoặc storage cô lập đúng contract, kiểm thử camera/gallery/rotation và timeout trên emulator. Đường upload trực tuyến chỉ có thể được xem xét sau khi tích hợp consent theo đúng ảnh, xác thực, ownership, timeout và quota/cost guard. Kết quả hiện tại chưa dùng để đánh giá độ chính xác từ ảnh camera thật.

Batch đề xuất có **5 ảnh QA tổng hợp** thuộc đồ uống, thực phẩm, mỹ phẩm, gia dụng và điện tử, mỗi ảnh tối đa một request với Flash-Lite, tuần tự tối thiểu 60 giây, không retry. Hai ảnh lấy từ artwork hiện có, ba nhãn được sinh cục bộ riêng cho QA. Manifest ghi đường dẫn, SHA-256, nhãn kỳ vọng và điều kiện phê duyệt. Chỉ gửi khi owner duyệt đúng byte/hash/quyền sử dụng, đồng thuận xử lý từng ảnh và xác minh project Free Tier, Billing OFF cùng điều kiện quota. [Manifest batch đề xuất](../../qa/vision-02/proposed-live-batch.json)

## Completion checkpoint · 15/12/2026

**Trạng thái cập nhật VISION_02_QA_INTEGRATION_PARTIAL.** Luồng replay và xác nhận đã được kiểm thử với Spring Tomcat loopback thật, profile vision-qa, JWT QA ký HS256 và kho cô lập trong bộ nhớ. Spring harness bỏ qua cấu hình dự án và kiểm tra không có bean DataSource. Không có host database, database name hay credential database được sử dụng.

### M1 · Danh mục và thiết lập tài khoản QA

Vision QA dùng CategoryService hiện có trên adapter CategoryRepository cô lập. Danh mục theo JWT subject, gồm danh mục riêng chủ tài khoản và danh mục hệ thống khả dụng. Chỉ trả EXPENSE đang active, chưa archive. Alias provider chỉ điền ID số khi tìm đúng một tên danh mục hợp lệ. QA01 chọn ID 210 ở tài khoản 1, ID 310 ở tài khoản 2. Không có ánh xạ rõ thì giữ lựa chọn trống. Người dùng có thể đổi sang danh mục hợp lệ trước lưu.

Không tìm thấy thiết lập tiền tệ hoặc timezone cấp tài khoản dùng chung trong hệ thống hiện tại. QA cung cấp hai hồ sơ cô lập VND/Asia/Ho_Chi_Minh và USD/America/Los_Angeles. Android đọc hồ sơ qua API và định dạng theo currency. Ngày ghi nhận lấy từ múi giờ hồ sơ. Ngày mua và giá AI vẫn chưa biết. Không yêu cầu merchant hay brand. Thiết lập tài khoản thực chưa được mở rộng trong Gate này.

### M2 · Xác nhận SmartSnap và QA storage

Draft chỉ được cấp ID theo người dùng khi nhận diện có tên sản phẩm, hoặc khi người dùng chủ động vào nhập tay. Nút xác nhận gửi ConfirmScanTransactionRequestDto chuẩn SmartSnap với PRODUCT_SCAN tới route QA riêng. Kho QA dùng chung validator amount/title/date/source, header idempotency và fingerprint với SmartSnap. Currency được kiểm theo account ở header QA vì request chuẩn không có trường currency. Endpoint kiểm lại ownership của draft, category đang active và quyền của tài khoản, ngày ghi nhận và số chữ số thập phân theo currency. Chỉ yêu cầu tiền và dữ liệu nghiệp vụ hiện hành. Không gọi transaction service ghi database.

Spring MVC test xác minh request thiếu xác nhận bị từ chối, user khác không dùng được draft, category ngoại tài khoản/archive/INCOME và amount/currency sai đều bị chặn. Gửi lại cùng key và payload trả HTTP 200 với cùng giao dịch QA, key khác cho draft đã lưu trả HTTP 409. Nhận diện thất bại không cấp draft có thể xác nhận. Emulator QA01 lưu một lần vào kho trong bộ nhớ sau khi sửa title/category và nhập 25.000 VND. Kho QA không giữ dữ liệu qua lần khởi động service mới.

### M3 · Đường chuẩn bị provider

Đã tái sử dụng HTTP request builder Gemini hiện có, sanitizer JPEG, consent ràng buộc SHA-256 và phiên bản thông báo, quota guard, validator schema nhẹ và thoughtSignature. Đường chuẩn bị kiểm tra owner/draft, MIME JPEG, scope, kích thước, category allowlist theo owner, giới hạn input/output, timeout và claim dùng một lần. Chỉ dữ liệu JPEG đã làm sạch và danh sách danh mục đi vào request. Ảnh/tín hiệu kiểm tra privacy và secret không được log. Transport giả lập đi qua sáu test, bao gồm timeout, 429, cancellation, sai owner, sai MIME, sai consent hash, gửi lặp và lỗi usage/category.

GEMINI vẫn fail closed. Đường chuẩn bị chưa có route ảnh public, chưa có transport thật và chưa nối adapter quyền draft/claim bền vững của Product. Quota guard được gọi qua dependency đã có, được giả lập trong test. Vì vậy đây là bằng chứng chuẩn bị request và kiểm soát offline, chưa phải đường live sẵn sàng bật. Việc nối quyền draft bền vững, claim/audit, transport có giới hạn body và cancellation end-to-end cần làm trước activation có phê duyệt.

### Tệp và bằng chứng bổ sung

- Backend: VisionProductQaAccounts, VisionQaConfirmationStore, SmartSnapProductConfirmationContract, VisionProductLivePreparation. VisionProductQaController và VisionProductContract nhận thêm dữ liệu draft. GeminiDeepAnalysisProvider chia sẻ builder HTTP; SmartSnapScanTransactionService cho phép hợp đồng cùng package dùng lại hai validator hiện có.
- Android: VisionProductQaEntry.kt tải QA account, chỉnh category bằng ID số và xác nhận qua endpoint QA. VisionProductQaUiTest.kt kiểm thử Spring wire, lỗi, lưu và lifecycle.
- Test: VisionProductQaAccountsTest, VisionProductQaConfirmationMvcTest, VisionProductLivePreparationTest và VisionProductQaWireTest dùng Spring profile cô lập. Backend suite tích hợp/offline đạt 29 test, một wire test tách riêng đạt. Android JVM hồi quy 21/21. Debug APK, AndroidTest APK và Kotlin Release biên dịch thành công.
- Từ ảnh QA đã chọn sẵn trong harness, replay cơ bản cần nhấn nhận diện, nhập số tiền và xác nhận QA. Trong kịch bản có chỉnh sửa, test thêm thay tên và mở rồi chọn mục danh mục. Chưa đo số thao tác của người dùng từ mở camera đến lưu.

[Batch đề xuất năm ảnh, preview, SHA-256, provenance, privacy và budget](../../qa/vision-02/completion-proposed-live-batch.md) · [Safety audit completion](../../qa/vision-02/completion-safety-audit.json)
### M4 · Đối chiếu bằng chứng Android QA

Lượt instrumentation chính đạt 6/9. Ba ca thất bại (mở/hủy Photo Picker và tái tạo Activity khi loading/review) đều đạt ở lượt chạy lại 3/3. Lượt input đạt 2/3 và ca camera permission/capture đạt khi chạy lại riêng. Ca ngắt kết nối tới Spring loopback đạt khi chạy lại riêng. Các lượt này giữ nguyên trong hồ sơ để phân biệt lỗi ban đầu và kết quả chạy lại.

Các ca trên chứng minh Photo Picker mở và hủy, URI gallery thử nhập đúng byte, camera ảo chụp được, và Activity recreation giữ review hoặc hủy request đang tải. Chưa có log PASS cho thao tác chọn/chọn lại ảnh từ system picker, xoay theo orientation thực tế, logout/background trong luồng UI, timeout và response lỗi định dạng qua wire Android. Chưa có phép đo thao tác trọn luồng từ đầu vào tới xác nhận. Kết quả fake không dùng để chấm AI accuracy.

[Instrumentation chính](../../qa/vision-02/completion-instrumentation.txt) · [Chạy lại lifecycle](../../qa/vision-02/completion-lifecycle-instrumentation.txt) · [Camera](../../qa/vision-02/completion-camera-retry.txt) · [Offline](../../qa/vision-02/completion-offline-instrumentation.txt) · [Ảnh màn hình](../../qa/vision-02/completion-screenshots-overview.png)

APK Debug của checkpoint có SHA-256 `10a7084cbf657849a293d3743f4dc8fe7ecec0fe062ae84ba7c5e372be016c4e` theo completion safety audit. M4 PARTIAL, tổng cộng 2/4 milestone bổ sung đạt. Có 0 request Gemini và 0 upload trong checkpoint và lượt đối chiếu. Hạng mục tiếp theo là thu bằng chứng các ca AVD còn thiếu và kiểm thử nối quyền draft/claim cho đường chuẩn bị provider với fake transport.

### Lượt tiếp tục M3 và M4

M3 PARTIAL. VisionProductLivePreparation yêu cầu backend xác nhận cặp SHA-256 ảnh nguồn và JPEG sau sanitizer theo draft, owner, scope và notice version. Từ chối trước claim và quota nếu thiếu phê duyệt payload. Maven offline đạt 8/8, gồm từ chối khi chỉ có consent ảnh nguồn, 503, response quá giới hạn và JSON lỗi. Thay đổi nằm trong VisionProductLivePreparation.java và VisionProductLivePreparationTest.java. Chưa có adapter xác thực/session và consent bền vững, binding route ảnh QA, claim phục hồi sau restart hoặc transport giới hạn byte ngay lúc đọc.

M4 PARTIAL. Runner trên MoneyLens_QA_Device chọn đúng một ca systemPhotoPickerSelectsIsolatedQaAlbum và báo bắt đầu, nhưng không có mã kết thúc test trong giới hạn 55 giây. Lịch sử 0 tests và lượt không kết thúc trước đó vẫn giữ. Không có screenshot mới hoặc bằng chứng mới về picker thành công, rotation thực, session/logout, lỗi wire hay phép đo thao tác đầu cuối. Debug APK hiện có khớp SHA-256 ở trên. Bằng chứng build AndroidTest và Kotlin Release thuộc checkpoint trước vì lượt này chỉ sửa backend.

Repository D:/doan2 tại HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. SHA-256 Git index trước và sau test đều là `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf`. Cả năm hash ảnh nguồn khớp manifest PROPOSED_ONLY. 0 Gemini requests, 0 cloud upload, production tắt, không truy cập DB owner. Tiến độ 2/4.

## Hoàn thành M3 trong QA · 15/12/2026

**M3 PASS trong phạm vi QA. VISION_02_QA_INTEGRATION_PARTIAL · 3/4.** M4 giữ nguyên checkpoint trước.

| Phần | Bằng chứng |
|---|---|
| M3-A · Authenticated route và consent | Spring Tomcat loopback dùng JWT HS256 QA ký thật. `POST /api/v1/smart-snap/vision-product-qa/image/consent` kiểm fixture QA01 gắn tài khoản 1, giới hạn JPEG, scope, notice và hai SHA-256 do backend tính. Consent hết hạn sau 5 phút, khóa theo fingerprint của đúng JWT và dùng được cho draft UUID do server cấp. Test chặn thiếu JWT, khác user/token, ảnh ngoài fixture, ảnh quá cỡ và hash payload sai. |
| M3-B · Persistent claim | Consent, marker revoke và marker dispatch dùng thư mục QA riêng. File lock tuần tự hóa kiểm tra và claim. Marker dùng CREATE_NEW và flush trước dispatch. Hai request đồng thời dẫn đến đúng một lượt gọi mock. Khởi động lại Spring trên cùng thư mục vẫn trả 409 cho draft đã claim. Test mở lại kho không cho gửi lại khi chỉ có marker dispatch và chưa có kết quả. Consent hết hạn hoặc revoke bị từ chối. Claim bảo đảm phạm vi restart đã kiểm thử. |
| M3-C · Bounded transport | Tái sử dụng Gemini HTTP request builder và Hybrid ProviderBudgetGuard với file QA. Adapter chỉ gửi tới HTTP mock cố định trên 127.0.0.1, bỏ credential header khi chuyển tới mock, không proxy, không redirect, không retry từ ứng dụng và chỉ cho phép một lần đăng ký body. Giới hạn JPEG 250.000 byte, request body 384 KiB, response 64 KiB ngay trong subscriber, timeout 4 giây. DELETE qua cùng JWT revoke consent, ngắt chờ HTTP và hủy future. Đã kiểm redirect không được theo và response chunked vượt giới hạn bị chặn. Hủy chủ động qua API đã kiểm thử. |
| M3-D · Integrated regression | HTTP thật từ test tới Spring và từ Spring tới HTTP mock loopback. Mock đọc body và xác minh đúng JPEG sau sanitizer, rồi trả envelope có thoughtSignature. Backend kiểm category theo tài khoản và cấp draft review qua kho SmartSnap QA có sẵn. Amount giữ null và số giao dịch QA vẫn bằng 0. |

Route chỉ được tạo khi profile `vision-qa` đi cùng `moneylens.vision.image-qa-enabled=true`, `moneylens.vision.product-mode=FAKE_QA`, `server.address=127.0.0.1`, thư mục qua `moneylens.vision.image-qa-storage` và cổng mock qua `moneylens.vision.image-qa-port`. Request consent gửi raw JPEG với `Vision-Consent-Scope: PRODUCT_CROP_RECOGNITION`, `Vision-Notice-Version`, `Vision-Source-Sha256`, `Vision-Payload-Sha256` và `Vision-Consent-Acknowledged: true`. `POST /image/{draft}` dùng cùng JWT và JPEG đã duyệt. `DELETE /image/{draft}` revoke. Đường nhận dạng QA trả draft để review. SmartSnap confirmation tiếp tục yêu cầu thao tác xác nhận riêng.

Maven offline 30/30, 0 fail, 0 error, 0 skip. Lượt đầu có 2 lỗi do `VisionProductQaConsentStore.<init>` gọi `Path.toRealPath` trên thư mục JUnit dưới `C:\WINDOWS\TEMP` và nhận `AccessDeniedException`. Chuyển factory test sang `backend/target`, chạy lại 21/21 rồi chạy regression mở rộng 30/30. [Wire test](../../backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/VisionProductQaImageWireTest.java) · [Kết quả wire](../../backend/target/surefire-reports/com.moneylens.backend.smartsnap.hybrid.VisionProductQaImageWireTest.txt)

Tệp M3 gồm VisionProductQaImageController, VisionProductQaConsentStore, VisionProductQaHttpTransport, VisionProductHttpLimits, VisionProductLivePreparation, VisionProductQaController và VisionProductQaImageWireTest. Harness không nạp cấu hình dự án và xác minh không có DataSource. Git index SHA-256 trước và sau khớp `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf`. 0 Gemini requests, 0 cloud uploads, production tắt. Dừng ở M3 theo phạm vi lượt này.

## M4 · Rerun Android QA trên MoneyLens_QA_Device

**M4 PARTIAL · Tiến độ 3/4.** Xác minh đúng serial `emulator-5580`. Baseline Git, status và hai diff stat được ghi trước sửa trong Android Studio `shell-15.log`. HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Index SHA-256 trước và sau là `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf`.

| Phần | Kết quả và giới hạn |
|---|---|
| M4-A · Photo Picker | **FAIL** `systemPhotoPickerSelectsIsolatedQaAlbum`. Trước sửa, một test bắt đầu nhưng quá giới hạn 55 giây. Ảnh chẩn đoán cho thấy Photos đang mở. Sau khi tách polling cửa sổ hệ thống khỏi Compose idling, ca chạy riêng kết thúc sau 26,248 giây. Collections mở, selector album `Vision02-Isolated` không xuất hiện, nên chưa kiểm chứng URI, byte/SHA-256, chọn lại hoặc hủy khi đã có ảnh. **PASS** `existingCameraEntryOpensSystemPickerAndCancelsWithoutDraft`, phạm vi mở và hủy khi chưa có ảnh. |
| M4-B · Lifecycle | **PASS** `recreationWhileLoadingCancelsWithoutStartingSecondRequest` và `reviewRetainsEditsAndCurrencyThroughRecreation`. Compose restore hủy request đang tải, không nhận diện lần hai, giữ text và currency. Ca review có chuyển ActivityScenario CREATED/RESUMED. Chưa nghiệm thu orientation thật, background qua Home, logout hoặc phản hồi từ phiên cũ. |
| M4-C · Error states | **PASS** `cancellationAndManualFallbackKeepTheImage`, `unknownAndValidation` và `httpErrorOverWirePermitsManualReviewWithoutRetake`. HTTP lỗi chạy qua Tomcat loopback, hai ca đầu chạy trong Compose harness. **PASS** `connectionLossKeepsImageAndAllowsManualReview` (7,885 giây), sau khi Tomcat dừng và đã xác minh không có listener hoặc reverse mapping QA. [Log offline](../../qa/vision-02/m4-offline-instrumentation.txt) Chưa nghiệm thu Android wire timeout, JSON/envelope hỏng, category lạ, empty candidate qua wire hay đếm POST retry trên lỗi. |
| M4-D · Replay ảnh chọn sẵn | **PASS** `replayThroughLocalBackendThenEditAndConfirmOnce`. 4 lần click tự động trong app gồm nhận diện 1, mở/chọn danh mục 2, xác nhận 1. Có 2 thao tác nhập text riêng gồm sửa tên 1 và nhập tiền 1. Photo Picker 0 thao tác vì fixture được chọn trước. Scroll/assertions không tính là tap. Ghi một giao dịch trong kho QA cô lập. Đây là phép đo instrumentation, chưa phải nghiên cứu người dùng. |
| M4-E · Regression | **PASS** hai suite JVM 17/17, Compose suite mục tiêu 5/5, Android loopback 2/2, Debug APK / AndroidTest APK / Kotlin Release build thành công. Debug SHA-256 `10a7084cbf657849a293d3743f4dc8fe7ecec0fe062ae84ba7c5e372be016c4e`. AndroidTest SHA-256 `11c8749f3acb7feee6deb73aab8a6425f4244ee0a7e359b8dffb1714294c26eb`. Ca offline 1/1 đạt ở lượt riêng. Release biên dịch với entry Vision QA luôn trả `false`. |

Ảnh watchdog và hierarchy sau force-stop chỉ lưu cục bộ ngoài repo vì Photo Picker hiển thị media ngoài fixture. Danh sách thread có UiAutomation. Lệnh `dumpsys activity instrumentation` không được AVD hỗ trợ. Xuất ảnh trực tiếp từ app-private storage qua ADB thành công sau khi bản sao qua shared storage bị từ chối quyền. [Ảnh chọn sẵn](../../qa/vision-02/m4-replay-screenshots/01-selected-image.png) · [Loading](../../qa/vision-02/m4-replay-screenshots/02-loading.png) · [Nhập tiền](../../qa/vision-02/m4-replay-screenshots/04-amount-entry.png) · [Đã lưu QA](../../qa/vision-02/m4-replay-screenshots/06-confirmation-success.png) · [Offline](../../qa/vision-02/m4-replay-screenshots/07-wire-offline.png). File review mới trùng frame loading theo SHA-256 và kiểm tra trực quan. Dùng [ảnh review checkpoint](../../qa/vision-02/completion-screenshots/03-recognition-review.png) và assertion wire cho bước đó. [Picker và rerun](../../qa/vision-02/m4-picker-instrumentation.txt) · [Compose/AVD](../../qa/vision-02/m4-targeted-instrumentation.txt) · [Wire](../../qa/vision-02/m4-loopback-instrumentation.txt) · [Ảnh checkpoint trước](../../qa/vision-02/completion-screenshots-overview.png)

Không thay đổi backend M3 hoặc mã production. Spring test chỉ nghe 127.0.0.1, xác minh không có DataSource và được tắt sau replay. 0 request Gemini, 0 cloud upload, 0 ghi DB owner. Gemini vẫn khóa, production vẫn tắt.

## M4 · Xử lý các blocker còn lại

**VISION_02_QA_INTEGRATION_PARTIAL · 3/4.** Test mới chạy trên `MoneyLens_QA_Device` (`emulator-5580`). M1–M3 giữ nguyên bằng chứng PASS.

| Phần | Kết quả thực tế |
|---|---|
| M4-A · PARTIAL | `systemPhotoPickerSelectsIsolatedQaAlbum` FAIL 27,102 giây khi thêm chẩn đoán, FAIL 32,657 giây sau cuộn theo accessibility. Android trả item URI `content://media/external/images/media/41` và /42 ở lượt kế. Metadata đúng tên, path `Pictures/Vision02-Isolated/`, bucket `Vision02-Isolated`, pending 0, MIME JPEG, SIZE 28.213. External collection trả đúng ID, đọc lại đúng byte và SHA-256 `412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378`. `com.google.android.photopicker` v17/code 37 mở Collections. Cây có lưới cuộn và tile Favorites/Camera. Một action scroll được chấp nhận, nhưng tên bucket QA vẫn không xuất hiện. Điều này loại trừ lỗi publish fixture vào MediaStore. Chưa có bằng chứng để phân biệt quy tắc grouping với trạng thái index nội bộ của picker. Không chọn media ngoài fixture. |
| M4-B · PASS trong phạm vi Activity QA | `actualRotationCancelsLoadingAndRetainsReviewWithoutDuplicateRequest` PASS 14,756 giây. Xác minh orientation thật ngang/dọc, hủy loading và không dispatch lặp, ảnh/tên/danh mục/USD/số tiền nhập 12.50 được giữ qua tái tạo. `homeAndReturnKeepPendingRecognitionAndImage` PASS 15,301 giây. Phím Home đưa Activity về CREATED, mở lại lên RESUMED, ảnh và request sống tiếp với đúng một lần nhận diện. Test wire thực hiện clear và tạo phiên QA mới rồi cho server trả phản hồi từ request trước. Client hiện lỗi phiên và không điền payload cũ. Điều này kiểm tra session store và repository trên ảnh QA, chưa kiểm tra điều hướng qua nút logout của UI chính. |
| M4-C · PASS trong phạm vi wire QA | `androidWireFaultsAreNotRetriedAndOldSessionCannotApply` lần đầu FAIL 59,017 giây. Timeout đã đạt, JSON bị cắt giữa chừng vướng chờ thông báo InvalidResponse. Sửa phân loại EOF trong entry Debug QA. Rerun PASS 39,109 giây cho timeout, malformed JSON, invalid envelope, category ngoài allowlist, empty candidate, cancel và phản hồi phiên cũ. Counter Spring xác minh một POST mỗi kịch bản, ảnh còn và nhập tay khả dụng. Fault harness không có DataSource, transaction endpoint hoặc provider cloud. Connection-loss PASS 1/1 được giữ từ checkpoint trước. |
| M4-D · PARTIAL | Giữ phép đo ảnh chọn sẵn: 4 app semantic clicks, 2 text-entry actions, 0 picker interactions. Chưa đo từ input tới xác nhận vì M4-A còn mở. |
| M4-E · PASS | Debug APK, AndroidTest APK, Kotlin Release và JVM SmartSnap 17/17 sau sửa EOF. Debug SHA-256 `5f6220e7265545b6ff8b2351e6ffc27bb87f02547f73a954da3ebb9b57b5e56d`, AndroidTest SHA-256 `bd62f7f539c3af6b435e22bc21561df5ca657017ccb3b417ecfb5ea4b194ca0c`. Không sửa backend M3. |

[Picker metadata](../../qa/vision-02/m4-picker-diagnostics/metadata-instrumentation.txt) · [Hierarchy đã che](../../qa/vision-02/m4-picker-diagnostics/scroll-rerun/picker-redacted-hierarchy.txt) · [Ảnh picker đã che](../../qa/vision-02/m4-picker-diagnostics/scroll-rerun/picker-redacted-failure.png) · [Cuộn và xoay](../../qa/vision-02/m4-picker-diagnostics/scroll-and-rotation-instrumentation.txt) · [Home](../../qa/vision-02/m4-picker-diagnostics/home-instrumentation.txt) · [Wire lần đầu](../../qa/vision-02/m4-picker-diagnostics/wire-fault-first-instrumentation.txt) · [Wire rerun](../../qa/vision-02/m4-picker-diagnostics/wire-fault-rerun-instrumentation.txt)

HMAC của test do `QaJwt` sinh ngẫu nhiên trong từng JVM, không đọc khóa production. JWT mới truyền qua tệp tạm, không xuất nội dung vào log, và tệp trên AVD được xóa sau lượt test. Fingerprint index vẫn `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf`. Gemini vẫn khóa, production tắt. Không có request Gemini, upload cloud hoặc truy cập database owner.

## M4-A.1 · Photos tab và xác nhận QA

**PASS trên MoneyLens_QA_Device (`emulator-5580`).** MediaStore trả đúng bucket, thư mục, MIME, trạng thái publish, owner QA, byte và SHA-256; `DATE_ADDED` và `DATE_MODIFIED` mới, `DATETAKEN` null sau publish. Test xác minh tile bằng hình ảnh khớp duy nhất. Thứ tự hiển thị không được dùng để quyết định bấm.

Photos đã được chọn sẵn trong cửa sổ hệ thống `com.google.android.photopicker` v17/code 37. QA01 được xác minh trực quan từ crop duy nhất. Lượt đầu gặp lỗi do tab đang chọn không thực thi click (21,579 giây). Sau đó dò được tile (27,239 giây). Hai lượt chọn đầu chưa nhận URI (34,658 và 33,414 giây). Cây UI sau click cho thấy phải bấm Done. Sau khi thêm bước này, ca `VisionPhotosTabQaTest#photosTabDiscoversAndImportsExactFixtures` đạt trong 53,760 giây. Lượt đo với review thật và QA replay đạt trong 79,711 giây.

| Fixture | URI thực tế | Size | SHA-256 nguồn và file private |
|---|---|---:|---|
| QA01 | `content://media/…`, đọc được trong app | 28.213 | `412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378` |
| QA02 tạo trong test | `content://media/…`, đọc được trong app | 17.696 | `9a358bba802f2d2fd2efcb1f071d964c3db04318260046eb956e31d791a86706` |

CameraScreen dùng đúng luồng private-image import và trả callback review. ReceiptReviewScreen hiển thị QA02 sau khi chọn thay QA01. Back ở lần mở tiếp theo trả null, không thay file hoặc SHA-256 của QA02. Test chỉ xóa các row và file do chính nó tạo.

Luồng QA01 từ gallery tới xác nhận trong kho QA có **5 click semantics trong app, 2 tương tác picker** (tile, Done), **2 thao tác text, 5 lệnh cuộn Compose và 0 lần cuộn picker**. Photos đã active, nên không cộng click tab. Picker launch tới callback private image **19.200 ms**. Đây là phép đo instrumentation, khác phép đo lịch sử 4 click, 2 text, 0 picker với ảnh chọn trước.

AndroidTest APK cuối `6596ddb5c9c40b64c9ee5b69ce73da77604f74fe6162c0d285c9036f7e013ffe`. Debug APK vẫn `5f6220e7265545b6ff8b2351e6ffc27bb87f02547f73a954da3ebb9b57b5e56d`. Git index trước/sau `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf`. Chỉ thêm instrumentation test và hồ sơ QA. [Bằng chứng M4-A.1](../../qa/vision-02/m4-photos-tab-discovery/README.md) · [Kết quả URI, SHA-256 và tương tác](../../qa/vision-02/m4-photos-tab-discovery/review-measurement/picker-results.json)

M1–M4 đạt trong phạm vi QA đã định. REPLAY_QA dùng Spring loopback và kho cô lập, không có DataSource. Production vẫn tắt, Gemini fail closed, 0 Gemini request, 0 cloud upload. Không chạy batch live.






