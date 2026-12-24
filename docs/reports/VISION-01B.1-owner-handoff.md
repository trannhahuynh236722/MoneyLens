# VISION-01B.1 · Bàn giao owner

**VISION_LIGHTWEIGHT_CONTRACT_READY**

Schema Product từ **2.243 xuống 229 byte** và từ **28 xuống 5 properties**. Các array, enum, union và giới hạn số đã được bỏ khỏi schema gửi Gemini. Mapper local vẫn kiểm exact keys, kiểu dữ liệu, category và domain draft. Mô tả của model được ghi riêng dưới dạng thông tin chưa xác minh. Giá và trường giao dịch chưa có bằng chứng để `null`, luôn yêu cầu người dùng review.

**19/19 kiểm thử offline đạt.** Fake transport xác minh request dùng adapter cũ và schema mới, chưa kiểm chứng Gemini chấp nhận schema. Preview chỉ dùng JSON đưa vào cục bộ.

**0 request Gemini, 0 upload.** Ledger VISION-01B vẫn `STOPPED` tại 1/3 lượt đã dùng. Phản hồi gốc, lock, báo cáo cũ, production và Git index đã được đối chiếu.

Đề xuất đúng **một request QA01** theo schema mới sau phê duyệt riêng. Kiểm chứng HTTP, candidate, usage và local validation trước khi đánh giá khả năng hiểu ảnh. Hai lượt chưa dùng của batch VISION-01B vẫn thuộc ledger đã dừng.

[Báo cáo kỹ thuật](VISION-01B.1-lightweight-contract-report.md) · [Schema](../../qa/vision-01b.1/lightweight-product-vision-schema.json) · [Kết quả test](../../qa/vision-01b.1/offline-test-results.json)
