# SS-03 V2 Additive Migration Proposal — Smart Snap Hybrid AI & Persistent Provider Budget Guard

**Trạng thái:** Đề xuất migration bổ sung (inert SQL). **Chưa chạy lên `moneylens_db` (29 bảng hiện tại giữ nguyên 100%).**

## 1. Mục tiêu

- Bổ sung persistent storage cho `ProviderBudgetGuard` (RPM, TPM, RPD, global concurrency, per-account abuse cap, cooldown) để bộ đếm hạn mức sống sót qua lần khởi động lại backend.
- Lưu dispatch audit (`smart_snap_provider_dispatches`) liên kết `user_id` & `request_id` (`smart_snap_analysis_requests`) mà **không** lưu ảnh thô, base64, PII hay dữ liệu tài chính nhạy cảm.
- Lưu vết xác nhận consent xử lý Cloud (`smart_snap_processing_consents`) tách biệt hoàn toàn với consent đóng góp dữ liệu huấn luyện (SS-04).

## 2. Tại sao chưa chạy vào database thật trong SS-03 V2?

- Chỉ thị SS-03 V2 giữ nguyên 29 bảng đã triển khai ở SS-02P.4 và tắt toàn bộ flag Gemini thật (`realProviderEnabled = false`) cho tới khi kích hoạt provider thật ở bước sau.
- Trong ứng dụng, `JdbcProviderBudgetRepository` tự động kiểm tra/sử dụng bảng khi migration đã được áp dụng, hoặc fail-safe/dùng persistent local/test store trong kiểm thử cô lập mà không chạm vào `moneylens_db`.

## 3. Chính sách Demo Account Quota có kiểm soát (Bounded Demo Policy — Đề xuất kiến trúc)

Để phục vụ buổi bảo vệ đồ án mà vẫn giữ nguyên gói `LIFETIME_FREE_10` của người dùng thật và tuyệt đối không bật thanh toán:

1. **Tài khoản thường:** giữ nguyên 10 lượt trọn đời (`grant_key = 'LIFETIME_FREE_10'`).
2. **Demo account (nếu phê duyệt bật ở giai đoạn demo):**
   - Chỉ cấp qua cấu hình server được ủy quyền (`moneylens.smartsnap.hybrid.demo-quota.enabled=false` mặc định), gắn danh sách `demoAccountIds` hoặc `grant_type` riêng ở mức server, **tuyệt đối không** cho client tự tăng/bypass credit.
   - Giới hạn cứng tổng ngân sách demo (ví dụ `maxDemoRequestsPerDay = 30`, `maxDemoRequestsTotal = 100`), vẫn phải đi qua `ProviderBudgetGuard` (RPM/TPM/RPD/concurrency) và `CloudPrivacySanitizer`.
   - Toàn bộ request từ demo account được gắn nhãn audit và tắt ngay khi hết buổi demo hoặc khi kill switch kích hoạt.
