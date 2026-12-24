# MoneyLens · SS-06 Gate 3D · Benchmark Gemini thật

Ngày 13/12/2026 (Asia/Saigon) · **BLOCKED** · **0 yêu cầu inference, 0 ảnh gửi Google, 0 reservation.**

| Mục | Kết quả |
|---|---|
| Tích hợp Gemini thật | `NOT_RUN`. Quota inference còn lại và cooldown của đúng project/model chưa xác minh được. |
| Chất lượng | `NOT_EVALUABLE`. Không có phản hồi Gemini hoặc kết quả Fusion. Product Memory QA rỗng và thiếu gallery reference độc lập. |
| An toàn | Không dispatch, không tạo one-shot claim, không khởi động backend/MariaDB QA và không kết nối DB production. Billing tắt ở cả hai lần đọc. |

## Project, Free Tier và quota

Các GET chỉ đọc từ 20:07:56 đến 20:08:46 (UTC+7), dùng DPAPI và xác thực Cloud hiện có. Log và artifact không chứa key hoặc token.

| Kiểm tra | Bằng chứng |
|---|---|
| Key và project | API Keys lookup HTTP 200, parent `projects/102020567596/locations/global`. Resource Manager HTTP 200, ID `moneylens-smartsnap`, trạng thái ACTIVE. |
| Billing trước / sau | Cloud Billing HTTP 200, `billingEnabled=false` ở cả hai lần. Lần sau lúc 20:08:45. |
| Model | Metadata HTTP 200, `models/gemini-3.5-flash-lite`, quảng bá `generateContent` và thinking. Không gọi inference. |
| Cấu hình Free Tier | Service Usage HTTP 200, bucket đúng model có 15 RPM, 250.000 input TPM và 500 RPD. Đây là các mức giới hạn cấu hình. |
| Quota còn lại trong ngày | Truy vấn Cloud Monitoring từ 00:00 Pacific đến 05:08:44 Pacific. Metric rate usage chung chỉ có hai series cho `GetModel`. Lọc đúng quota metric cho lượt Free Tier trả HTTP 200, 0 series, không có trang kế. Allocation usage HTTP 200, 0 series. Truy vấn theo tên metric provider chưa xác thực trả HTTP 400. |
| Cooldown | `NOT_VERIFIED`. Không có bằng chứng hiện hành đủ để kết luận có thể gửi. Ảnh AI Studio 28 ngày do owner mô tả không đủ để xác nhận số còn lại của ngày quota hiện tại. |

Không suy ra số lượt đã dùng hay còn lại từ series rỗng. Không phát hành project proof có thể chạy runner. Trần được owner duyệt là 6. Trần thực thi lượt này là 0. Khi mở lại gate, cần dữ liệu mức dùng hoặc số lượt còn lại của đúng ngày quota, trạng thái giới hạn hoạt động và project proof còn hạn tối đa một giờ. [Gemini rate limits](https://ai.google.dev/gemini-api/docs/rate-limits) · [Cloud Monitoring timeSeries](https://cloud.google.com/monitoring/api/ref_v3/rest/v3/projects.timeSeries/list)

## Đầu vào và runner

- Manifest SHA-256 `5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712`. Cả 6 JPEG gốc được băm lại và khớp manifest, image-review và router evidence. Bytes đồng nhất với bản đã kiểm tra JPEG metadata và rà soát trực quan ở Phase A. Bằng chứng trước đó ghi JPEG APP0/JFIF, không EXIF/GPS, ICC, XMP hay comment, không có người, hóa đơn thật hoặc dữ liệu riêng tư trong sáu crop. Không encode hoặc sửa ảnh. [Phase A](SS-06-gate3d-real-gemini-preflight.md)
- Router evidence khóa SHA-256 `a687f8ec02f29454e4627c487144ca7688de2a516e0093b16b5cddedcce1e010`. Sáu quyết định `RECOMMENDED_INCOMPLETE` thuộc đúng bytes trên, với Memory QA rỗng. [Router evidence](../../qa/ss06-gate3d/router-evidence.json)
- Rà soát entry Gate 3D hiện có xác nhận trần 6, một dispatch mỗi SHA, concurrency 1, pacing theo RPM, kiểm tra cờ JVM chống retry, Flash-Lite cố định với thinking minimal, sanitizer và durable reservation trước gửi. Entry Real16 không được gọi. Thư mục one-shot không tồn tại ở hai lần kiểm tra. Không chạy lại regression. [Runner hardening](SS-06-gate3d-runner-hardening-report.md)
- Rà soát thêm thấy entry hiện tại chỉ khởi tạo tài khoản 301 và trả kết quả Gateway. Nó chưa xuất đối chiếu tài chính/credit A–B trước và sau hoặc chạy Result Fusion. Evidence provider hiện ghi `NOT_CAPTURED` cho phản hồi thô, còn file validator chỉ giữ cấu trúc đã chấp nhận. Trước một lần chạy đủ tiêu chí Gate 3D Final, cần xác minh đường lưu response thô an toàn trước hậu kiểm SQL, replay Fusion từ evidence đã lưu và thu snapshot A–B trong QA cô lập. Không cần gửi lại ảnh để bổ sung các phép đối chiếu này.

## So sánh

| Metric | Quick Scan | Quick Scan + Memory | Hybrid Gemini |
|---|---|---|---|
| Bằng chứng quyết định | Có router evidence từ lượt offline trước | Memory rỗng | NOT_RUN |
| Chấm tên, hãng, biến thể, quy cách, chuẩn hóa | NOT_CAPTURED theo field trong router evidence | NOT_EVALUABLE cho retrieval | NOT_EVALUABLE |
| Category hint, observed price, confidence | NOT_CAPTURED theo field | NOT_EVALUABLE | NOT_EVALUABLE |
| Latency và token | NOT_CAPTURED trong lượt cuối | NOT_CAPTURED trong lượt cuối | NOT_CAPTURED |

| Ảnh | Ground truth | Quy cách chuẩn | Cloud |
|---|---|---|---|
| QA01 | Trà sen · Vườn Mẫu · Ít đường | 330 mL | NOT_RUN |
| QA02 | Trà sen · Vườn Mẫu · Không đường | 330 mL | NOT_RUN |
| QA03 | Nước mơ · Bếp Mẫu · Vị gừng | 25 cl → 250 mL | NOT_RUN |
| QA04 | Sữa đậu nành · Hạt Mẫu · Nguyên vị | 2.5 dl → 250 mL | NOT_RUN |
| QA05 | Cà phê rang · Đồi Mẫu · Rang đậm | 0.25 kg → 250 g | NOT_RUN |
| QA06 | Bánh gạo · Gạo Mẫu · Vị mè | 90 g | NOT_RUN |

Ground truth giá là null cho cả sáu. Category Ăn uống là tham chiếu QA. Bộ ảnh không có đơn vị L in trực tiếp. Các ô thiếu phép đo không được tính như đúng hoặc sai.

## Bàn giao evidence

- [Owner approval](../../qa/ss06-gate3d/gate3d-final-owner-approval.json) ghi phạm vi đã duyệt, hash và model. Trạng thái thực thi là BLOCKED.
- [Results JSON](../../qa/ss06-gate3d/gate3d-final-results.json) và [Comparison CSV](../../qa/ss06-gate3d/gate3d-final-comparison.csv) ghi từng trường cùng trạng thái chưa đo.
- Không có lần chạy QA để thu snapshot giao dịch, ví, credit, consent, Price Observation hoặc Product Memory. Các hệ thống này không được ghi trong lượt preflight. Không có backend hoặc MariaDB QA do lượt này tạo cần dừng.
- Git trước preflight ở `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Hash porcelain trước khi ghi artifact là `1c6d29055600a74d82aad924f2fe7e3363712c52`. Hash staging là `e97724dc9c1641350cecd3257508153b53a97c44`. Git sau preflight chỉ bổ sung các artifact được liệt kê và báo cáo này. Dừng tại Gate 3D.
