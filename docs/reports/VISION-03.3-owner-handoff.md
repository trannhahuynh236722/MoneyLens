# VISION-03.3 · Bàn giao Owner

**`VISION_03_3_LIVE_BENCHMARK_PASS`** · 16/12/2026 · **5/5 đạt**

## Trả lời 14 câu hỏi bàn giao

1. **Gemini có thực sự đọc ảnh không?** Có — 5/5 request trả về chi tiết chính xác từ nội dung từng ảnh (`25 cl`, `vị gừng`, `90g`, `vị mè`, `300 ml`, `Hương thảo mộc`, `2 chiếc`, `màu đen`).
2. **Nhận diện đúng bao nhiêu trên năm vật phẩm?** **5/5** (`Nước mơ vị gừng`, `Bánh gạo vị mè Gạo Mẫu`, `Dầu gội đầu`, `Khăn lau bếp`, `Tai nghe không dây`).
3. **Chọn đúng bao nhiêu danh mục?** **5/5** (`Đồ uống`, `Thực phẩm`, `Chăm sóc cá nhân`, `Đồ dùng gia đình`, `Thiết bị điện tử`).
4. **Schema 8 trường có được provider chấp nhận không?** **Có** — `5/5` HTTP `200`, `finishReason: STOP`, 0 lỗi `INVALID_ARGUMENT`.
5. **Có bịa giá hoặc thương hiệu không?** **Không** — `0` giá bịa (`price_evidence_present=false`, `mapped_amount=null` cả 5 mẫu), không coi `"Nhãn thử MoneyLens"` là thương hiệu.
6. **Draft nào sử dụng được?** **5/5** draft đều dùng được ngay (đã điền sẵn tên tiếng Việt và danh mục; người dùng chỉ cần nhập số tiền và xác nhận).
7. **Thời gian phản hồi thực tế?** Min `2,054 ms`, Median `2,785 ms`, Max `6,554 ms` (`QA03`: 6,554 ms; `QA06`: 2,084 ms; `V02-PERSONAL`: 3,056 ms; `V02-HOUSEHOLD`: 2,785 ms; `V02-ELECTRONICS`: 2,054 ms).
8. **Token tiêu thụ thực tế?** Tổng **6,876** token (`6,410` input, `466` candidate, `0` thinking).
9. **Bao nhiêu request đã dùng?** **5 / 5** (0 retry, giãn cách >= 60 giây).
10. **Billing có giữ OFF không?** **Có** — xác minh `billingEnabled: false` trước và sau batch.
11. **Production và Git index có thay đổi không?** **Không** — Production `DISABLED`, V1/V2/P3 giữ nguyên, Git `HEAD` (`6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`), staged diff SHA-256 (`0fef0111...`), và 3 ledger lịch sử giữ nguyên.
12. **Hoàn thành bao nhiêu milestone?** **5 / 5** (M1–M5).
13. **Những hạn chế nào còn tồn tại?**
    - 5 ảnh là nhãn QA tổng hợp (chưa đo ảnh camera thực tế, hóa đơn phức tạp, hay ảnh âm tính `UNKNOWN`).
    - Benchmark chạy qua Python runner biệt lập (`run_controlled_benchmark.py`) với byte đã sanitize từ `CloudPrivacySanitizer`, chưa đo end-to-end live qua Android/backend.
14. **Đề xuất giai đoạn phát triển tiếp theo:**
    - Khi owner phê duyệt giai đoạn tiếp theo: tích hợp schema phẳng 8 trường vào backend Java (`VisionProductLivePreparation` / `VisionProductContract`), kiểm thử trên ảnh sản phẩm thật ngoài đời và mẫu âm tính `UNKNOWN` trước khi mở rộng.

> Đã dừng tại VISION-03.3; chưa triển khai VISION-04 và chưa bật Vision production.
