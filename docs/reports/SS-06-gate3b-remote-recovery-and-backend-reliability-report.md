# MoneyLens · SS-06 Gate 3B · Remote Commit Recovery & Backend Reliability

Ngày 13/12/2026 · Asia/Saigon

**PASS trên QA.** AVD phục hồi Price Observation của giao dịch remote #2 sau khi phản hồi 201 thật bị bỏ trước khi Retrofit trả kết quả cho repository và sau khi tiến trình Android được dừng rồi khởi động lại. Lỗi 503 từng thấy trên điện thoại thật vẫn chưa xác định được nguyên nhân vì chưa có HTTP response hoặc server log tương ứng.

## Kiến trúc và API

`GET /api/v1/smart-snap/scan-transaction-commits/{clientUuid}` dùng JWT, đúng một header `Idempotency-Key` và header `Smart-Snap-Request-Fingerprint`. Backend lấy user ID từ JWT, đối chiếu `smart_snap_transaction_links` theo (user ID, client UUID), kiểm tra idempotency key, fingerprint và transaction/snap ID, rồi xác nhận giao dịch còn khả dụng qua truy vấn có điều kiện sở hữu. Kết quả lấy từ snapshot commit bất biến, gồm transaction ID, snap ID, client UUID, fingerprint, nguồn quét, tiêu đề, số tiền và các dòng hàng. GET chạy trong một transaction read-only, dùng bảng hiện có và trả `Cache-Control: no-store`. Contract POST và cách tính fingerprint v1/v2 giữ nguyên.

| HTTP | Ý nghĩa |
|---|---|
| 200 | Đã xác minh commit và giao dịch còn khả dụng. |
| 400 | Sai định dạng định danh. |
| 401/403 | Xác thực hoặc quyền truy cập không hợp lệ. |
| 404 `COMMIT_EVIDENCE_NOT_FOUND` | Tài khoản hiện tại chưa có bằng chứng khớp. Kết quả này không kết luận rằng giao dịch chưa từng commit. |
| 409 `COMMIT_EVIDENCE_MISMATCH` | Tài khoản hiện tại có liên kết UUID nhưng khóa, fingerprint hoặc định danh liên quan không khớp. |
| 410 `COMMITTED_TRANSACTION_UNAVAILABLE` | Có bằng chứng commit nhưng giao dịch đã không còn khả dụng. |
| 500 / 503 | Lỗi hệ thống / không mở hoặc không dùng được tài nguyên lưu trữ. |

Account B nhận cùng mã 404 như một UUID chưa có chứng cứ. Phản hồi lỗi giữ đường dẫn dạng template, không trả lại UUID được hỏi.

Ví dụ request/response QA đã lược bỏ dữ liệu xác thực và rút gọn thân phản hồi:

```http
GET /api/v1/smart-snap/scan-transaction-commits/{qa-client-uuid}
Authorization: [ẩn]
Idempotency-Key: [ẩn]
Smart-Snap-Request-Fingerprint: [ẩn]

HTTP/1.1 200 OK
Cache-Control: no-store
Content-Type: application/json

{"transactionId":2,"sourceType":"RECEIPT_SCAN","amount":23000.00,
 "items":[{"itemName":"Nước cam QA 500ml","unitPrice":23000.00}]}
```

## State machine

Gate 3A giữ bản ghi remote tại `AWAITING_TRANSACTION` khi mất phản hồi. Gate 3B lưu UUID, fingerprint, nguồn và snap ID đã biết trước khi gửi. Khi mở phiên, Android chạy một lượt theo tài khoản. Journal Gate 3A có thể lấy khóa đối soát từ bản ghi xác nhận nguyên gốc nếu vẫn còn; các giao dịch cũ thiếu bằng chứng giá không được backfill.

| Trạng thái trước | Kiểm tra | Kết quả |
|---|---|---|
| `AWAITING_TRANSACTION` | GET 200, khớp UUID, fingerprint, nguồn, snap ID đã biết và mọi dòng đã duyệt | Ghi transaction ID và chuyển `AWAITING_PRICE`. |
| `AWAITING_TRANSACTION` | Thiếu bằng chứng, sai khớp, 404/409/410, offline, timeout, lỗi xác thực hoặc hệ thống | Giữ chờ xác minh. Lỗi kết nối/xác thực dừng lượt request hiện tại. |
| `AWAITING_PRICE` | Ghi Product Memory thành công hoặc khóa quan sát đã được xử lý | `COMPLETE`. |
| `AWAITING_PRICE` | Lỗi ghi Product Memory | Giữ lại để replay. |
| `COMPLETE` | Replay | Không tạo thêm quan sát. Quan sát đã sửa và tombstone vẫn có hiệu lực khi replay từ checkpoint cũ. |

Recovery chỉ gọi GET khi còn đúng phiên. Local dùng phân vùng `local`, remote dùng `user_<id>`, nên transaction ID số trùng nhau không hợp nhất lịch sử. Journal không lưu token. Không có polling định kỳ; nếu lượt phục hồi gặp lỗi tạm thời, app có thể thử lại ở lần mở phiên sau.

## E2E và bằng chứng

AVD MoneyLens QA → adb reverse → Spring Boot QA loopback 8082 → MariaDB Testcontainers 10.4.32, schema `moneylens_qa_aae86a078c93446699b4c2dfea47391a`, cổng DB động 56644. Provider DISABLED. Chỉ dùng tài khoản tổng hợp 101 và 202.

| Mốc | Giao dịch | Ví A | Price Observation của A |
|---|---:|---:|---:|
| Ban đầu | 0 | 500.000 ₫ | 0 |
| POST #1 trả 201, tệp tạm Product Memory bị chặn | 1 | 482.000 ₫ | 0 |
| POST #2 commit, test bỏ phản hồi 201 thật | 2 | 459.000 ₫ | 0 |
| Force-stop, mở lại và replay ba lần | 2 | 459.000 ₫ | 2 |
| Sửa giá quan sát #2 thành 21.000 ₫, xóa quan sát #1, khôi phục checkpoint journal cũ và replay hai lần | 2 | 459.000 ₫ | 1 |

Interceptor QA đọc và đóng phản hồi 201 của #2 rồi ném IOException trước khi Retrofit chuyển kết quả cho Smart Snap. Journal vẫn `AWAITING_TRANSACTION`, không có transaction ID; pending xác nhận ở `OUTCOME_UNKNOWN`. ADB thực hiện force-stop và kiểm tra không còn PID. Endpoint được gọi sau khi instrumentation khởi động tiến trình mới, PID **23483 → 23624**. Các lệnh recovery chỉ có GET. Chi tiết giao dịch #2 vẫn ghi 23.000 ₫ sau khi Price Observation được sửa thành 21.000 ₫.

GET phía A trả 200, B tra cùng UUID trả 404, UUID chưa có commit trả 404 và fingerprint sai trả 409. Test backend xác minh 410 sau soft-delete. Category API trả 200 với danh mục chi tiêu tổng hợp ID 11, dùng thành công cho cả hai giao dịch.

Đọc SQL trực tiếp trong container sau replay xác nhận hai giao dịch `RECEIPT_SCAN` của user 101, ID 1 giá 18.000,00 ₫ và ID 2 giá 23.000,00 ₫. Có đúng hai link, hai idempotency record, hai wallet assignment và hai transaction item. GET danh sách trước/sau replay giống nhau.

## Chẩn đoán 503

| Điều kiện QA | Bằng chứng | Hành vi |
|---|---|---|
| Flag xác nhận tắt trên QA 8082 | POST trả 503 `SMART_SNAP_SCAN_TX_DISABLED` thật, ví 500.000 ₫ | Android thông báo tính năng tạm tắt và giữ draft. Sau khi bật lại trên QA, đọc được cùng draft, ví vẫn 500.000 ₫, không tự gửi POST. |
| Schema đối soát thiếu trong fixture MariaDB cô lập | GET trả 500 `SCAN_TRANSACTION_INTERNAL_ERROR`. Khi flag tắt, POST trả 503 theo flag dù bảng đối soát vắng mặt. | Thiếu schema không được diễn giải là 404 hay chưa từng commit. Runner 8082 kiểm tra schema trước khi sẵn sàng. |
| Tiêm lỗi kết nối tại DataSource QA | HTTP 503 `SCAN_TRANSACTION_STORAGE_UNAVAILABLE` trên GET thật | Android giữ journal. POST nhận mã này hiển thị lỗi lưu trữ, giữ draft và định danh đối soát. |
| Backend đã dừng / phản hồi bị mất | Sau shutdown không có listener 8082, phép nối hết thời gian. Ca #2 cho Android IOException dù backend đã trả 201. | Lỗi kết nối không có HTTP status; giữ trạng thái chưa xác định. |
| 503 không có mã dịch vụ đã xác minh | Nhánh Android theo status 503 và mã lỗi không nhận dạng | Báo dịch vụ tạm không khả dụng, giữ mã đối soát và không yêu cầu sửa dữ liệu. |

## Tệp thay đổi và kiểm thử

- Backend · `SmartSnapScanTransactionController.java`, `SmartSnapScanTransactionService.java`, `SmartSnapScanTransactionExceptionHandler.java`.
- Android · `ApiClient.kt`, `SmartSnapScanApi.kt`, `SmartSnapConfirmDtos.kt`, `PriceLearningJournal.kt`, `PendingConfirmationStore.kt`, `SmartSnapConfirmRepository.kt`, `MoneyLensNavHost.kt`.
- QA · `QaFinanceServerRunner.java`, `SmartSnapScanTransactionMariaDbIntegrationTest.java`, `SmartSnapGate1QaTest.kt`.

Backend **17/17** qua, gồm 7 integration với MariaDB thật. Android JVM **28/28** qua. AVD **4/4** ca Gate 3B qua, gồm flag tắt, đọc draft sau khi bật lại, commit/mất response và recovery sau force-stop. Cuối ca đã dừng hai phiên backend QA, xác nhận 0 listener cổng 8082, không còn container Testcontainers đang chạy và gỡ adb reverse 8082.

Git status trước/sau đều 275 dòng theo `git status --short`. Một số tệp Gate 3B nằm trong các thư mục đã untracked từ trước nên được Git gộp thành một dòng. Trạng thái sau gồm 64 modified, 2 added, 13 added/modified và 196 untracked; không thay đổi Git index hay lịch sử.

Giới hạn nghiệm thu là QA. Chưa có bằng chứng để quy lỗi 503 lịch sử của điện thoại thật cho flag, schema hoặc hạ tầng. Không có thay đổi schema, rollout production hoặc chạy Gemini/Billing.
