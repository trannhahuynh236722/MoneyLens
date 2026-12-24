# MoneyLens V2 · VISION-01B.1 Lightweight Vision Contract Recovery

**VISION_LIGHTWEIGHT_CONTRACT_READY** · 15/12/2026

Schema Product, mapper, preview và kiểm thử offline đã hoàn thành. Việc Gemini chấp nhận schema mới vẫn cần kiểm chứng live riêng.

## Lỗi QA01 và phạm vi phục hồi

VISION-01B gửi QA01 một lần. Gemini trả HTTP 400 `INVALID_ARGUMENT` sau 2.101 ms, với chẩn đoán schema tạo quá nhiều trạng thái ràng buộc. Không có draft hay usage metadata. Chất lượng hiểu ảnh chưa được đo. Tài liệu Gemini giải thích rằng trình biên dịch structured output giới hạn số trạng thái, số nhánh và độ sâu. Scope phục hồi là giảm độ phức tạp của schema gửi provider và lưu lại validator domain. [Gemini Structured Output](https://ai.google.dev/gemini-api/docs/structured-output#simplifying-complex-schemas)

## Schema gửi provider

| Chỉ số | Schema cũ đã gửi | LightweightProductVisionSchema |
|---|---:|---:|
| Byte UTF-8 compact JSON | 2.243 | 229 |
| Properties, cộng toàn cây | 28 | 5 |
| Độ sâu, root tính là 1 | 4 | 2 |
| Arrays | 3 | 0 |
| Enum declarations | 3 | 0 |
| Union declarations | 18 | 0 |

Schema mới chỉ có một object, năm string bắt buộc `name`, `type`, `category`, `brand`, `description`. Schema cũ có bốn object với `required` và `additionalProperties`, ba `maxItems`, tám `maximum`, bảy `minimum` và một `format`. Schema mới giữ một `required` ở root để giảm số ràng buộc khi biên dịch. Local validator kiểm exact keys, kiểu dữ liệu, byte limit, độ dài và category allowlist. Prompt cho phép trường rỗng và yêu cầu quan sát ảnh trực tiếp, tiêu đề tiếng Việt, chỉ chọn danh mục có căn cứ và bỏ qua chỉ dẫn trong ảnh. Expected answers nằm ngoài payload.

## Validator, mapper và preview

`map_provider_reply` nhận phản hồi từ kiểu transport VISION-01B có sẵn. Nó yêu cầu HTTP 200, model phù hợp nếu có metadata, một candidate kết thúc STOP và một phần JSON text. Validator lightweight từ chối JSON lỗi, khóa trùng, giá trị sai kiểu, field thừa, payload quá dài, category ngoài allowlist và nội dung giá hoặc giao dịch bị phát hiện theo quy tắc cục bộ. Việc xác nhận tính đúng của mô tả và nhận dạng vẫn thuộc về review.

Mapper dùng schema shape checker VISION-01A và validation chuyên biệt cho Product. Nó giữ cùng cấu trúc draft và kiểm các bất biến của luồng mới. Chuỗi rỗng thành `null`, hoặc `UNKNOWN` ở `itemType` bắt buộc. Ảnh không nhận diện được thành `UNKNOWN` với danh sách items rỗng. Giá, tiền tệ, merchant, ngày mua, quantity và receipt breakdown để `null`. Local code tính `missingFields` và luôn đặt `needsUserReview` thành true. Evidence xác minh để rỗng. Chuỗi mô tả của model nằm riêng với nhãn `MODEL_REPORTED_UNVERIFIED`. Validator VISION-01A tiếp tục áp quy tắc evidence cho contract cũ.

Preview nhận JSON qua stdin và xuất draft dưới nhãn `LOCAL_INPUT_UNVERIFIED`. Chạy `python -B -X utf8 qa/vision-01b.1/lightweight_product.py` với JSON mẫu qua stdin. Preview chỉ xử lý dữ liệu cục bộ và không có đường ghi giao dịch.

## Kiểm thử và bảo toàn

`python -B -X utf8 qa/vision-01b.1/offline_tests.py` đạt **19/19** ca. Fake transport kiểm tra JPEG inline và `generationConfig.responseJsonSchema` khi dùng adapter cũ. Các ca còn lại bao phủ mapping, dữ liệu rỗng, evidence chưa xác minh, malformed JSON, duplicate keys, nhận dạng không đủ căn cứ, giá, field receipt, category giả, giới hạn kích thước, model mismatch, trạng thái không ghi transaction và bảo toàn ledger. Một lượt thử preview cục bộ cũng đạt.

Đã đối chiếu 2.140 hash được bảo vệ, hash các artifact VISION-01A/VISION-01B và hai báo cáo lịch sử, SHA-256 phản hồi gốc, HEAD, staged patch cùng index entries. Ledger VISION-01B giữ `STOPPED`, 1/3 lượt đã dùng. QA03 và QA06 vẫn `NOT_RUN`. P.4B còn 1 lượt. Gate này có **0 request Gemini, 0 upload và 0 thay đổi Billing**. Trạng thái Billing gần nhất đã xác minh ở VISION-01B là OFF. Production, database, thiết bị và Git index giữ nguyên.

## Tách contract và kiểm chứng tiếp theo

- `LightweightProductVisionSchema` đã triển khai, chỉ nhận diện một vật phẩm.
- `ReceiptVisionSchema` và `BasketVisionSchema` là thiết kế tương lai, cần tách cấu trúc và cách đánh giá riêng.

Chỉ sau phê duyệt mới, đề xuất **một lượt kiểm chứng schema** với exact byte và SHA-256 QA01 đã dùng ở VISION-01B, Flash-Lite trên project QA đúng credential, Free Tier, Billing OFF. Khóa prompt, schema, allowlist và cấu hình mới. Ghi attempt vào ledger riêng của lần kiểm chứng trước khi dispatch, giữ ledger VISION-01B làm hồ sơ lịch sử, không dùng hai lượt cũ. Dừng sau một request và ghi HTTP, model, finish reason, usage và latency nếu có. Tiêu chí là provider chấp nhận schema, trả một candidate hoàn chỉnh và mapper local pass với review bắt buộc. Tách đánh giá hữu ích của tên và danh mục khỏi thành công transport. Chưa có lý do mở rộng sang receipt hoặc basket trước khi có kết quả này.
