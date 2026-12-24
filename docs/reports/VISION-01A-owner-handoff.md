# VISION-01A · Bàn giao owner

**VISION_PROTOTYPE_READY_FOR_APPROVAL** · 15/12/2026

1. **Đã tận dụng được gì?** Audit xác nhận có thể dùng lại camera/gallery, màn review, Buddy, đường xác nhận/lưu và Product Memory. ML Kit, receipt parser và Smart Basket làm baseline hoặc fallback. Adapter server Gemini, consent và quota guard là nền cho Vision. Parser V1 giữ mặc định production và ledger P.4B còn 1 lượt theo hồ sơ hiện có.
2. **Cần sửa gì?** Gate sau cần adapter Vision cho nhiều loại ảnh, bộ lọc category hợp lệ, mapper giữ giá/ngày chưa biết, chính sách consent và bảo mật theo loại ảnh. Trước production cần review điều khoản, vùng, độ tuổi, retention và cơ chế xử lý dữ liệu tài chính.
3. **Prototype hoạt động tới đâu?** CLI offline có schema, prompt và validator, trả 4 draft MOCK cho PRODUCT/BASKET/RECEIPT/UNKNOWN và từ chối 13 payload sai. Preview không đọc ảnh. Chưa đo khả năng nhận diện thật, latency hoặc token. Chạy lại bằng `python -B -X utf8 qa/vision-01a/preview.py self-test`.
4. **Có thể thử API thật chưa?** Cần owner duyệt và hoàn tất preflight trước. Prototype hiện chạy độc lập, chưa nối transport Gemini. Gate này thực hiện 0 request AI và 0 upload.
5. **Owner cần duyệt gì?** Duyệt đúng `QA01.jpg`, `QA03.jpg`, `QA06.jpg` trong `docs/evaluation/gate3c-qa-products/crops/` theo SHA-256 trong báo cáo. Xác nhận quyền sử dụng, ảnh và metadata sạch, project QA Free Tier có model `gemini-3.5-flash-lite`, ít nhất 3 RPD còn lại, 1 RPM và 2.500 TPM khả dụng theo kế hoạch. Duyệt prompt/schema, adapter QA biệt lập và tối đa 3 lượt generateContent, tuần tự 1 lượt/phút, không retry, không thay Billing. Hydrogen cần phê duyệt riêng.

[Báo cáo khả thi và hash ảnh](VISION-01A-feasibility-report.md)
