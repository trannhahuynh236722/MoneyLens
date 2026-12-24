# SS-06 Gate 2 Preparation — Kiểm toán Camera và nhận diện

Ngày 11/12/2026 · MoneyLens · Kiểm toán chỉ đọc.

## 1. Tóm tắt điều hành

**GO có điều kiện cho chuẩn bị và đo baseline Gate 2. NO-GO cho nghiệm thu camera vật lý, độ chính xác Việt Nam và Gemini thật.** Pipeline chụp, tiền xử lý, ML Kit/LiteRT, review, xác nhận, giao dịch và học giá đã có các điểm nối. Bằng chứng mạnh nhất gồm ML Kit/LiteRT chạy trên pixel ảnh đã lưu ở AVD và Gate 1 chạy HTTP thật từ AVD qua MariaDB QA. CameraX shutter từng bị skip vì AVD không bind camera. Detector V2 sparse dùng ảnh ghép. Custom Encoder V1 chạy ở harness AVD; UI hiện vẫn khởi tạo MobileNet mặc định. Chỉ tạo báo cáo này; không chạy lại test, khởi động backend, đụng device hoặc gọi provider.

## 2. Git và workspace baseline

`D:/doan2`, branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Status ban đầu: 63 ` M`, 13 `AM`, 2 `A `, 797 untracked. Staged 15 file, +710 dòng; unstaged 76 file, +14.793/−1.977 dòng. Đã chụp toàn bộ status NUL, danh sách untracked và hash nội dung từng file untracked; hash index và diff binary so HEAD. Baseline gồm cả công việc chưa commit của các mốc trước và 797 file untracked quan sát được ở đầu lượt này. Hash ban đầu: status `a96cecdc33dd0a51001b9579aed5f306ec351bf234d9ce209f14e84f159129f4`, danh sách untracked `470253f115460bda041ae6d2b29b1a0a5ecd1ccce52546c1d61061b8599cb728`, diff binary `7ae9a11a2c73ecf4c424f4082256b079a96b951e0252cad81193eade147a4e06`, index `c6120bb4178944342e67e15a1b427b0969cc53576b782ff566c30478ced0da29`. Phạm vi hash untracked là file Git liệt kê khi loại ignore. Model được đối chiếu riêng ở mục 7.

`.gitignore` loại raw/processed datasets, ảnh intake, Real16 JPG/ZIP và dump SQL; ngoại lệ QA scan fixture và UP/DOWN Phase 1 có đường dẫn cụ thể. Đã dùng đúng báo cáo nguồn. [SS-05](SS-05-custom-ml-training-and-android-deployment-report.md) · [SS-05A](SS-05A-smart-basket-and-smart-receipt-report.md) · [Phase 1](SS-05B-phase1-transaction-items-report.md) · [Phase 2](SS-05B-phase2-advanced-price-memory-report.md) · [Gate 0](SS-06-gap-closure-and-e2e-acceptance-plan.md) · [Gate 1](SS-06-gate1-qa-e2e-acceptance-report.md)

## 3. Kiến trúc hiện có và ma trận bằng chứng

CameraX/Photo Picker → `ImagePreprocessor` → `QuickScanEngine` → parser/local routing → review/correction → `AiConfirmationScreen` → local save hoặc remote confirm/journal → items, ví, detail và Price Memory. Basket bổ sung detector/crop/visual lookup. Hybrid cloud là nhánh tùy điều kiện riêng; Gate 2 baseline giữ provider tắt.

| Khả năng | Trạng thái chính | Bằng chứng và giới hạn |
|---|---|---|
| Capture bằng shutter CameraX | BLOCKED | Group 7A: 3 pass/1 skip trên AVD API 35; ca shutter skip do lens/HAL. Chưa có phép thử vật lý. Mục 4. |
| ML Kit OCR thực thi trên pixel ảnh lưu | VERIFIED | Group 7A OCR fixture và Real16 12 record AVD. Phạm vi là runtime, không phải accuracy Việt Nam. Mục 5. |
| Parser OCR và luồng review với chuỗi/fixture | VERIFIED | Unit parser/Quick Scan, Group 6B 5/5 ngày 09/11/2026 và Group 7A trên AVD. Mục 5. |
| Barcode ML Kit từ ảnh | PARTIALLY VERIFIED | Real16 chạy pipeline ML Kit; chưa có mẫu số ground truth barcode đủ để đo tỷ lệ đúng. Mục 6. |
| TFLite detector runtime | VERIFIED | SS-05 AVD chạy inference V1 trên 12 ảnh; V2 có asset/benchmark và là mặc định code. Mục 7. |
| Detector V2 sparse benchmark | SYNTHETIC ONLY | 60 ảnh ghép, có ảnh âm; không phải cảnh camera. Mục 7. |
| Visual embedding Android | VERIFIED | MobileNet 12/12 SS-04B; custom 12/12 SS-05 AVD harness. Mục 8. |
| Visual retrieval/variant Việt Nam | NOT VERIFIED | Retrieval lịch sử thuộc GroceryStore/Real16 và fixture; thiếu holdout Việt Nam. Mục 8. |
| Foreground và user tap | PARTIALLY VERIFIED | Unit Focus, Real16 và Basket UI; chưa đo đúng ROI được chụp trên nhiều sensor/aspect. Mục 9. |
| Hybrid router, fallback và guard | SYNTHETIC ONLY | JVM/fake provider/backend fixture; tư liệu provider thật có phạm vi riêng. Mục 10. |
| Gemini thật sau sửa dl | NOT VERIFIED | Không có lượt benchmark đầy đủ sau sửa. Mục 10. |
| Basket/Receipt từ snapshot đã duyệt đến remote detail | VERIFIED | Gate 1 AVD HTTP thật + MariaDB; đầu vào tổng hợp, không qua pixel camera. Mục 11. |
| Price Memory theo tài khoản và replay | VERIFIED | Phase 2 unit/AVD, Gate 1 live của tài khoản tổng hợp. Mục 12. |
| Backfill lần học bị hụt sau commit | NOT IMPLEMENTED | Journal không có nhánh phục hồi quan sát riêng; Gate 1 tái hiện lỗi. Mục 12. |
| Full camera E2E trên thiết bị vật lý | NOT VERIFIED | Chưa có evidence artifact tương ứng. Mục 16. |

Các kết quả được dẫn là kết quả đã lưu, không phải test chạy trong lượt audit này. Test và đường dẫn nguồn được mở rộng bên dưới.

## 4. CameraX

`app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt` kiểm quyền CAMERA, khởi tạo `ProcessCameraProvider`, bind Preview và `ImageCapture` theo lifecycle, dispose qua `unbindAll`. Nút chụp/photo picker bị khóa khi `isCapturing`; callback reset trạng thái và báo lỗi. Capture dùng `takePicture(OutputFileOptions)` vào `cacheDir/receipts`; không có ImageProxy phải đóng trên đường chụp file này. Rà vòng đời hậu cảnh, permission deny/revoke, seal double-tap và lỗi file trên máy thật. Không suy ra test FPS/AF/flash từ việc viewfinder render.

`data/smartsnap/ImagePreprocessor.kt` đọc bounds, sample, quay EXIF 90/180/270 cộng thao tác xoay, giới hạn cạnh phân tích 1.600, tạo thumb 256, tăng tương phản và đánh giá chất lượng. Nhánh EXIF hiện xử lý góc quay, cần fixture mirror/transposition. `QuickScanEngine.runQuickScan` giải phóng bitmap chính/OCR trong finally; `ReceiptReviewScreen.kt` decode preview riêng, cần đo peak heap và vòng đời khi xoay/thoát liên tục. `CloudImageCropPreparer.kt` xử lý crop/preview riêng; dùng các cặp portrait/landscape và góc ảnh để kiểm tra mapping. `Group7ARealCameraOcrE2eTest.test01_realCameraXCaptureAndShutter` xác nhận skip vì CameraValidator trên AVD API 35. `Group6BCameraOcrUiTest` chứng minh permission/control và review UI; `CameraReceiptSaveUiE2eTest` có navigation smoke. [Group 7A](../../qa/ui-final/group7a/STATUS.md) · [Group 6B](../../qa/ui-final/group6b/STATUS.md)

## 5. OCR

`QuickScanEngine.kt` dùng `MlKitOcrTextDetector.recognizeLinesWithBoxes`, Latin recognizer 16.0.1, bitmap đã định hướng và tọa độ từng dòng. Client đóng ở success/failure/cancel. `ReceiptOcrEngine.kt` là đường OCR receipt cũ có sampling. `ProductScanParser.parse` dùng multiline, chuẩn hóa ASCII để nhận diện cụm từ, xếp hạng tên, detect brand/variant, parse size, chặn ngày/expiry/barcode làm giá và đưa nhiều giá xung đột ra review. Quantity mua của hóa đơn do `SmartReceiptEngine` trích, khác package size. Threshold chất lượng/heuristic review và ML Kit OCR text box không phải xác suất SKU đã hiệu chuẩn. Blur/glare/che khuất/rotation vật lý chưa có tỷ lệ đúng.

- Pixel thật trên ảnh lưu: `SmartSnapRealImageEvaluationTest`, JSON Android 12 record Real16. Pixel tổng hợp: Group 7A `test02_realMlKitOcrIntegrationOnFixture` đọc được nhà hàng/ngày/380.000 ₫ trên AVD.
- Input mock hoặc chuỗi: `SmartSnapQuickScanUnitTest`, suite parser và `HybridRecognitionAndFusionTest`; chứng minh logic normalizer/giá và giữ trường sửa, không đo OCR.
- Cần accession rõ chữ/giọng dấu tiếng Việt, dòng đơn vị hoặc giá đứt, phiếu mờ/phản quang, OCR CER và exact total trước khi người dùng chỉnh. [Real16](SS-03-V2-3-grocerystore-real16-benchmark-final-report.md) · [SS-04A](SS-04A-smart-product-focus-and-visual-memory-report.md)

## 6. Barcode

`QuickScanEngine.MlKitBarcodeDetector.detectBarcodes` dùng bundled ML Kit 17.3.0 mặc định, bitmap màu đã orient/sample; format label ánh xạ EAN-13/EAN-8/UPC-A/UPC-E/QR/Code 128, format khác không tự có bằng chứng hỗ trợ end-to-end. Giá trị trống bị bỏ, `ProductScanParser.parse` chọn barcode nonblank đầu; chưa thấy quy tắc chọn đa mã, dedup/chấm chất lượng hoặc kiểm tra checksum riêng ở app. ML Kit có failure/empty fallback. `ProductMemoryRepository.matchProduct` tra barcode local theo tài khoản rồi kiểm tra xung đột variant/size; barcode lạ không có catalog tự xác định SKU, OCR/partial/unknown vẫn cần review. QR/VietQR cần privacy check riêng. Real16 có trường barcode, còn unit dùng `BarcodeCandidate` dựng sẵn; chưa có tỷ lệ exact per-format hay ảnh mã hư vật lý. Chạy offline/airplane mode trên device với bao bì rõ, rách, cong và ảnh nhiều mã.

## 7. Detector V1/V2

`ProductObjectDetector.kt` định nghĩa port/box. `LiteRtProductObjectDetector.kt` mmap asset, LiteRT CPU 4 thread, input RGB vuông 320×320, float theo buffer chuẩn hóa, tensor 20×20×5. Mặc định V2, score 0,35, NMS IoU 0,45, tối đa 20; sigmoid/offset grid → box [0,1], bỏ NaN/Inf, NMS greedy. Resize vuông và mapping về ROI normalized cần đo với bao bì dài và ảnh quá dọc; init/inference lỗi trả danh sách rỗng để fallback. Cần đo ROI foreground, không đánh giá chỉ dựa số box.

| TFLite | SHA-256 đọc trực tiếp | Đối chiếu |
|---|---|---|
| MobileNet generic | `BBBB4C51A55A53905AF1DAEC995CA1AAE355046F8839BB8C9F5CE9271394BC40` | SS-04B/SS-05A |
| Detector V1 đóng gói | `2194CEE6E6216904D35AEC6FDBC28987972E92A3700EFCD6A972E04D397BC362` | Model card + bản trong ml/models |
| Detector V1 FP32, artifact offline | `AE9991520EE476F8E697EF4CF3892BB69EA07542078BA2BE8ADBFEA278208A67` | Model card; không phải asset mặc định |
| Detector V2 | `D5B8EBA90557ECA61956330090CCAFF261EA0946EA6A933D82EEBB6A7E89B84F` | Model card + bản trong ml/models |
| Encoder V1 | `68041613D4035D890DFC470E355EA237DF92C9A8C4C3EC3141281503249D26D3` | Model card + bản trong ml/models |

SS-05 V1 chạy trên AVD (~65,2 ms trung bình detector theo báo cáo). SKU-110K là ảnh kệ dày và có ảnh thật trong dataset, precision/recall không đại diện cảnh cầm tay. SS-05A sparse 60 cảnh ghép, 10 cảnh âm; ngưỡng benchmark V1 0,25 vs V2 0,35; F1 0,0147 → 0,3983, MAE 22,5 → 0,933. Đây là so sánh hai cấu hình theo artifact, chưa tách ảnh hưởng threshold. Đối chứng V2 trên ảnh kệ SKU-110K và ảnh Việt Nam chụp thật cần báo riêng. [Benchmark JSON](../../ml/evaluation/ss05a_detector_v1_vs_v2.json) · [SS-05](SS-05-custom-ml-training-and-android-deployment-report.md)

## 8. Visual Memory

`ProductVisualMemory.kt`: `LiteRtProductImageEmbedder.embed` crop ROI, resize tensor, RGB chuẩn hóa, L2 và cosine. `findTopCandidates` lọc account/model/preprocessing tương thích, mặc định Top-3 và yêu cầu xác nhận. `SmartBasketEngine.recognizeCrop` lấy Top-1 từ visual ở ngưỡng 0,78; ngưỡng này chưa có calibration Việt Nam. Repository visual partition theo account; metadata Product Memory so barcode/tên/brand/variant/size và đánh dấu nhiều ứng viên. `AiConfirmationScreen.kt` và `ReceiptReviewScreen.kt` gọi embedder mặc định **MobileNet generic**, còn test AVD truyền asset Encoder V1 tường minh. Không gộp kết quả hai model. Nếu chuyển model sau này, cần plan tái tạo vector tương thích hoặc giữ phiên bản cũ trong quá trình chuyển, không trộn vector khác version.

SS-04B 12/12 inference, 1.024 chiều; Top-1 đúng 1/4 memory-test. SS-05 custom 256 chiều chạy 12/12 ảnh AVD; offline Top-1/3 91,24%/98,54%, margin trung bình 0,4387 so generic 0,0730 theo benchmark riêng. Một mẫu tăng margin không chứng minh phân biệt biến thể ở Việt Nam. `Ss04aUnitFocusAndVisualMemoryTest` và `ProductMemoryRepositoryTest` kiểm logic, persist, xung đột. Gate 2 cần enrollment/holdout tách session, near-variant pairs, unknown reject và top1–top2 margin. [SS-04B](SS-04B-litert-visual-memory-and-custom-ml-readiness.md) · [SS-05](SS-05-custom-ml-training-and-android-deployment-report.md)

## 9. Smart Product Focus

`SmartProductFocus.focusProductOcr` xếp dòng theo chiều cao/diện tích, khoảng cách tâm, loại nhiễu và gom vùng quanh anchor; `rankProductDetections` kết hợp detector confidence × diện tích × tâm × OCR overlap. `SmartBasketEngine` fallback OCR focus khi không có box. `SmartBasketAndReceiptCards.kt` hiển thị ROI/tap, preview `FillBounds` và tỷ lệ UI có clamp; `ReceiptReviewScreen` có preview crop riêng dạng Fit. Nên kiểm tra tap và overlay thuộc cùng hệ tọa độ khi letterbox/orient/rotate; không suy lỗi chưa tái hiện. Test unit SS-04A và ảnh Basket AVD cho bằng chứng hỗ trợ; chưa biết top-1 foreground camera Việt Nam, độ ổn định ở nhiều sản phẩm hoặc lỗi chọn vật thể lớn ở nền. [SS-04A](SS-04A-smart-product-focus-and-visual-memory-report.md) · [SS-05A](SS-05A-smart-basket-and-smart-receipt-report.md)

## 10. Hybrid và Gemini

`HybridRecognitionEngine.assessLocal` phân nhánh receipt/local, với product thì OCR + barcode → memory lookup có size/variant guard → hợp nhất tín hiệu/giá → quality/ambiguous/identified/partial/unknown. Exact memory có ưu tiên điền field khi hợp lệ; visual/detector chủ yếu đưa ROI/ứng viên qua nhánh Basket, không được coi là xác nhận SKU. Router dùng rule/evidence, không phải confidence probability đã calibration. Privacy/quality chặn cloud; local đủ thì skip; thiếu hoặc mơ hồ có thể gợi ý phân tích sâu. `ReceiptReviewScreen.kt` + `HybridCloudAnalysisRepository.kt` yêu cầu thao tác đồng ý, crop review, privacy notice, ràng buộc age/region, SHA crop và sanitization. Backend `HybridAnalysisOrchestrator`, `ProviderBudgetGuard`, `StructuredResponseValidator` điều phối timeout/quota/consent; 429/503/IO → fallback local, không POST retry tự động. `HybridRecognitionAndFusionTest`, `CloudPrivacyAndHybridRepoTest`, SS-03 QA/fake kiểm các nhánh và giữ `userEditedFields`.

Gemini cấu hình mặc định DISABLED; Gate 1 cũng khóa DISABLED. Lịch sử Flash-Lite 8 HTTP 200, 7 thiếu output chi tiết và 1 validator từ chối dl. Source validator đã thêm dl; Flash 3.8 cũ 5 timeout + 3 HTTP 503. **Chỉ sẵn sàng cho thử có kiểm soát bằng fake/disabled trong Gate 2**. Real provider đợi ủy quyền riêng, đồng ý, safe crop, Billing/quota được xác nhận và artifact ghi đúng. [SS-03 V2](SS-03-V2-hybrid-ai-product-memory-report.md) · [Real16](SS-03-V2-3-grocerystore-real16-benchmark-final-report.md)

## 11. Smart Basket và Receipt

`SmartBasketEngine.kt` crop theo detector/OCR, chạy nhận diện giới hạn song song và giữ null. `SmartReceiptEngine.kt` xử lý multiline, quantity decimal, VAT, chiết khấu và warning. `ReceiptReviewScreen.kt` cùng `SmartBasketAndReceiptCards.kt` cho duyệt từng dòng, nhập giá và áp giỏ; `AiConfirmationScreen.kt` nhận snapshot đã duyệt, validate và gửi local/remote khi người dùng bấm xác nhận. Giá không biết không đổi thành 0; amount xác nhận giữ nguyên khi lệch và backend đối soát riêng. Phase 1 Testcontainers và Gate 1 AVD live xác minh items/ví/idempotency, 120.000 tính lại vs 115.000 đã xác nhận. `SmartBasketAndReceiptUiTest` dùng fixture tổng hợp. Bước pixel camera → áp đúng giỏ/hóa đơn → xác nhận thật trên máy vẫn cần thử. [Gate 1](SS-06-gate1-qa-e2e-acceptance-report.md)

## 12. Price Memory và lỗi sau commit

`ConfirmedPriceLearning.learnSavedItems` chỉ chạy sau save, kiểm identity, index/tên/giá với evidence và bỏ null, provenance không đủ hoặc reference/history. `PriceObservation.kt` quy đổi decimal; `ProductMemoryRepository.kt` dùng kho file atomically move, scope account và dedup transaction + line; edit/delete giữ header/ví, tombstone quan sát giúp một số retry không học lại. `PriceIntelligenceEngine.summarizePurchases` giữ đo lường tương thích. `AdvancedPriceMemoryTest`, `ReceiptSaveRepositoryTest`, `AdvancedPriceHistoryUiTest` chứng minh lưu/chỉnh/xóa; Gate 1 có 5 quan sát A/0 B, retry không trùng.

**Backfill sau lỗi ghi chưa có trong đường đã kiểm tra.** Hàm học catch/log rồi tiếp tục. `SmartSnapConfirmRepository.finalizeMediaAndComplete` lấy items từ response; media-only resume dựng response tổng hợp không có items. `PendingConfirmationStore` lưu journal xác nhận và payload, chưa có trạng thái durable ghi giá thiếu hay drain từ persisted detail. Gate 1 giao dịch #5 vẫn commit trong khi số quan sát không tăng. Không retry giao dịch để bù lịch sử. Kế hoạch I mô tả khôi phục chọn lọc, cần quyết định retention riêng. [Phase 2](SS-05B-phase2-advanced-price-memory-report.md) · [Gate 1](SS-06-gate1-qa-e2e-acceptance-report.md)

## 13. SCAN 01–10 theo Gate 0

Ký hiệu **ảnh** là input pixel thật cần cho nghiệm thu nhận diện; **camera** là yêu cầu chụp vật lý nếu muốn đóng tiêu chí capture tương ứng. Các ca persistence/fault có thể kiểm riêng với fixture mà không thay đổi mục đích gốc. [Ma trận gốc Gate 0, mục 13](SS-06-gap-closure-and-e2e-acceptance-plan.md)

| SCAN / mục đích gốc | Nguồn và bằng chứng hiện có | Thiếu, ảnh/camera | Kết quả và bằng chứng chấp nhận |
|---|---|---|---|
| 01 Camera sản phẩm mới, OCR/barcode/detector offline, review, sửa rồi confirm | CameraScreen, QuickScanEngine, ReceiptReviewScreen; Group 7A, Real16 | Ảnh có, camera có; shutter blocked | Video/mốc capture→review, nhãn và kết quả từng trường, edited fields bền, DB/observation trước confirm bằng 0. |
| 02 Seed lần mua A, quét lại cùng SKU và mẫu đổi size | ProductMemoryRepository/HybridRecognitionEngine; ProductMemoryRepositoryTest, Real16 | Ảnh có, camera cần cho phiên vận hành | So SKU/variant/size và case đổi quy cách; log 0 cloud; không tự điền giá size khác. |
| 03 Bao bì gần giống, barcode mờ/thiếu, yêu cầu chọn | SmartProductFocus, ProductVisualMemory, SmartResultFusion; SS-04A unit/Real16 | Ảnh có; camera cần để nghiệm thu điều kiện ánh sáng | Lưu ranked candidates, conflict/abstain, thao tác người dùng; không tự khẳng định SKU hay giá. |
| 04 Basket nhiều món, có giá null, áp giỏ, nhập tổng và confirm hai lần | SmartBasketEngine, SmartBasketAndReceiptCards, SmartSnapConfirmRepository; Gate 1 test | Ảnh và camera cho capture-to-review; remote fixture đã chạy | Đối chiếu N dòng, null, cùng tx ID, wallet delta một lần, chỉ học dòng hợp lệ. |
| 05 Receipt 0,5 kg, nhiều dòng, giảm dòng/hóa đơn, VAT inclusive/exclusive | SmartReceiptEngine, ReceiptReviewScreen, AiConfirmationScreen; SmartBasketAndReceiptTest + Gate 1 | Ảnh/camera cho OCR thực; bổ sung coverage inclusive/exclusive trên ảnh | 120k vs 115k warning, lưu amount đã duyệt, ví và detail đúng, lưu bản ground truth từng dòng. |
| 06 Cùng SKU 180 ml/1 L, năm nguồn, sửa/xóa, đổi sang B | PriceObservation, PriceIntelligenceEngine, ProductPriceHistory; Phase 2 UI/JVM, Gate 1 A/B | Ảnh/camera không bắt buộc cho persistence; cần nối provenance từ ảnh khi test nhận diện | 100.000/85.000 ₫/L, B không thấy dữ liệu, edit/delete không đổi transaction/ví, nguồn thiếu/estimate không học. |
| 07 Offline, quét mới/đã biết, local memory, lưu draft, restart | QuickScanEngine, SnapInboxStore/Screen; Real16 và store tests | Ảnh có, camera có cho offline capture vật lý; chưa có phiên xuyên suốt | Log không có cloud/network, draft còn đúng account sau restart, không báo remote thành công. |
| 08 Disabled/fake timeout/429/503/quota và từ chối consent | HybridCloudAnalysisRepository và backend guard; SS-03 fake tests | Ảnh QA crop phù hợp nếu kiểm privacy từ pixel; camera không bắt buộc | Fallback/hiển thị đúng, zero retry tự động, zero provider thật, guard không dispatch. |
| 09 Confirm, DB/ví, restart, remote detail và B | SmartSnapGate1QaTest, RemoteTransactionDetailScreen, backend transaction/wallet | Không cần ảnh/camera để kiểm readback; Gate 1 live đã chạy | Một header/N items/ledger/link, owner 200/B 404, cùng ID UI/API/DB, delta đúng. |
| 10 Mất trước gửi/sau commit và lỗi media; kill/restart | PendingConfirmationStore, SmartSnapConfirmRepository, TransactionMediaRepository; Gate 1 | Camera không bắt buộc; dùng ảnh nguồn thật cho media bổ sung | Giữ journal/key, replay sau restart, media-only không POST, không tăng duplicate/wallet/observation; Gate 1 dùng injector, bổ sung mất mạng thật và kill tại media pending. |

## 14. Dataset readiness

Đã thấy `ml/datasets/ss05_detector_sku110k` train/val/test + manifest, `ss05_encoder_grocerystore` train/test + manifest, `ss05a_sparse_eval/manifest.json`, model cards và metrics trong `ml/models`, `ml/evaluation`. `prepare_ss05_datasets.py` ghi SHA và official split; `build_sparse_eval_and_train_v2.py` tách GroceryStore train/test và loại hash Real16. `intake_real_images.py` ghi original/normalized SHA; `validate_ss04_dataset.py` tìm duplicate/overlap và chia theo session + ảnh gốc. Quy tắc hiện tại chưa tự chứng minh tách cùng SKU qua mọi session hoặc phát hiện near-duplicate vượt hash; khoá group liên thông theo SKU, session, ảnh gốc và cặp perceptual-hash trước split. Với known-SKU retrieval cố ý trùng SKU enrollment/test, dùng ảnh và session hoàn toàn riêng, báo rõ cohort và giữ unseen SKU tách hẳn.

Kế hoạch **360 lượt mẫu tối thiểu** từ Gate 0 vẫn khả thi nếu có quyền thu ảnh và hai người gán nhãn: 120 sản phẩm, 100 barcode rõ, 100 hóa đơn rõ, 40 multiobject/negative. Nếu một ảnh phục vụ nhiều metric, báo số ảnh duy nhất và số lượt riêng; chưa có bộ hoàn chỉnh trong audit. Phân nhóm sữa/đồ uống/chai, mì/thực phẩm, đồ gia dụng, bao bì tương tự, variant/quy cách, mã rõ/hỏng, cảnh âm và nhiều sản phẩm. Thêm stress split cho mã mờ/rách/cong, hóa đơn che/nhòe, highlights, góc xiên, nền kệ, portrait/landscape và thiết bị khác nhau. Không đẩy stress vào denominator clear một cách tùy ý.

Manifest cần source/license/consent, SHA gốc và sạch, SKU/brand/variant/quy cách, barcode symbology/chữ số, bbox/foreground, receipt total/line/VAT/discount, device/session và tags lighting/quality. Đối soát hai người, adjudication và version manifest; giữ originals hạn chế truy cập, redaction PII/VietQR/EXIF để test/review. SKU-110K được ghi là academic/non-commercial trong script, GroceryStore MIT theo tư liệu repo. Xác nhận quyền sử dụng nguồn, ảnh mới và derivative trước khi chia sẻ hay tái train. Real16 là sanity, 60 ảnh ghép chỉ là synthetic. Không download hay tạo dataset trong audit. [Manifest Real16](../evaluation/real-images/grocerystore-real16/MoneyLens_Real16_Grocery/manifest.csv) · [Validator split](../../ml/scripts/validate_ss04_dataset.py)

## 15. Baseline chất lượng và hiệu năng

| Chỉ số | Có sẵn | Cần đo / trạng thái |
|---|---|---|
| OCR exact total và CER | Group 7A một receipt fixture 380.000 ₫; Real16 OCR pixel | Thiếu metric Việt Nam. Dùng 100 hóa đơn rõ gán nhãn, exact total trước sửa; CER/token accuracy theo trường. |
| SKU/brand/variant/quy cách, unknown rate | Encoder validation 93,88% trên 49 ảnh/13 lớp, khác SKU app | 120 ảnh holdout; exact SKU, field counts, abstain/false accept, near-variant confusion. |
| Barcode | Real16 có decode pipeline | 100 barcode rõ đã biết, exact symbology/chuỗi; log no-read, damaged tách riêng. |
| Detector | Sparse V1 P/R/F1 0,0083/0,0616/0,0147; V2 0,3602/0,4455/0,3983. V1 SKU-110K 0,2408/0,0673/0,1052 | FPR theo ảnh âm và F1/IoU50 theo bucket trên camera thật; 61 → 0 là **số** false detections trên 10 ảnh âm synthetic, không phải FPR vật lý. |
| Visual retrieval | SS-05 custom offline Top-1/3 91,24%/98,54%, generic 91,97%/97,08%; Real16 nhỏ | Top-K, margin và rejection theo từng model thực chạy trên holdout, đủ đồng biến thể. |
| Latency Quick Scan và init | Real16 1.691,8 ms mean SS-03 và 4.592,2 ms mean SS-04A khác build; SS-05 encoder init 7 ms, infer mean 16,8 ms; generic SS-04B mean 1,3 ms | Mount/camera cold, decode, OCR/barcode/ROI, model init/warm và time tới review. 30 cold + 30 warm, p50/p95 trên mỗi thiết bị/profile; chưa có p95 vật lý. |
| Bộ nhớ, pin và nhiệt | Diagnostics có estimated bitmap bytes, không phải PSS/heap peak. Chưa có pin/nhiệt hợp lệ | Android Studio/Perfetto cho peak PSS, GC, ANR, camera reopen, nhiệt; đo chuỗi scan và idle control trước đặt ngưỡng. |

Gate 0 liệt kê **mục tiêu roadmap đề xuất**, chưa có phê duyệt ngưỡng nghiệm thu chính thức trong báo cáo: SKU ≥90%, tổng hóa đơn rõ ≥95%, barcode đã biết ≥98%, Quick Scan p95 <3 s. Tất cả là **provisional**, giữ denominator cố định và công bố CI/lỗi theo nhóm; không dùng mean cũ làm PASS p95. [Mục 15 Gate 0](SS-06-gap-closure-and-e2e-acceptance-plan.md) · [SS-05A JSON](../../ml/evaluation/ss05a_detector_v1_vs_v2.json)

## 16. Sẵn sàng thiết bị vật lý

Min SDK 29, version catalog hiện CameraX 1.4.1 (core/camera2/lifecycle/view), ML Kit OCR 16.0.1, barcode 17.3.0, LiteRT 1.4.0. Kiểm APK/ABI, page size, camera HAL lens facing, autofocus, flash, rotation và camera permission trên ít nhất một thiết bị thật đã dành riêng cho QA. Android Studio cho Logcat đã lọc, profiler và instrumentation; scan local có thể chạy offline. Khi cần HTTP QA, dùng APK `-Pmoneylens.isolatedQa=true` khóa loopback 8082 và reverse USB riêng trên serial đã duyệt; xác minh identity trước thao tác ghi. Production config và thiết bị người dùng giữ nguyên. Kiểm cache→private storage, disk-full, process death, ảnh lớn, không dọn dữ liệu ngoài run QA. Không đọc live device hoặc đổi cấu hình trong audit này; AVD API 37 và APK đã xác minh là bằng chứng lịch sử Gate 1. [Gate 1 topology](SS-06-gate1-qa-e2e-acceptance-report.md)

## 17. An toàn và toàn vẹn

Audit không khởi động backend, không kết nối production MariaDB, không migration, không gọi Gemini hoặc đổi Billing. Phân quyền giao dịch/Price Memory, null và dedup có bằng chứng theo scope Gate 1/Phase 1–2, chưa suy rộng sang tài khoản thật. Review chặn ghi trước confirm; lỗi ghi giá không hủy giao dịch. Raw OCR có thể tồn tại trong draft local và màn review; đó là dữ liệu nhạy cảm. Không thấy log trực tiếp raw receipt trong các đường OCR/Quick Scan/Review đã rà; chưa có dynamic log audit toàn app trên thiết bị. Backup exclude `smart_snap` và receipt files; yêu cầu redaction cả log exception, ảnh, export và report. Audit chỉ đọc hash, không in khóa. Kiểm tra APK secret Gate 0 là phép quét tĩnh có giới hạn trên APK QA, chưa phải xác nhận release. [Gate 0](SS-06-gap-closure-and-e2e-acceptance-plan.md) · [Gate 1](SS-06-gate1-qa-e2e-acceptance-report.md)

## 18. Thiếu bằng chứng và blocker

1. P0 trước real-camera E2E: có thiết bị QA thật, bind CameraX thành công, kiểm quyền/lifecycle/recovery, EXIF và mapping ROI. Historical Group 7A shutter skip cần thay bằng kết quả device thật.
2. P1 trước chốt chất lượng: khoá quyền sử dụng/manifest Việt Nam, split theo SKU/session và đo OCR/barcode/foreground/variant/retrieval/latency. Chốt model chạy trong UI trước khi so kết quả; custom encoder đang là benchmark, không phải mặc định.
3. P1 vận hành hybrid: fail-closed và fake có thể tiến hành theo gate; Gemini thật sau dl chờ duyệt, Billing hiện không được xác minh mới.
4. P2 độ bền: chưa có backfill học giá sau lỗi file, thiếu ảnh gốc cho media recovery sâu, thiếu peak PSS/nhiệt/pin và log audit device. Giữ giao dịch và wallet độc lập với học giá.

## 19. Roadmap Gate 2 ưu tiên

Ước lượng ngày công kỹ thuật cho mỗi pha sau khi được duyệt, chưa gồm thời gian chờ thiết bị, xin quyền ảnh hoặc gán nhãn ngoài nhóm. Các file là điểm sửa nếu baseline chứng minh có lỗi.

| Pha / mục tiêu | Phụ thuộc, dataset và phạm vi file | Thao tác và test | Tiêu chí ra, rủi ro, effort |
|---|---|---|---|
| A. Camera acquisition | Thiết bị QA, ảnh test EXIF/portrait/glare. CameraScreen, ImagePreprocessor, ReceiptReviewScreen | Unit transform/sampling; instrumentation permission/capture/error/reopen; thiết bị thật double tap, background, rotate, flash và file rollback | Capture hợp lệ/không lưu nhầm khi lỗi; tọa độ khớp, không crash. HAL/EXIF vendor. 2–4 ngày. |
| B. Dataset Việt Nam | Consent/nguồn, kế hoạch 360 + stress. intake_real_images.py, validate_ss04_dataset.py, manifest | Unit schema/dedup, kiểm split; instrumentation hash/asset load; camera thu bộ khởi đầu có ground truth | Khoá manifest và không có leak theo policy cohort; PII/quyền dùng là blocker. 3–6 ngày + thu ảnh. |
| C. OCR + barcode | A/B, 100 receipt clear + 100 mã rõ, stress riêng. QuickScanEngine, ProductScanParser, ReceiptScanParser, eval harness | Unit parser/checksum/ambiguous; instrumentation pixel golden; camera thật OCR/barcode batch và offline | Có accuracy per field/format, mẫu lỗi và metric provisional; ngôn ngữ/ánh sáng lệch. 2–4 ngày. |
| D. Detector V2/ROI | A/B, 40 cảnh đa vật thể/âm. LiteRtProductObjectDetector, SmartProductFocus, Basket card | Unit decode/NMS/aspect; instrumentation overlay/tap; camera cảnh texture, off-center, kệ/negative | Đo P/R/F1, foreground hit, tap chính xác; không đổi model nếu không có lỗi đo được. 2–4 ngày. |
| E. Visual Memory/variant | B/D, near-variant + enrollment/holdout session khác nhau. ProductVisualMemory, ProductMemoryRepository, embedder call sites | Unit cosine/mismatch/version/unknown; instrumentation Top-K; device ghi wrong-match/margin | Tách model, giữ abstain/choice, xác nhận ngưỡng bằng validation. Vector cũ không tương thích. 2–4 ngày. |
| F. Hybrid orchestration | C/E, ảnh QA safe + fixture timeout/quota. HybridRecognitionEngine, SmartResultFusion, HybridCloudAnalysisRepository | Unit routing/edited fields; instrumentation fake/disabled và consent; device airplane/partial, không gọi thật | SCAN 02/03/07/08 theo phạm vi, zero real provider, zero retry tự động. 1–3 ngày. |
| G. Basket/Receipt | A/C/D/E, cảnh multi và hóa đơn VAT. SmartBasketEngine, SmartReceiptEngine, ReceiptReviewScreen, AiConfirmationScreen | Unit parser/provenance; instrumentation edit/confirm; device capture→review→remote/local với QA | SCAN 04/05 snapshot/null/115k đúng, ví một lần; nguy cơ OCR tạo tổng nhầm. 2–4 ngày. |
| H. Real-device E2E | A–G, route QA Gate 1, dataset khoá. SmartSnapGate1QaTest hoặc harness device | Unit smoke đã có, instrumentation idempotency/auth; device SCAN 01–10 theo yêu cầu camera, cold/warm, recover | Trace UI/API/DB/Price Memory theo ID, 0 leak/duplicate/fabricated amount và bundle evidence; không lặp 157/500 suite nếu không ảnh hưởng. 2–4 ngày. |
| I. Price Memory recovery | Cấu trúc Phase 2/Gate 1, fixture disk-full/corrupt, real persisted response; ConfirmedPriceLearning, PendingConfirmationStore, SmartSnapConfirmRepository | Unit durable dedup/tombstone/account; instrumentation kill sau commit, retry local với saved items; device QA kiểm restart/media | Khôi phục đúng observation một lần, hoặc trạng thái lỗi rõ có thể thử lại; zero POST tài chính bổ sung. Không tự backfill giá thiếu provenance. 2–4 ngày. |

Trình tự ưu tiên **A và B trước**, C/D đo rồi E/F, G/H. I có thể làm song song bằng fixture sau khi chủ dự án duyệt policy, tránh chặn đo camera nếu không liên quan.

## 20. Khuyến nghị Go/No-Go

Bước tiếp theo an toàn nhất là **Gate 2A/B — preflight một máy Android QA vật lý và khoá pilot manifest Việt Nam**. Chạy shutter thật với permission/rotate/reopen/ảnh lớn, xác nhận ảnh đi vào review đúng orientation và ROI, rồi đóng gói chạy baseline OCR/barcode/foreground trên mẫu đã được phép sử dụng. Chỉ mở phạm vi sửa mã khi có lỗi tái hiện. Giữ CameraX, ML Kit, model và các luồng Basket, Receipt, transaction, wallet, journal hiện có. Giữ Gemini disabled và dừng tại báo cáo chuẩn bị, chờ chủ dự án phê duyệt.

### Xác minh Git cuối


Sau khi lưu, Git status chỉ thêm `?? docs/reports/SS-06-gate2-preparation-audit.md`. Untracked tăng từ 797 lên 798. Branch/HEAD, diff binary tracked, byte hash của index, staged/unstaged stat và toàn bộ status sau khi loại dòng báo cáo khớp baseline. Danh sách và SHA-256 nội dung của cả 797 file untracked đã có đều khớp. Các file ignored không nằm trong phép so sánh Git này. Không chạy lại test hoặc thay đổi cấu hình trong audit.
