# SS-06 Gate 0 — Kiểm toán khoảng trống và kế hoạch nghiệm thu E2E

MoneyLens · 10/12/2026 (Asia/Saigon) · Codex thực hiện audit-only trong D:/doan2.

## 1. Tóm tắt điều hành

**Gate 0 hoàn tất dưới dạng kiểm toán. Smart Snap E2E chưa đủ bằng chứng nghiệm thu.** Phase 1 có bằng chứng HTTP với MariaDB QA và Android UI tách riêng. Phase 2 có bằng chứng local/AVD, còn Android remote confirm dùng API giả. Chưa có bản ghi chạy xuyên suốt từ chụp ảnh trên Android qua backend và MariaDB QA đến đọc giao dịch, số dư và Price Memory sau restart.

Khoảng trống chặn đầu tiên là môi trường SS-06. APK đang cài dùng cổng 8082, host hiện không lắng nghe ở 8082, và runner Finance QA chỉ tạo bảng `snaps` tối giản. Hơn nữa cấu hình build hiện tại mặc định dùng 8081 và AVD vẫn có ánh xạ reverse cho cổng đó.

Phạm vi quan sát gồm mã, cấu hình, metadata process/container/AVD, APK và bằng chứng đã lưu. Không khởi động service, chạy bộ test, gọi HTTP Gemini, truy vấn DB, áp migration hoặc thay đổi cấu hình ở Gate 0. Các kết quả PASS bên dưới là bằng chứng lịch sử trong phạm vi từng phép thử.

## 2. Baseline Git và workspace

- Branch `main`, upstream hiển thị `origin/main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`.
- `git status --short --branch --untracked-files=all` trước audit có 63 ` M`, 2 `A `, 13 `AM`, 788 `??`. Dòng đầu `## main...origin/main`. SHA-256 toàn bộ status là `71FF37F9AFA3AAB49EB0EAF5BC21BEEB0697903E4ADADD4508D1CA28CE316862`.
- `git diff --stat` trước audit có 76 file, +14.783 / −1.977 dòng. SHA-256 là `6CE0EB19D197C7DC1205D6F4BE5A6514F5E49B1C2B1E6A7A1570173456849667`. Đây là thống kê unstaged, không cộng số staged vào đó.
- `git ls-files --others --exclude-standard` trước audit có `app` 176, `backend` 378, `docs` 55, `ml` 89, `qa` 88, và 2 file ở root. SHA-256 danh sách là `F481D33100F8EBD59683AF5E531E32CF4CB4050BFC069B0BFF71E61450A541FE`. Các hash trên dùng UTF-8, nối dòng LF, bỏ newline cuối và stderr.
- Cấu trúc chính gồm `app/src/{main,test,androidTest,debug}`, `backend/src/{main,test}`, `backend/docs/migrations`, `ml`, `qa`, `docs/reports`. Khu vực build, IDE, backup và cấu hình local được giữ tại chỗ.

## 3. Đối chiếu các mốc trước

| Mốc | Bằng chứng còn đọc được | Phạm vi được xác nhận |
|---|---|---|
| SS-03 V2 | Báo cáo Hybrid AI, suite backend HTTP/QA và Android; mock benchmark 6/6 | Routing, bảo vệ trường đã sửa, fallback và guard trong các fixture; không đồng nhất với độ chính xác Gemini. [SS-03 V2](SS-03-V2-hybrid-ai-product-memory-report.md) |
| SS-03 V2.3 | JSON Android 12 record, raw Gemini 16 record trạng thái, ground truth Real16 | Quick Scan AVD và dấu vết provider cũ; thiếu output chi tiết Flash-Lite. [Real16](SS-03-V2-3-grocerystore-real16-benchmark-final-report.md) |
| SS-04A | Focus và conflict tests, Android Real16 12 ảnh | Focus có bằng chứng; MediaPipe trả null trên AVD 16 KB ở mốc này. [SS-04A](SS-04A-smart-product-focus-and-visual-memory-report.md) |
| SS-04B | APK/LiteRT và JSON 12 ảnh | Generic embedding chạy 12/12; Top-1 đúng 1/4 trong nhóm memory test, visual chỉ nên gợi ý. [SS-04B](SS-04B-litert-visual-memory-and-custom-ml-readiness.md) |
| SS-05 | TFLite, kết quả huấn luyện và JSON AVD 12 ảnh | Runtime detector/encoder và benchmark tập riêng; không đại diện ảnh chụp Việt Nam. [SS-05](SS-05-custom-ml-training-and-android-deployment-report.md) |
| SS-05A | Hai ca AVD UI, báo cáo benchmark 60 ảnh ghép | Basket/Receipt UI và parser có bằng chứng; Detector V2 sparse là synthetic. [SS-05A](SS-05A-smart-basket-and-smart-receipt-report.md) |
| SS-05B Phase 1 | UP/DOWN QA seed, 25 HTTP targeted, 157 backend regression, 500 Android JVM, 3 AVD theo báo cáo | Transaction items, phân quyền, rollback, số dư và replay theo từng lớp. Chủ dự án đã nghiệm thu Phase 1. [Phase 1](SS-05B-phase1-transaction-items-report.md) |
| SS-05B Phase 2 | 35 JVM targeted, 61 regression, 4 AVD, ảnh lịch sử giá | Price Memory local và UI QA; remote confirm dùng fake API. PASS kỹ thuật theo phạm vi báo cáo. [Phase 2](SS-05B-phase2-advanced-price-memory-report.md) |

## 4. Kiểm toán kiến trúc Android

Mỗi hàng có đúng một trạng thái theo phạm vi ghi trong cột tính năng. Trạng thái QA bao gồm kiểm thử JVM/fixture khi ghi rõ.

| Thành phần hoặc tính năng | Trạng thái | Bằng chứng và ranh giới |
|---|---|---|
| CameraX capture | IMPLEMENTED | `CameraScreen.kt` dùng `ProcessCameraProvider`, `ImageCapture.takePicture`, callback lưu file; chưa thấy nghiệm thu camera vật lý hiện tại. |
| QuickScanEngine, ProductScanParser, ReceiptScanParser trên ảnh có sẵn | VERIFIED_ON_AVD | ML Kit thực trên Real16, JSON 12 record; parser/type/quantity có fixture riêng. Chưa có tập receipt Việt Nam độc lập. |
| SmartProductFocus | VERIFIED_ON_AVD | Real16 04A và SS-05; chọn ROI, fallback OCR, chỉnh ROI UI. Độ đúng foreground V2 trên ảnh camera Việt Nam chưa đo. |
| ProductObjectDetector port và LiteRtProductObjectDetector | VERIFIED_ON_AVD | Runtime SS-05 có thống kê detector. Code hiện chọn asset V2 mặc định; bằng chứng runtime SS-05 của V1 và benchmark V2 được giữ riêng. |
| LiteRtProductImageEmbedder và ProductVisualMemory | VERIFIED_ON_AVD | SS-04B generic và SS-05 custom đã chạy inference; Top-K và variant conflict vẫn cần dữ liệu đích. |
| ProductMemoryRepository, lưu giá cục bộ | VERIFIED_ON_QA | Test idempotency theo account/transaction/line, sửa/xóa, đọc lại, nguồn và quy đổi. |
| HybridRecognitionEngine và user correction | VERIFIED_ON_QA | Test router, fusion, giữ `userEditedFields`, tránh chốt SKU chỉ từ visual. Độ đúng thao tác người dùng trên ảnh thật chưa đo. |
| SmartBasketEngine và SmartReceiptEngine, UI review | VERIFIED_ON_AVD | SS-05A 2 ca và Phase 2 regression UI; fixture tổng hợp và ảnh có sẵn. |
| SmartSnapConfirmRepository, PendingConfirmationStore từ phía Android remote | MOCK_ONLY | Fake Retrofit API có lỗi, replay, journal, media pending, session switch; chưa có hành trình thật từ AVD tới API QA. |
| ReceiptSaveRepository và TransactionStore | VERIFIED_ON_QA | Fixture local lưu và gán ví; lỗi gán ví rollback, tạo lại repo đọc snapshot, legacy transaction. |
| TransactionDetailScreen, dữ liệu local | VERIFIED_ON_AVD | Hai ảnh Phase 1 và test render số thập phân, giá null, 115.000 ₫ và cảnh báo. |
| RemoteTransactionDetailScreen, đọc lại sau HTTP thật | PARTIALLY_IMPLEMENTED | Mapper và UI nhận items/breakdown/warning; GET detail backend được test riêng, chưa có màn hình remote đọc lại giao dịch do AVD vừa lưu. |
| ProductPriceHistory | VERIFIED_ON_AVD | Hộp thoại lịch sử, đơn giá 180 ml/1 L và callback sửa/xóa với repo thật trên dữ liệu tổng hợp. |
| SnapInboxScreen | VERIFIED_ON_QA | Code tải bản nháp và kết hợp journal theo account; có test store/recovery. Chưa có bằng chứng bấm retry từ UI sau kill app trên phiên live QA. |

## 5. Kiểm toán kiến trúc Backend

| Thành phần hoặc tính năng | Trạng thái | Bằng chứng và ranh giới |
|---|---|---|
| TransactionController, TransactionService, TransactionRepository | VERIFIED_ON_QA | HTTP create/read/update/soft-delete; server lấy user từ xác thực; GET item scope theo cả transaction và user. |
| TransactionItemRequest/Response, ReceiptBreakdown và SQL mapping | VERIFIED_ON_QA | Batch snapshot và validate nullable/decimal; composite FK, UP/DOWN, rollback lỗi insert. JDBC DTO mapping là hình thức persistence hiện tại. |
| SmartSnapScanTransactionService | VERIFIED_ON_QA | Service atomic, khóa user, kiểm tra category/wallet, ghi snapshot/nối snap/gán ví/ledger phản hồi; HTTP QA cho BASKET_SCAN và RECEIPT_SCAN. |
| IdempotencyFingerprint và SmartSnapScanTransactionFingerprint | VERIFIED_ON_QA | Manual digest cũ tương thích; scan fingerprint v1 payload cũ, v2 có item/breakdown; replay/409 khi khác payload. |
| StructuredResponseValidator, gồm `dl` | VERIFIED_ON_QA | Allowlist hiện chứa `dl`; SS-04A ghi 3 test validator qua. |
| GeminiDeepAnalysisProvider, xác minh thật sau sửa | NOT_VERIFIED | Implementation, parser và cấu hình có sẵn; chưa có benchmark sạch sau sửa. |
| FakeGeminiProvider | MOCK_ONLY | Dùng `FAKE_QA`, giá trị so sánh router/consent và failure injection. |
| ProviderBudgetGuard, consent và privacy enforcement | VERIFIED_ON_QA | QA và mock có reserve/quota, sanitizer/consent; fail-closed được ghi trong SS-03 V2.1. Chưa nghiệm thu phiên AVD live sau cùng. |
| PriceObservation phía backend | DEFERRED | Phase 2 lưu lịch sử riêng trên Android. Backend cung cấp transaction items, không có bảng/luồng đồng bộ lịch sử giá. |
| Migration SmartSnap scan-link, hybrid và transaction items trong fixture tích hợp | VERIFIED_ON_QA | Các suite Testcontainers dùng SQL tương ứng. Finance QA launcher chưa ghép toàn bộ schema scan và hybrid. |

## 6. Bằng chứng nhận diện AI và ML

| Phép đo | Trạng thái | Bằng chứng |
|---|---|---|
| Real16 Quick Scan / routing | VERIFIED_ON_AVD | 16 ảnh công khai gồm 4 reference, 4 memory test, 8 unseen; 12 ảnh đánh giá Android. SS-03 mean Quick Scan 1.691,8 ms, SS-04A 4.592,2 ms; khác build/pipeline. Không so hai mean như phép đo cùng điều kiện. |
| Generic LiteRT embedding | VERIFIED_ON_AVD | SS-04B 12/12 inference, mean 1,3 ms, 1.024 chiều. Top-1 nhóm memory test 1/4; từng có nhầm biến thể cùng brand. |
| Custom Encoder V1 runtime | VERIFIED_ON_AVD | SS-05 12/12 ảnh chạy, mean embed 16,8 ms, 256 chiều. Encoder V1 lớp validation 93,88% thuộc 49 ảnh/13 lớp, top-1 retrieval 91,24% thuộc benchmark riêng. |
| Detector V2 sparse | SYNTHETIC_EVALUATION_ONLY | 60 bố cục ghép từ split test, gồm 10 ảnh âm. F1@IoU50 0,0147 → 0,3983, MAE đếm 22,5 → 0,933, false detection ảnh âm 61 → 0 theo SS-05A. Không suy rộng sang camera thật. |
| Accuracy SKU, barcode, receipt và foreground trên ảnh Việt Nam chụp độc lập | NOT_VERIFIED | Chưa có tập holdout gán nhãn phù hợp và phép đo khoá trước theo thiết bị. |
| CameraX và ML trên thiết bị Android vật lý | NOT_VERIFIED | Phiên quan sát chỉ thấy AVD; không tìm thấy kết quả nghiệm thu vật lý tương ứng. |

SHA-256 của bốn asset hiện hành khớp SS-05A. Prefix tương ứng `BBBB4C51` (MobileNet), `2194CEE6` (Detector V1), `D5B8EBA9` (Detector V2), `68041613` (Encoder V1). Giữ baseline và tập Real16 ngoài train. Dataset/caches cũ gồm nguồn công khai và ảnh ghép; kiểm tra license và nhóm trùng ảnh trước khi dùng ảnh mới. [Artifact Real16](../evaluation/real-images/grocerystore-real16/) · [Benchmark V2](../../ml/evaluation/ss05a_detector_v1_vs_v2.json)

## 7. Trạng thái Gemini

- `gemini-3.5-flash-lite` từng có 8 HTTP 200. Bảy request vượt validator theo báo cáo cũ nhưng thiếu output nhận diện/token vì truy vấn hậu kiểm sai tên cột. Request còn lại bị từ chối vì `dl`. HTTP 200 là bằng chứng transport; accuracy, latency đầy đủ và giá trị trường nhận diện chưa xác lập.
- `gemini-3.8-flash` có 8/8 lỗi ở benchmark cũ, gồm 5 timeout trên 15 s và 3 HTTP 503. Có raw 8 record lỗi.
- Validator hiện hỗ trợ `dl`. Lượt chạy provider thật sau sửa vẫn **NOT_VERIFIED**. Mặc định repo là `DISABLED`. Kiểm chứng bằng `FAKE_QA` trước, rồi xin phê duyệt riêng cho benchmark thật, model, quota và giới hạn chi phí. [Real16 provider](SS-03-V2-3-grocerystore-real16-benchmark-final-report.md) · [Validator](../../backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/StructuredResponseValidator.java)

## 8. Smart Basket và Smart Receipt

`ReceiptReviewScreen` chuyển snapshot giỏ đã áp dụng hoặc các dòng hóa đơn đã duyệt sang xác nhận. Giỏ hỗ trợ giá không biết; hóa đơn có quantity thập phân, chiết khấu, VAT và đối soát. Tách tiếp test camera thật với fixture rõ ràng: giỏ tối thiểu hai dòng, một giá null; hóa đơn có 0,5 kg, VAT và tổng quan sát khác số tiền xác nhận. Trạng thái UI **VERIFIED_ON_AVD**, trạng thái camera → lưu remote → cùng Android đọc lại **NOT_VERIFIED**. [SS-05A](SS-05A-smart-basket-and-smart-receipt-report.md) · [Ảnh Phase 1](../../qa/ss05b-phase1/)

## 9. Transaction Items và toàn vẹn tài chính

UP Phase 1 dùng PK thực `transactions.transaction_id`; FK ghép `(transaction_id,user_id)` và `line_index` là phần khoá dòng. Transaction amount là số người dùng xác nhận. Khi biết đủ dữ liệu, backend đối soát lại và trả cảnh báo; ví cộng/trừ một lần theo header. DDL, owner scope, rollback, replay và ví **VERIFIED_ON_QA**. Việc nối số liệu DB, response, ví và màn Android theo cùng ID sau restart **NOT_VERIFIED**. Không cần bảng tài chính mới để thực hiện Gate điều tra. [UP](../../backend/docs/migrations/transaction-items/transaction-items.up.sql) · [Phase 1](SS-05B-phase1-transaction-items-report.md)

## 10. Advanced Price Memory

Phase 2 định danh quan sát theo account + transaction + vị trí dòng. Học từ local sau lưu và gán ví; remote đọc response items đã ghi, lọc tên/giá và bằng chứng bản nháp. Lịch sử/giá tham khảo/giá null và visual chưa xác nhận không tự trở thành giao dịch mới. Lịch sử lưu trong `filesDir/smart_snap` và nằm trong backup exclusions. Có bằng chứng **VERIFIED_ON_QA** cho repository và **VERIFIED_ON_AVD** cho UI ở các hàng riêng mục 4.

Lịch sử cũ thiếu provenance không backfill. Ảnh có thể là ảnh toàn giao dịch, giá là dữ liệu local. Điểm cần kiểm thử cụ thể: khi ghi Price Memory lỗi sau khi server đã commit, code log và giữ giao dịch; nhánh `MEDIA_FINALIZATION_PENDING` dựng lại response không có items. Sau lỗi ghi ban đầu, truy lại media không tự bảo đảm phục hồi lần học giá. Đây là phát hiện code, chưa tái hiện live. [Phase 2](SS-05B-phase2-advanced-price-memory-report.md) · [Remote recovery](../../app/src/main/java/com/moneylens/app/data/smartsnap/SmartSnapConfirmRepository.kt)

## 11. Topology QA và xác minh cấu hình

| Mục | Quan sát hiện tại | Kết luận |
|---|---|---|
| Production DB | Config `127.0.0.1:3306/moneylens_db`, init `never`; TCP 3306 lắng nghe, chỉ xem metadata | Không kiểm tra schema hoặc đăng nhập DB thật. |
| Backend thường | Config `8081`; không thấy TCP listener 8081 khi audit | Cổng config vẫn là đích default của debug build. |
| Backend QA | Script/runner mặc định `8082`; tại audit 0 listener | Chưa thể xác minh kết nối HTTP của AVD hiện tại. |
| MariaDB QA | Docker Desktop 29.10.1, không có container chạy; runner dùng `mariadb:10.4.32`, localhost, port động khác 3306, `moneylens_qa_<32 hex>`; DDL test cũng cho `moneylens_ddl_<32 hex>` | Không có host mapping, port hay schema active để ghi nhận lúc audit. Guard xác minh JDBC target, version, schema, session SQL mode và integrity. |
| APK QA đang cài | `emulator-5554`, `MoneyLens_QA_Device`, Android API 37. SHA host/installed cùng `0ac1527d17d52bd83b7e6c2ae4d15fdd9c51530f3d47c4e84f962163bfaee538`. DEX chứa URL loopback 8082; không thấy chuỗi chính xác loopback 8081 | Artifact hiện tại phù hợp cổng QA theo kiểm tra tĩnh; chưa có HTTP handshake. |
| Build và routing Android | `local.properties` và Gradle fallback đều 8081; cờ `-Pmoneylens.debugApiBaseUrl` override. AVD reverse cả 8081/8082; cleartext debug cho loopback và `10.0.2.2` | **Chưa fail-closed giữa các lần build.** Cần build QA có đích cố định, cô lập reverse và thử chặn sai đích. |
| Flags/provider | File mặc định scan-transactions, credits, hybrid đều false; provider `DISABLED`, groundings false, kill-switch mặc định false. Không có runtime QA đang chạy để đọc flags hiệu lực | Gate kế tiếp bật scan confirm chỉ trong QA; provider disabled ban đầu. |
| Secrets, Billing | `MONEYLENS_GEMINI_API_KEY`, `GEMINI_API_KEY`, `GOOGLE_API_KEY` đều NOT SET trong process audit. Vault và Billing hiện tại chưa xác minh. `billingEnabled=false` chỉ là bằng chứng lịch sử Real16 | Không giải mã vault, không gửi request. Xác minh Billing qua chủ dự án trước gate thật. |
| Hiện trạng migration items | UP/DOWN có trong repo; QA trước đã thực thi/rollback. `FinanceQaSchemaSupport` gọi loader UP, nhưng bảng `snaps` tối giản và không nạp scan-link ledger | Không có trạng thái schema runtime để xác nhận. Runner hiện tại chưa đủ cho SCAN 04/05/09/10 live. |

```mermaid
flowchart LR
    A["QA AVD / API 37<br/>APK đang dùng loopback 8082"] -. "reverse 8082 có sẵn, HTTP chưa chạy" .-> B["QA Spring Boot :8082<br/>không có listener"]
    B -. "JDBC được guard" .-> C["MariaDB 10.4.32 Testcontainers<br/>localhost, port động, schema moneylens_qa"]
    D["Debug rebuild mặc định :8081<br/>reverse 8081 còn tồn tại"] -. "rủi ro chọn nhầm đích" .-> E["Backend thường :8081<br/>đích DB cấu hình moneylens_db :3306"]
```

Kết nối khả thi về cấu trúc, **BLOCKED** ở runtime hiện tại. Bước tiếp theo phải kiểm tra fingerprint môi trường và DB identity từ runner QA, rồi gọi thử endpoint chỉ đọc từ AVD trước bất kỳ lệnh ghi QA nào.

## 12. Ma trận khoảng trống

| Ưu tiên | Khoảng trống | Trạng thái | Bằng chứng đóng |
|---|---|---|---|
| P0 | AVD → backend QA và chặn 8081 ở build QA | BLOCKED | APK xác minh đích, reverse QA, health/identity QA qua AVD, negative test với URL sai. |
| P0 | Runner → MariaDB đủ schema thực thi scan confirm | PARTIALLY_IMPLEMENTED | Provision schema disposable có core snaps, scan-link, wallet, Phase 1 UP; startup tự kiểm tra version/schema/migration. |
| P0 | Basket/Receipt → items → ví → detail, và replay không trùng | NOT_VERIFIED | Cùng transaction ID trên UI/API/DB, delta ví một lần, số lượng dòng khớp, restart và replay. |
| P0 | Học giá sau commit và cô lập account trên AVD live | NOT_VERIFIED | Lỗi trước commit không sinh giá, success có đúng số quan sát, tài khoản B đọc 404 và không thấy lịch sử. |
| P1 | Camera Việt Nam, OCR/barcode, brand/variant/size, Detector V2 và retrieval | NOT_VERIFIED | Holdout có ground truth, camera/AVD ghi metric từng nhóm và control ảnh âm. |
| P1 | SKU mơ hồ, chỉnh sửa thủ công và Quick Scan offline trên thiết bị đích | NOT_VERIFIED | Mẫu biến thể gần giống, người dùng chọn lại, giữ edited fields, log zero traffic khi offline. |
| P1 | Real Gemini sau sửa `dl` | BLOCKED | Phê duyệt riêng, Billing/chi phí, raw artifact đã lọc và kết quả đúng từng trường. |
| P2 | Restart, backend unavailable, mất mạng trước/sau commit, media retry | MOCK_ONLY | Test Android live ở ba thời điểm lỗi, khóa journal và một lần học giá, có DB counter. |
| P2 | Timeout, quota, kill switch và consent xuyên suốt | MOCK_ONLY | FAKE_QA/fixture cho 429, 503, timeout, thiếu consent; zero retry POST và zero provider thật. |
| P2 | Cập nhật giá mất do lỗi lưu tệp và policy vòng đời dữ liệu | PARTIALLY_IMPLEMENTED | Fault-injection cho fail write; chốt retention quan sát/ảnh và phục hồi theo ID giao dịch. |
| P2 | APK secret inspection toàn diện và QA/local/remote parity | PARTIALLY_IMPLEMENTED | Quét thêm release/network config, artifact list và kiểm tra dữ liệu sau đổi phiên/restart. |

## 13. Ma trận nghiệm thu E2E

Dùng tài khoản QA tổng hợp A/B, đồng hồ có mốc, category/ ví có số dư biết trước, DB dùng một lần. Chụp screenshot liên kết bằng mã test/synthetic transaction ID; chỉ log HTTP status, số dòng, delta, hash hoặc mã lỗi.

| ID | Thao tác và biến thể | Kết quả phải ghi nhận |
|---|---|---|
| SCAN 01 | Camera sản phẩm mới, OCR + barcode + detector offline, mở review, sửa rồi confirm | Dữ liệu/mức tin cậy đối chiếu nhãn chuẩn; user edits giữ nguyên; trước confirm không có transaction/observation. |
| SCAN 02 | Seed lần mua A, quét lại cùng SKU và mẫu đổi size | Đúng biến thể/quy cách, khớp bộ nhớ khi hợp lệ, zero Gemini; giá của size khác không tự điền. |
| SCAN 03 | Hai biến thể bao bì gần giống, barcode mờ hoặc thiếu | UI yêu cầu chọn/sửa; không tự xác nhận SKU, giá hay học từ visual đơn lẻ. |
| SCAN 04 | Giỏ đa sản phẩm, một dòng giá null; duyệt giỏ, nhập tổng và confirm hai lần | N dòng theo thứ tự, null giữ nguyên, cùng giao dịch sau replay, delta ví khớp header, chỉ học dòng có chứng cứ. |
| SCAN 05 | Hóa đơn đa dòng, 0,5 kg, giảm giá dòng/hóa đơn, VAT inclusive/exclusive | Backend lưu đúng amount được duyệt, ví chỉ đổi một lần, warning đúng nếu 120.000/115.000 ₫, màn detail hiển thị snapshot. |
| SCAN 06 | Mua cùng SKU 180 ml và 1 L, kiểm tra năm nguồn, sửa/xóa rồi đổi sang B | 100.000/85.000 ₫/L, B không thấy lịch sử, edit/delete giữ transaction và ví, lịch sử/estimate/unknown không sinh lần mua. |
| SCAN 07 | Tắt mạng, scan mới/đã biết, truy cập bộ nhớ local, lưu bản nháp và restart | Local fallback khả dụng; bản nháp còn đúng account; không báo remote thành công. |
| SCAN 08 | Dùng disabled và fake timeout/429/503/quota, từ chối consent | Fallback local, thông báo đúng, zero retry POST tự động, zero request thật; kiểm tra no dispatch khi bị guard. |
| SCAN 09 | Confirm, đọc DB & ví QA, restart app, mở remote detail và truy cập bằng B | 1 header + N items + đúng liên kết và delta ví, 404 cho B, reload đủ dòng, không tăng số bản ghi. |
| SCAN 10 | Mất mạng trước gửi, sau commit trước response và lỗi finalize media; kill/restart | Journal giữ payload/key, kịch bản uncertain được replay an toàn, media-only không POST lại; không trùng giao dịch/quan sát. |

## 14. Kế hoạch dataset

Khoá manifest tái lập với SHA-256, biến thể, dung tích/khối lượng, barcode, ROI, thiết bị, ánh sáng, người gán nhãn và split. Ảnh thu trên dữ liệu QA có đồng ý; bỏ EXIF/GPS/VietQR/PII. Dùng hai người đối soát nhãn và sửa bất đồng trước chạy. Tách theo SKU/session chụp để tránh leak giữa enrollment và holdout. Không tăng training hoặc đổi model trước khi nhìn thấy lỗi theo nhóm. Real16 là tập sanity, 60 sparse là đánh giá detector tổng hợp, giữ riêng hai nhóm.

Đề xuất tối thiểu 120 ảnh sản phẩm Việt Nam holdout (SKU known/unseen/near-variant), 100 ảnh barcode rõ có mã chuẩn, 100 ảnh hóa đơn rõ với VAT/giảm giá, 40 ảnh cảnh đa vật thể/ảnh âm. Có thể tái sử dụng một ảnh giữa metric nếu khai báo rõ. Thêm các mẫu che, phản quang, nhòe vào stress split và báo riêng.

## 15. Tiêu chí nghiệm thu và khả năng đo

| Mục tiêu roadmap | Dataset, n dự kiến và ground truth | Phương pháp | Hiện có / có đo được ở gate sau? |
|---|---|---|---|
| Nhận diện sản phẩm ≥90% | 120 ảnh Việt Nam, nhãn SKU + brand/variant/size, 40 mỗi nhóm known/unseen/near-variant | Top-1 exact SKU, field accuracy riêng, abstain tính vào mẫu; report top-K/false acceptance | SS-05 encoder và Real16 AVD là proxy; đo được sau khi khoá holdout. |
| Tổng hóa đơn rõ ≥95% | 100 ảnh clear, tổng trên hóa đơn do hai người đối soát | Exact match VND trước chỉnh tay; tách các ca thiếu tổng/ảnh khó | Parser/UI synthetic có sẵn, chưa có accuracy thực; đo được sau thu ảnh. |
| Barcode đã biết ≥98% | 100 ảnh barcode rõ, string symbology/check digit chuẩn | Tỷ lệ đọc khớp cả chuỗi, no-read tính miss | Real16 có tín hiệu barcode lẻ; đo được khi manifest đủ. |
| Quick Scan <3 s | 60 scan Android trên thiết bị đích, 30 cold/30 warm, mốc từ ảnh sẵn sàng đến review | Wall-clock monotonic, p50/p95, áp ngưỡng tại p95; tách capture và preprocess để chẩn đoán | Mean lịch sử 1,692 s và 4,592 s khác build; đo được sau instrument timing. |
| Hybrid <8 s, mạng tốt | 40 ảnh đủ consent và cần cloud, profile mạng cố định, mốc từ yêu cầu tới kết quả hợp lệ | p95 end-to-end, ghi lỗi/timeout như miss; chạy riêng fake và thật | Có dữ liệu timeout/503 cũ, thiếu output sạch Flash-Lite; metric thật phụ thuộc phê duyệt riêng. |
| Giao dịch trùng =0 | 30 replay cố ý, 10 mỗi loại giỏ/hóa đơn/mất response; mỗi nghiệp vụ có 1 expected tx | Đếm header/link/items/ledger theo user và idempotency key, so delta ví | Backend QA replay qua; đo được live sau provision. |
| Tổng tiền bịa =0 | 30 case thiếu/mâu thuẫn amount, người dùng duyệt hoặc từ chối rõ | Không confirm → không row; xác nhận → DB bằng amount đã nhập, snapshot giá null giữ nguyên | Fixture Phase 1 và báo cáo 115k; đo được qua SCAN 04/05/09. |
| Rò dữ liệu chéo tài khoản =0 | 2 user + local, ít nhất 20 phép đọc/đổi phiên/restore | HTTP owner-only/404, kiểm tra Snap Inbox, media, Price Memory và ví | QA từng lớp có bằng chứng; đo được sau provision và restart. |

## 16. Thứ tự phụ thuộc

1. Provision QA cô lập và chặn đường production, dùng lại DDL/fixture hiện có.
2. Thu tập ảnh Việt Nam và khoá manifest độc lập song song với hạ tầng.
3. Chạy camera/Quick Scan baseline, điều tra từng lỗi local nhận diện, giữ user correction.
4. Xác minh Product Memory nhận diện lại và bảo vệ SKU mơ hồ.
5. Chạy Basket/Receipt từ AVD đến backend QA.
6. Chốt Transaction Items, ví, replay và account isolation trên cùng phiên.
7. Chốt Advanced Price Memory và retry sau commit.
8. Chạy Hybrid Router + Fake Gemini trên QA với lỗi/consent có kiểm soát.
9. Chuẩn bị benchmark provider thật, chờ phê duyệt riêng.
10. Nghiệm thu camera, độ trễ và bộ nhớ trên Android vật lý.
11. Demo readiness, bao gồm offline, xử lý lỗi và xuất bằng chứng đã lọc.

## 17. Riêng tư và giới hạn chi phí

Cấp tài khoản QA tổng hợp, bind loopback, tắt đường tới production và fail-closed dựa trên danh tính môi trường/schema. Android backup excludes `smart_snap`, receipts và journal sync tương ứng. Consent trước crop, chặn PII, chỉ cho dữ liệu test, không log raw OCR/ảnh chứa dữ liệu riêng. Fake mode phải tách khỏi đường provider thật; kiểm thử quota/kill switch và zero automatic retry. Bất kỳ real benchmark nào trong gate tương lai cần phê duyệt ngân sách/quota, xác minh Billing rõ ràng và giữ khóa phía backend.

Kiểm tra APK Gate 0 chỉ đọc DEX và asset/raw nhỏ của đúng artifact QA đang cài. Quét mẫu Google key, JWT và PEM private key đều ABSENT trong phạm vi này. Đây là rà tĩnh cơ bản; cần kiểm tra release, native/resource còn lại và logging trước demo. Chỉ xuất SET/NOT SET hoặc FOUND/ABSENT, không xuất chuỗi trùng.

## 18. Rủi ro và chặn nghiệm thu

- Loader Finance QA khởi tạo `snaps` thiếu cột và ledger so với fixture scan tích hợp. Bật flag đơn thuần sẽ không đủ. Dùng lại fixture đúng hợp đồng, test startup với preflight QA thay vì tạo bảng nghiệp vụ mới.
- APK hiện dùng QA 8082, rebuild thường có thể đi 8081; reverse 8081 đang tồn tại. Rủi ro là cấu hình sai, chưa có bằng chứng đã gọi production trong audit.
- Migration items phải đứng trước workload detail; QA topology hiện không có DB hoạt động để đọc trạng thái table. Lịch sử UP/DOWN chỉ áp dụng cho schema dùng một lần đã thử.
- Bằng chứng khác build và khác dataset, đặc biệt SS-04A latency và SS-05A synthetic. Không dựa vào một ảnh hoặc benchmark nhỏ để đổi model.
- Không có output sạch real-provider sau `dl`; Billing hiện chưa xác minh. Khóa nhánh này đến gate được phê duyệt.
- Price Memory ghi sau giao dịch thành công và có thể hụt khi lỗi tệp; bổ sung phép đo recovery trước khi tuyên bố đầy đủ.
- Chưa có nghiệm thu camera vật lý và chưa quan sát backend QA lắng nghe ở thời điểm audit.

## 19. Trình tự Gate SS-06 đề xuất

| Gate | Deliverable và điều kiện ra |
|---|---|
| Gate 0 | Báo cáo audit và baseline, không triển khai. |
| Gate 1 | QA launcher đủ schema scan + transaction items, build QA fail-closed, identity/read-only smoke và SCAN 04/05/09/10 đầu tiên trên AVD với provider disabled. |
| Gate 2 | Holdout camera Việt Nam, baseline accuracy/latency, sửa tối thiểu lỗi local được tái hiện, SCAN 01/02/03/07. |
| Gate 3 | Lặp SCAN 04/05/06/09/10 có wallet, account B, restart và fault-injection Price Memory. |
| Gate 4 | SCAN 08 với fake provider và các guard; real-provider benchmark là nhánh riêng, cần phê duyệt. |
| Gate 5 | Thiết bị Android vật lý, đối chiếu acceptance metrics và demo readiness. Buddy chỉ xem xét sau nghiệm thu riêng. |

## 20. Khuyến nghị cuối

**Nhiệm vụ tiếp theo đề xuất: SS-06 Gate 1 — dựng và kiểm chứng tuyến QA cô lập cho scan confirm remote.** Dùng fixture `SmartSnapScanTransactionMariaDbIntegrationTest` làm chuẩn schema của launcher, tái dùng Phase 1 UP và wallet migrations, xác minh listener 8082 và nhận diện DB dùng một lần, rồi build APK QA với đích 8082 được kiểm tra và không cho nó đi nhầm 8081. Khởi đầu provider disabled. Chạy AVD smoke đọc chỉ đọc với user QA, rồi confirm một basket và một receipt, đối chiếu cùng ID trên UI/HTTP/DB/Wallet/Price Memory; tái gửi và restart. Bàn giao bằng chứng theo từng case. Chưa thực hiện Gate 1 trong audit này.

**Chạy khi vào Gate 1:** Testcontainers schema/preflight và `SmartSnapScanTransactionMariaDbIntegrationTest`, selected transaction/wallet balance tests theo hạng mục sửa, `SmartSnapConfirmRepositoryTest`, Phase 1 detail và Phase 2 history instrumentation liên quan; thêm SCAN 04/05/09/10 thật, rồi SCAN 06 với account A/B. Kiểm tra fail-closed của URL và schema bằng smoke kiểm soát.

**Tái sử dụng:** CameraX/Quick Scan/Smart Product Focus, cả bốn asset hiện hữu, Basket/Receipt parser và màn review, controller/transaction items, idempotency journal, Wallet/Finance, cùng Product Memory và Price History. Chỉ sửa phần có lỗi được chứng minh. Không lặp vô cớ toàn bộ 500 ca Android/157 backend Phase 1, huấn luyện/download lại ML, tái chạy Real16 hoặc sparse benchmark không đổi, gọi lại Gemini để lấp log cũ, hay áp production migrations.

### Đối chiếu Git sau audit

Dự kiến duy nhất một dòng mới `?? docs/reports/SS-06-gap-closure-and-e2e-acceptance-plan.md`. Kết quả kiểm tra sau khi lưu nằm ở cuối mục này.


Đã xác minh sau khi lưu. Branch và HEAD khớp baseline. Status có 63 ` M`, 2 `A `, 13 `AM`, 789 `??`. Khi bỏ đúng dòng báo cáo mới, hash status và danh sách untracked khớp baseline. `git diff --stat` khớp nguyên hash.
