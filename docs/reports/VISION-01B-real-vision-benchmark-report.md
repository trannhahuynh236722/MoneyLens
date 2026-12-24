# MoneyLens V2 · VISION-01B Real Vision AI Benchmark

**VISION_BLOCKED_QUOTA_OR_BILLING** · 15/12/2026

Batch chưa dispatch vì chưa xác minh dung lượng quota hiện hành của `moneylens-smartsnap`. Project có Billing OFF và cấu hình Free Tier cho Flash-Lite. Đã xác nhận credential DPAPI thuộc đúng project bằng Cloud API Keys lookup. Phê duyệt có điều kiện của owner cho tối đa 3 lượt vẫn còn nguyên.

## Preflight

| Kiểm tra | Kết quả |
|---|---|
| Quyền và privacy | QA01, QA03, QA06 là artwork QA gốc của MoneyLens và nằm trong phê duyệt theo hash. Rà ảnh trực quan và metadata chỉ thấy nhãn giả lập cùng thông tin JFIF kỹ thuật. |
| Byte integrity | 3/3 đúng SHA-256, JPEG giải mã đầy đủ, 640 × 560. Kích thước lần lượt 28.213, 26.278 và 27.756 byte. Không chỉnh sửa ảnh. |
| Model | Tài liệu xác nhận `gemini-3.5-flash-lite` hỗ trợ image input và structured output. Service Usage có bucket Free Tier của model trên project. Inference khả dụng tại thời điểm chạy còn phụ thuộc quota. [Model](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite) · [Image understanding](https://ai.google.dev/gemini-api/docs/image-understanding) |
| Credential và Billing | Secret DPAPI giải mã cục bộ và lookup key khớp project. Hai lần đọc Cloud Billing đều OFF. |
| Quota hiện hành | Mức cấu hình 15 RPM, 250.000 input TPM, 500 RPD. Các lượt đọc Cloud Monitoring trong ngày quota Pacific không trả series cho allocation usage, quota rate hoặc API request count. Chưa xác minh được số lượt còn lại hoặc quota tức thời. AI Studio không mở được do launcher lỗi `0x80070002`. [Rate limits](https://ai.google.dev/gemini-api/docs/rate-limits) |

## Adapter và kiểm thử

Adapter Python chỉ nằm trong `qa/vision-01b`. Request sử dụng JPEG inline, prompt chung, tám ID category tổng hợp và schema structured JSON. Expected answers nằm trong rubric chấm điểm riêng và không được gửi. Model cố định, không tools, mỗi request một ảnh và một candidate. Cấu hình thinking minimal và low media resolution. Adapter giữ các tính chất chung của schema và bỏ `minLength`, `maxLength`, `pattern`, `exclusiveMinimum` trong schema gửi Gemini. Validator VISION-01A vẫn áp toàn bộ ràng buộc cục bộ và kiểm category, dữ liệu receipt, trường thiếu, evidence và giá. [Structured output](https://ai.google.dev/gemini-api/docs/structured-output) · [Thinking](https://ai.google.dev/gemini-api/docs/thinking) · [Media resolution](https://aistudio.google.com/docs/media-resolution)

Ước tính **2.357 input token mỗi ảnh**, gồm 280 media token theo tài liệu và dự phòng cho phần text, schema và framing. Đây là heuristic offline. `maxOutputTokens` đặt ở 1.200. Dự toán giới hạn input 2.500/ảnh và output tính phí 1.200/ảnh. Runner đối chiếu usage thực tế và dừng khi vượt mục tiêu hoặc không đủ dữ liệu kiểm budget. Giới hạn từng ảnh suy ra giới hạn toàn batch 7.500 input và 3.600 output tính phí với tối đa ba lượt.

- VISION-01A regression đạt 4 draft MOCK hợp lệ và từ chối 13 payload không hợp lệ.
- Adapter đạt 22/22 ca fake transport. Kiểm tra exact JPEG bytes, category ngoài allowlist, privacy, khóa quota, invalid JSON/evidence/price, timeout, HTTP 429/503, không retry, ledger và tránh lộ secret.
- Dry-run xác minh 3 ảnh, 0 call. Fingerprint khóa ghi thứ tự, SHA-256, rubric, prompt, schema, allowlist, cấu hình, test và bằng chứng preflight. Khóa hiện ở `BLOCKED_PREFLIGHT`.
- Runner dự kiến dùng một claim độc quyền ngoài repo và ghi atomic ledger trước mỗi POST. Attempt không chắc chắn tiêu thụ budget. Live path cần `--execute`, preflight PASS, quota proof còn hạn, lock hoàn tất và thư mục QA riêng đã được cấp quyền. Thư mục private chưa được dùng vì batch chưa chạy.

## Kết quả nhận diện thực tế

| Ảnh | Kỳ vọng | Tiêu đề AI | Loại AI | Danh mục AI | Giá | JSON | Latency |
|---|---|---|---|---|---|---|---|
| QA01 | Trà sen | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN |
| QA03 | Nước mơ | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN |
| QA06 | Bánh gạo | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN |

Mọi chỉ số nhận diện, hữu ích của tiêu đề, category, trường thiếu, giá bịa và nhận dạng thiếu căn cứ đều chưa đo. Chưa có draft thật để đánh giá mức hữu ích, trường người dùng còn phải nhập hoặc thao tác UI. Preview CLI chỉ hiển thị đường dẫn và trạng thái cho từng ảnh. Khi có actual draft, preview đọc trực tiếp các field đã lưu. Batch nếu chạy vẫn chỉ hỗ trợ kết luận về đường nhận diện ảnh nhãn tổng hợp và tính khả thi ban đầu. Chất lượng camera thực tế, receipt, Smart Basket, xử lý offline và UX Android nằm ngoài dữ liệu batch này.

## Chi phí và an toàn

0/3 attempt, 0 response, 0 upload, 0 lỗi quota từ inference. Usage và latency `NOT_RUN`. Paid-equivalent dựa trên usage thực tế chưa có. Giá chuẩn công khai Flash-Lite là USD 0,30 input và USD 2,50 output mỗi triệu token. Mốc dự toán toàn batch là USD 0,01125 theo ngân sách 7.500 input và 3.600 output. [Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing) · [Gemini API Terms](https://ai.google.dev/gemini-api/terms)

Không có thao tác database, ghi transaction hoặc Product Memory, build/cài APK, ADB hay thiết bị. V1/V2/P3, platform production, các bộ dữ liệu lịch sử trong phạm vi audit và ledger P.4B đều được kiểm hash đối chiếu. HEAD, staged patch và index entries khớp với baseline. Kết quả nằm ở `qa/vision-01b/safety-audit.json` và `git-state-before-after.txt`.

## Điều kiện mở lại

Cần bằng chứng quota cho `moneylens-smartsnap` và `gemini-3.5-flash-lite` trong ngày quota Pacific hiện tại, còn ít nhất **3 RPD**, **1 RPM** và **2.500 input TPM** theo lịch tuần tự. Ưu tiên bảng AI Studio hoặc nguồn quản trị có mức dùng và giới hạn cùng cửa sổ. Sau khi có bằng chứng, kiểm tra lại Billing, credential và giới hạn hiện hành, khóa evidence trước dispatch. Không phát sinh thêm yêu cầu phê duyệt benchmark nếu vẫn đúng điều kiện và phạm vi owner đã duyệt. Chưa có căn cứ để chuyển VISION-02.

## Resume ngày 15/12/2026

Owner cung cấp ba ảnh AI Studio của MoneyLens-SmartSnap. Bản sao báo cáo đã bỏ sidebar chứa thông tin tài khoản. Dấu thời gian clipboard xác nhận ảnh được chuyển trong phiên resume, không xác nhận thời điểm backend dashboard cập nhật dữ liệu. [Rate Limit đã che thông tin](../../qa/vision-01b/owner-quota-evidence/rate-limit-redacted.png) · [Usage đã che thông tin](../../qa/vision-01b/owner-quota-evidence/usage-redacted.png) · [Usage theo model](../../qa/vision-01b/owner-quota-evidence/usage-by-model-redacted.png)

Free Tier, 28 ngày, tất cả API key theo bộ lọc hiển thị. Tổng 34 request, 38.387 input token, 5.035 output token và 3 lỗi 503 lịch sử. Hàng Flash-Lite ghi đỉnh 5/15 RPM, 8.050/250.000 TPM và 19/500 RPD. Nếu tổng 28 ngày bao phủ đầy đủ đến lúc gửi, tính cả batch là tối đa 37 request trong ngày và 40.887 input token trong một phút có một lượt benchmark. Hai phép tính là cận trên có điều kiện của dữ liệu hiển thị. Đỉnh RPM chỉ mô tả cửa sổ báo cáo. [Gemini rate limits](https://aistudio.google.com/docs/rate-limits)

Banner báo đã chạm giới hạn nhưng không chỉ rõ model, loại giới hạn hoặc thời điểm. Gemini 3.8 Flash có đỉnh 5/5 RPM trong bảng. Dữ liệu này chưa đủ để quy banner cho Gemini 3.8 Flash hoặc loại Flash-Lite khỏi phạm vi cảnh báo. Kiểm tra quản trị hiện hành xác nhận lại Billing OFF, credential đúng project và các giới hạn cấu hình 15 RPM, 250.000 input TPM, 500 RPD. Cloud Monitoring trả 0 chuỗi cho quota Free Tier ngày Pacific hiện tại nên không giải quyết được phạm vi cảnh báo.

Kết luận resume vẫn VISION_BLOCKED_QUOTA_OR_BILLING. Điều kiện còn thiếu là xác nhận Flash-Lite đang có quota khả dụng dù dashboard hiện cảnh báo. M4 chưa chạy, cả ba ảnh NOT_RUN, 0/3 attempts. Fingerprint lock khớp, không chạy lại suite M2/M3. Kiểm tra cuối đối chiếu 2.140 hash được bảo vệ, HEAD, staged patch và index. [Bằng chứng preflight resume](../../qa/vision-01b/resume-preflight.json)

## Kết quả controlled first request · 15/12/2026

**Trạng thái cuối VISION_REAL_BENCHMARK_FAILED.** Phê duyệt bổ sung đã cho phép dispatch với quota tức thời chưa xác minh. Billing OFF, Free Tier, credential, ảnh, lock, thư mục ACL riêng, 2.140 hash và Git index đều đạt preflight. Kiểm thử bổ sung offline đạt 14/14. M1, M2 và M3 hoàn thành. M4 thất bại ở request đầu. M5 hoàn tất hồ sơ vận hành, phần đánh giá sản phẩm chưa có draft để chấm.

| Ảnh | Trạng thái provider | Draft và JSON | Latency | Input/output/thinking |
|---|---|---|---|---|
| QA01, trà sen | HTTP 400 INVALID_ARGUMENT | Không có draft, validator NOT_RUN | 2.101 ms | UNKNOWN |
| QA03, nước mơ | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN |
| QA06, bánh gạo | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN |

QA01 được gửi lúc 16:10:05 giờ Việt Nam. Gemini từ chối schema vì bộ ràng buộc tạo quá nhiều trạng thái. Đây là lỗi chấp nhận request của provider. Các ca offline xác minh guard và validator nhưng chưa bắt được giới hạn biên dịch schema phía Gemini. Phản hồi lỗi gốc nằm trong thư mục QA riêng, đã kiểm SHA-256. Chỉ thông tin đã lọc xuất hiện trong repo. [Gemini Structured Output](https://aistudio.google.com/docs/structured-output#simplifying-complex-schemas)

1/3 lượt đã dùng, một HTTP response, 0/1 draft hợp lệ trên lượt đã thử, 0 mẫu có thể chấm nhận diện và hai mẫu chưa chạy. Chưa có bằng chứng Gemini đã phân tích ảnh. Tiêu đề, vật phẩm, danh mục, brand, giá và trường người dùng cần nhập chưa có kết quả. Không thể chấm giá bịa hoặc tính hữu ích từ phản hồi lỗi. Provider không trả usageMetadata, chi phí tương đương Paid theo usage thực tế chưa xác định. Billing OFF sau chạy, quota tức thời vẫn UNKNOWN. Không gửi lại QA01, không gửi QA03/QA06. HEAD, Git index, production và ledger P.4B đã được đối chiếu.

Chưa có căn cứ đề xuất VISION-02. Nếu owner duyệt một lượt thử riêng sau này, hướng sửa là đơn giản hóa schema gửi Gemini và giữ validator nội bộ đầy đủ. Run này giữ nguyên schema đã khóa và ledger dừng.
