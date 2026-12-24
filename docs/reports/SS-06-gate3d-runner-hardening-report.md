# MoneyLens · SS-06 Gate 3D.1 · Runner hardening và xác minh dự án

Ngày 13/12/2026 · Asia/Saigon

**Runner đạt kiểm thử mock. External benchmark vẫn BLOCKED.** Đã xác minh key DPAPI thuộc dự án `moneylens-smartsnap`, Billing tắt và hạn mức Free Tier theo model là **15 RPM, 250.000 input TPM, 500 RPD**. Chưa xác minh được số lượt còn lại trong ngày và chưa có phê duyệt từng crop cùng trần request. **0 lệnh `generateContent`, 0 ảnh gửi Google.**

## Runner trước và sau

Runner Gate 3C cho phép tối đa 8 ảnh, lặp theo danh sách hash và từng ghi qua đường dẫn Real16 sau khi hậu kiểm SQL. Entry Gate 3D hiện dùng hợp đồng `SS-06-GATE-3D`, manifest SHA-256 cố định và đúng model `gemini-3.5-flash-lite` với thinking `minimal`. Hợp đồng kiểm tra danh sách hash không trùng, tối đa 6 crop và trần request từ 1 đến 6. Hash của bằng chứng Smart Router phải khớp phê duyệt. Thiếu quyết định hợp lệ hoặc sai hash chặn entry trước khi gửi.

Runner gọi Smart Snap Hybrid Gateway và nhà cung cấp hiện có. Quyết định local đủ bằng chứng xuất `CLOUD_NOT_NEEDED`; các quyết định bị chặn xuất `CLOUD_NOT_ELIGIBLE`. Chỉ trạng thái đề xuất phân tích sâu đủ điều kiện đi tiếp. Từng crop được kiểm tra qua sanitizer của Gateway. Lớp ghi nhận kiểm tra hash của bản đã sanitize rồi chuyển chính xác JPEG gốc đã được khóa hash và rà soát metadata tới adapter, với OCR và barcode hint rỗng.

AVD đã chạy Quick Scan, Product Focus và Hybrid Recognition Engine offline cho sáu crop, dùng Product Memory QA rỗng. Sáu quyết định đều là `RECOMMENDED_INCOMPLETE` trong cấu hình đó. Đây là bằng chứng router cho fixture tổng hợp, chưa phải đánh giá accuracy hay kết quả với gallery reference. [Router evidence](../../qa/ss06-gate3d/router-evidence.json) · [Preflight ảnh](SS-06-gate3d-real-gemini-preflight.md)

## Ngân sách dispatch và evidence

- Thư mục cố định `%LOCALAPPDATA%/MoneyLens-SS06-Gate3D` nằm ngoài repository, Maven target và MariaDB QA. Tạo thư mục theo thao tác một lần là khóa độc quyền. Mọi lần mở lại khi thư mục tồn tại đều bị từ chối, kể cả thư mục trống, claim hỏng, mất response hay còn ngân sách chưa dùng.
- Trước mỗi lượt, runner kiểm tra lại approval/routing, thời hạn bằng chứng dự án và hash của claim/reservation đã ghi. Reservation theo SHA-256 được tạo bằng `CREATE_NEW` và flush bằng `FileChannel.force(true)` ngay trước khi adapter nhận ảnh. Không thể ghi hoặc đọc lại bằng chứng ngân sách thì dừng. Mất output vẫn giữ reservation `NOT_CAPTURED`.
- Concurrency 1, có pacing theo RPM. Runner yêu cầu tắt retry kết nối của JVM HTTP client và từ chối bật retry cho mọi HTTP method. Không có vòng lặp retry hoặc đổi model. Timeout, 429, 503, mất kết quả không xác định, lỗi Gateway hoặc lỗi ghi evidence chấm dứt batch.
- Tệp provider được flush trước khi trả quyền điều khiển cho Gateway để ghi SQL. Tệp validator giữ kết quả cấu trúc và kết luận kiểm tra ở cùng ranh giới. Evidence gồm mã tương quan request, image ID, hash, model, HTTP status, outcome, token input/output, latency provider và số lượt đã reserve. Nếu Gateway trả về thì lưu thêm ID backend và latency toàn lượt. Adapter hiện gộp thinking vào output token, nên thinking riêng ghi `NOT_CAPTURED`. Nếu lỗi xảy ra trước khi có phản hồi, không suy đoán kết quả.
- Phương án một lần chủ động hy sinh phần ngân sách chưa dùng khi dừng JVM hoặc runner. Không xóa, đổi tên hoặc di chuyển thư mục để chạy lại. Bằng chứng dự án là snapshot có thời hạn tối đa một giờ, không phải giám sát live usage từ các client khác.

## Mock verification

**14 test backend đạt**, gồm **7/7 test runner**, 3 privacy sanitizer và 4 structured validator. Hai entry real benchmark bị skip. **1/1 test AVD offline** xuất router cho đủ sáu crop. Không chạy provider thật hoặc MariaDB thật trong lượt xác minh runner này.

| Ca | Kết quả |
|---|---|
| Trần 6, crop duy nhất, bytes đúng và vượt cap | Đạt. Mock nhận đúng sáu hash trong ca giới hạn, plan trùng hoặc cap 7 bị chặn. |
| Restart và cạnh tranh đồng thời | Đạt. Runner mới dùng cùng thư mục bị chặn, kể cả khi dispatch trước còn đang chạy. Test tái tạo đối tượng runner trên filesystem; không cần khởi động container. |
| Timeout, 429 và 503 | Đạt. Mỗi ca chỉ có một mock call và giữ reservation. |
| Mất response, lỗi evidence, journal hỏng lúc khởi động hoặc giữa batch | Đạt. Không gửi lượt kế tiếp. |
| Đường dẫn không ghi được hoặc lỗi tạo reservation | Đạt. Lỗi I/O được mô phỏng bằng đường dẫn sai loại và điểm ghi bị chiếm; chưa đổi ACL hệ điều hành. |
| Hash sai, approval sai, thiếu quota | Đạt. |
| Output trước SQL và local đủ bằng chứng | Đạt. Mock hậu kiểm xác nhận tệp provider và validator tồn tại trước lỗi SQL; local xuất `CLOUD_NOT_NEEDED` với 0 mock call. |

## Xác minh Project và Free Tier

| Hạng mục | Bằng chứng chỉ đọc |
|---|---|
| Google Cloud SDK | `gcloud` có sẵn. Credential CLI hiện có đọc được resource; không đổi project mặc định hoặc chạy đăng nhập lại trong lượt này. |
| Chủ sở hữu key DPAPI | API Keys `keys.lookupKey` HTTP 200, parent project number `102020567596`. Cloud Resource Manager trả Project ID `moneylens-smartsnap` cho chính project number đó. |
| Billing | `gcloud billing projects describe` trên đúng Project ID trả `billingEnabled=False`. |
| Model | `GET /v1beta/models/gemini-3.5-flash-lite` dùng key DPAPI trả 200, quảng bá `generateContent` và thinking. Đây là kiểm tra metadata. |
| Free Tier | Service Usage consumer quota HTTP 200. Bucket `model=gemini-3.5-flash-lite` cho `generate_content_free_tier_requests` và `generate_content_free_tier_input_token_count` ghi effective limit **15/min**, **500/day**, **250.000 input token/min**. Cùng với Billing tắt, đây là bằng chứng cấu hình Free Tier, chưa thử inference. |
| Mức sử dụng và lượt còn lại | Cloud Monitoring time series cho metric Free Tier của ngày quota hiện tại trả 200 nhưng có 0 series. Không suy ra 0 đã dùng hoặc 500 lượt còn lại. |

Nguồn phương pháp đọc. [API Keys lookup](https://cloud.google.com/api-keys/docs/reference/rest/v2/keys/lookupKey) · [Cloud Billing describe](https://cloud.google.com/sdk/gcloud/reference/billing/projects/describe) · [Service Usage quota](https://cloud.google.com/service-usage/docs/reference/rest/v1beta1/services.consumerQuotaMetrics/list) · [Cloud Monitoring](https://cloud.google.com/monitoring/api/ref_v3/rest/v3/projects.timeSeries/list) · [Gemini rate limits](https://ai.google.dev/gemini-api/docs/rate-limits)

## Cổng duyệt

Chủ dự án có thể tự đăng nhập Google trong trình duyệt, mở [AI Studio Rate limits](https://aistudio.google.com/rate-limit), chọn đúng `moneylens-smartsnap` và ghi lại mức dùng hôm nay hoặc RPD còn lại của Flash-Lite cùng thời điểm kiểm tra. Bằng chứng dùng khi chạy cần khớp đúng dự án và còn hạn. Không gửi mật khẩu, key, token hoặc ảnh màn hình chứa chúng. Sau đó đối chiếu [contact sheet](../../qa/ss06-gate3d/contact-sheet.png) và [bảng hash](../../qa/ss06-gate3d/image-review.csv) để chủ dự án duyệt từng SHA-256 và trần số lượt. Không có file phê duyệt chủ dự án được tạo trong lượt này.

Các tệp thay đổi gồm entry trong `Real16GeminiBenchmarkTest.java`, lớp `Gate3dBenchmark.java`, mock `Gate3dBenchmarkTest.java` và AVD exporter `Gate3dRouterEvidenceTest.kt`. Production Gateway, cấu hình provider, Billing, dữ liệu production, Git index và lịch sử giữ nguyên. Dừng trước external inference.
