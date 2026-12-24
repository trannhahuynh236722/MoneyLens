# MoneyLens V2 · Gemini Response Envelope Compatibility

**VISION_PRODUCT_FEASIBILITY_VERIFIED_OFFLINE_REPLAY** · 15/12/2026

Phản hồi thật đã lưu của QA01 đi qua toàn bộ envelope validator, lightweight JSON validator, category allowlist và domain mapper sau bản sửa. Lượt live gốc vẫn `VISION_LIGHTWEIGHT_LIVE_PARTIAL`. Kết quả này là replay offline trên một phản hồi thật đã lưu.

## Phạm vi bản sửa

`lightweight_product.py` vẫn yêu cầu một candidate hoàn chỉnh và đúng một final text part. Part có thể kèm `thoughtSignature` dạng chuỗi opaque hợp lệ, bị giới hạn bởi kích thước envelope. Chỉ nội dung `text` được đưa vào JSON validator. Signature không được giải mã, sửa, ghi log hay đưa vào draft hoặc preview. Field ngoài danh sách cho phép, thought-only, function call, part thừa, text sai kiểu và candidate chưa hoàn tất vẫn bị từ chối. Domain validator tiếp tục kiểm exact fields, JSON keys trùng, category hợp lệ và các trường giá hoặc giao dịch. [Gemini thought signatures](https://ai.google.dev/gemini-api/docs/thought-signatures) · [Gemini Part API reference](https://aistudio.google.com/api-reference/caching)

Prompt, model, provider schema, category allowlist, generation config, nhận diện và production giữ nguyên. Historical lock giữ fingerprint trước bản sửa của QA adapter để thể hiện đúng cấu hình lần live. Báo cáo safety ghi cả hash trước và sau của đúng tệp QA đã sửa.

## Replay nguyên byte

- Đối chiếu SHA-256 `12c225074ba5be0793a25e8c0a1b7ec438f52fcfe3f272c9b26c4503f737fd7f` trước khi chuyển nguyên response bytes vào `map_provider_reply`.
- Envelope, JSON, lightweight, category và domain mapping cùng đạt. Không bóc riêng text để bỏ qua validator. Preview sinh từ kết quả mapper.
- Draft đề xuất **Trà sen ít đường**, loại **Đồ uống**, category `qa-drinks`. Brand và tổng tiền đều `null`, review bắt buộc, evidence xác minh rỗng. Mô tả vẫn là `MODEL_REPORTED_UNVERIFIED`.
- Phản hồi lịch sử có HTTP 200, Flash-Lite, finish reason STOP, 1.746 ms, 445 input token, 74 candidate token và 519 total token. Thinking không được báo riêng. Replay không tạo usage live mới.

[Replay đã lọc](../../qa/vision-01b.1/envelope-replay-result.json) · [Expense draft preview](../../qa/vision-01b.1/envelope-expense-draft-preview.json)

## Hồi quy và an toàn

**63/63** kiểm thử offline đạt. Gồm 15 test envelope mới, 19 test contract recovery, 7 test wrapper live và 22 test safety adapter cũ. Self-test VISION-01A đạt thêm 4 draft MOCK hợp lệ và 13 payload bị từ chối. Trường hợp exact QA01 là một trong 15 test envelope. Hai kiểm tra smoke M1 chạy riêng.

Đã đối chiếu 2.140 protected hashes, raw response của cả hai lần live, Git HEAD, staged patch và index. Ledger VISION-01B giữ `STOPPED` 1/3. Ledger live VISION-01B.1 giữ `STOPPED` 1/1. P.4B còn một lượt. Gate này phát sinh 0 request, 0 upload, 0 retry và 0 thay đổi Billing. Không có thao tác production, database, ghi giao dịch, Product Memory, APK, ADB hoặc thiết bị. [Kết quả hồi quy](../../qa/vision-01b.1/envelope-regression-results.json) · [Safety audit](../../qa/vision-01b.1/envelope-safety-audit.json)

## Đề xuất VISION-02 · Convenience First

Draft hiện ghi bốn trường thiếu theo contract. Điều này chưa xác định trường nào giao diện phải hỏi khi người dùng muốn lưu.

- Mặc định ngày ghi nhận theo ngày hiện tại của người dùng. Ngày mua do AI nhận diện là trường riêng và để trống khi ảnh không cung cấp.
- Lấy tiền tệ từ cấu hình người dùng. Cho sửa khi cần.
- Để merchant tùy chọn cho ảnh vật phẩm nếu quy tắc nghiệp vụ cho phép.
- Điền sẵn tên và danh mục đề xuất. Cho phép người dùng sửa cả hai.
- Khi các giá trị mặc định đã đủ, chỉ yêu cầu nhập số tiền chưa biết rồi review và xác nhận lưu.

Đây là đề xuất UX. Một ảnh QA không đủ để kết luận độ chính xác tổng quát hay thời gian thao tác Android. VISION-02 chưa được triển khai.
