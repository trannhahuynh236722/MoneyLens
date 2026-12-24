# VISION-01B.1 · Bàn giao kiểm chứng live

**VISION_LIGHTWEIGHT_LIVE_PARTIAL** · **1/1 request đã dùng**

Gemini đọc ảnh QA01, trả **“Trà sen ít đường”**, loại **Đồ uống** và chọn danh mục **Đồ uống**. HTTP 200, một candidate hoàn chỉnh, **1.746 ms**, 445 input token và 74 candidate token, tổng 519. Không có số thinking riêng.

Schema mới được provider chấp nhận. Validator live từ chối metadata `thoughtSignature` đi kèm text. JSON text nguyên bản sau khi trích offline đã qua validator và mapper. Bản preview giữ giá `null`, evidence xác minh rỗng và yêu cầu review.

Billing OFF trước và sau, không retry. Production và Git index giữ nguyên. Ledger lần này STOPPED tại 1/1, ledger cũ STOPPED tại 1/3. Hai milestone đạt, M2 đạt một phần.

Việc còn lại về kỹ thuật là chấp nhận metadata provider hợp lệ ở envelope, đồng thời giữ validator nội dung chặt. Không cần gửi lại ảnh để tái hiện lỗi này vì phản hồi gốc đã được lưu. Kết quả một ảnh QA chưa đủ để kết luận về Android UX.

[Báo cáo live](VISION-01B.1-live-verification-report.md) · [Preview từ phản hồi thật](../../qa/vision-01b.1/live-review-preview.json)
