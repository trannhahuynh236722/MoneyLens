# MoneyLens · SS-06 Gate 3A · Durable Price Memory Recovery

Ngày 13/12/2026 · Asia/Saigon

**CONDITIONAL PASS.** Recovery xử lý Price Observation hợp lệ khi có bằng chứng commit bền vững. Remote mất toàn bộ phản hồi vẫn chờ xác minh vì API đọc hiện có thiếu khóa đối soát.

## Nguyên nhân

Gate 1 chặn tệp tạm của Product Memory sau khi server đã commit. Giao dịch và ví được giữ, số dư QA ở ca lỗi giảm đúng một lần từ 320.000 ₫ xuống 310.000 ₫, nhưng số quan sát không tăng. Luồng cũ chỉ ghi log lỗi ghi giá theo dòng. Luồng sản phẩm đơn ghi giá từ màn hình xác nhận sau khi repository đã trả kết quả. Cả hai đều thiếu nơi giữ bằng chứng giá qua lần khởi động lại.

Local lưu giao dịch rồi gán ví, với rollback hiện có nếu gán ví thất bại. Remote nhận kết quả commit từ POST xác nhận, sau đó xử lý media và dọn Snap Inbox. Lưu ảnh và lưu lịch sử giá có kết quả riêng.

## Thiết kế và state machine

Journal nằm tại `noBackupFilesDir/price_learning_v1`, chia thư mục theo hash của `accountKey` và chia tệp theo lần gửi. Bản ghi chứa các dòng giá đã duyệt, provenance, định danh đối soát và dữ liệu tối thiểu để học giá. Tệp được fsync rồi thay thế nguyên tử. Journal không chứa ảnh, token, nội dung OCR thô hay ghi chú giao dịch. Khi kết thúc, journal bỏ dữ liệu giá, ngày mua, tên cửa hàng và ví khỏi bản ghi trạng thái.

| Trạng thái | Điều kiện |
|---|---|
| `AWAITING_TRANSACTION` | Bằng chứng giá đã ghi trước thao tác lưu. Local cần cùng transaction ID, idempotency key và ví đã gán. Remote cần phản hồi xác nhận hợp lệ mang transaction ID. |
| `AWAITING_PRICE` | Bằng chứng commit và giá khớp dữ liệu giao dịch đã được ghi. Lỗi ghi Product Memory giữ bản ghi và mã `PRICE_WRITE_FAILED` để replay. |
| `COMPLETE` | Đã ghi quan sát hoặc tìm thấy khóa giao dịch/dòng đã được xử lý, kể cả quan sát đã sửa hoặc đã xóa. |
| `UNRECOVERABLE` | Bằng chứng không khớp dữ liệu đã lưu hoặc Product Memory từ chối bằng chứng. Nếu một số dòng hợp lệ, các dòng đó vẫn được học và journal giữ mã sai khác. |

Khóa idempotent của Product Memory là `(accountKey, transactionId, transactionItemId)`, với `transactionItemId` là `line_index` cho giao dịch có dòng hàng và `null` theo quy ước hiện có cho sản phẩm đơn. Kiểm tra khóa và ghi quan sát dùng cùng mutex. Xóa quan sát giữ tombstone; xóa cả mục ghi các khóa giao dịch đã xóa vào bản ghi đã lược bỏ dữ liệu sản phẩm, cùng lần thay tệp. Replay giữ giá đã sửa và giữ hồ sơ sản phẩm hiện có khi bổ sung một quan sát bị thiếu.

Recovery chạy khi app mở và khi phiên đăng nhập thay đổi. Luồng local đối chiếu kho giao dịch và ví đã tải. Luồng remote xử lý journal của phiên hiện tại. Recovery chỉ ghi journal và Product Memory. Tệp journal hỏng được giữ nguyên và các bản ghi khác vẫn được xử lý. Nếu không ghi được journal cho dữ liệu cần học giá trước khi lưu, thao tác xác nhận dừng ở bước chuẩn bị.

Năm nguồn giá hiện có giữ nguyên. Chỉ nhận giá quan sát từ hóa đơn/nhãn hoặc giá người dùng nhập/xác nhận với provenance hợp lệ và danh tính đã được duyệt hoặc có bằng chứng xác định. Giá null, giá tham khảo, lịch sử dùng làm gợi ý và dữ liệu giao dịch cũ thiếu provenance không được học lại.

## Bằng chứng kiểm thử

| Ca | Giao dịch | Số dư ví | Price Observation |
|---|---:|---:|---:|
| Local · AVD, lưu khi tệp tạm Product Memory bị chặn | 0 → 1 | 500.000 ₫ → 475.000 ₫ | 0 → 0 |
| Local · AVD, mở lại kho từ SharedPreferences và replay hai lần | 1 → 1 | 475.000 ₫ → 475.000 ₫ | 0 → 1 |
| Remote · JVM, phản hồi commit hợp lệ, lỗi ghi giá, mở lại journal | Không thêm POST khi replay | Test này không đo ví backend | 0 → 1; replay tiếp giữ 1 |
| Remote · JVM, mất phản hồi sau commit mô phỏng | 0 → 1; giữ 1 sau replay | 500.000 ₫ → 482.000 ₫; giữ 482.000 ₫ sau replay | 0 → 0; chờ xác minh |

Bộ JVM targeted đạt **28/28**, gồm 9 Receipt Save, 4 Advanced Price Memory, 5 Price Learning Journal và 10 Smart Snap Confirm. JVM cũng kiểm tra restart sau khi quan sát đã ghi nhưng journal chưa hoàn thành, không trùng khi replay, giữ giá đã sửa, giữ trạng thái xóa ở mức observation và mục sản phẩm, bỏ qua giá null/tham khảo và giao dịch chưa xác minh, cách ly tài khoản và xử lý journal hỏng hoặc không ghi được.

AVD chạy lớp `ReceiptSaveRepositoryIntegrationTest` trên `MoneyLens_QA_Device` với APK QA trỏ về loopback 8082. Hai test đạt. Ca recovery mở lại các store và repository trên AVD trong cùng tiến trình. Ca remote dùng fake API, nên các số ví của ca mất phản hồi là số mô phỏng. Gate này không chạy lại HTTP thật hoặc MariaDB và không dùng kết quả Gate 1 làm kết quả kiểm thử của mã mới.

## Giới hạn

- Nếu POST đã commit nhưng app mất phản hồi trước khi ghi bằng chứng commit, journal vẫn ở `AWAITING_TRANSACTION`. Backend có liên kết nội bộ theo `(userId, clientUuid)`, nhưng GET danh sách/chi tiết hiện tại không trả định danh tương quan và không có GET tra cứu xác nhận theo UUID. Cần bổ sung một contract đọc có kiểm tra quyền sở hữu để giải quyết trường hợp này. Gate 3A dừng phần đó theo ràng buộc. Recovery không gửi lại POST hoặc ghép theo tiêu đề, số tiền và ngày.
- Các ca Gate 1 đã mất bằng chứng trước khi có journal không được backfill.
- Journal cục bộ không chuyển giữa thiết bị. Các bản ghi chưa thể xác minh được giữ để tránh suy đoán commit.

## Tệp thay đổi

- Journal và lọc bằng chứng · `PriceLearningJournal.kt`, `ConfirmedPriceLearning.kt`.
- Commit, startup và lịch sử · `ReceiptSaveRepository.kt`, `SmartSnapConfirmRepository.kt`, `MoneyLensNavHost.kt`, `AiConfirmationScreen.kt`, `ProductMemoryRepository.kt`.
- Test · `PriceLearningJournalTest.kt`, `SmartSnapConfirmRepositoryTest.kt`, `AdvancedPriceMemoryTest.kt`, `ReceiptSaveRepositoryTest.kt`, `ReceiptSaveRepositoryIntegrationTest.kt`.
- Báo cáo · `docs/reports/SS-06-gate3a-price-memory-recovery-report.md`.

## Git status

Trước công việc, `git status --short` cho thấy worktree có nhiều thay đổi staged, unstaged và untracked, gồm cả `docs/` và các thư mục Smart Snap. Kiểm đếm ghi nhận 274 mục lúc bắt đầu và 275 mục sau thay đổi. Báo cáo mới hiện dưới `docs/`; các tệp mới trong những thư mục Smart Snap đã untracked có thể được Git gộp trong đầu ra ngắn. Các thay đổi đã theo dõi của gate nằm trong repository lưu receipt, màn hình xác nhận, NavHost và hai lớp kiểm thử receipt. `git diff --check` trên các đường dẫn đã theo dõi của gate đạt. Không thực hiện thao tác Git làm thay đổi index hoặc lịch sử.

