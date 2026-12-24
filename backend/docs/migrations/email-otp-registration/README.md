# Email OTP Registration Migration (MVP-04B3)

## Mục đích
Lưu trữ các yêu cầu đăng ký tài khoản đang chờ xác thực mã OTP 6 chữ số qua email.
Tách biệt hoàn toàn các tài khoản đang chờ kích hoạt khỏi bảng `users` chính để không cho phép đăng nhập trước khi xác minh email.

## Nguyên tắc an toàn
1. **Không lưu OTP thuần**: Mã OTP 6 chữ số được băm bằng HMAC-SHA256 (32 bytes) gắn với `registration_id` và `purpose="REGISTRATION_OTP"`, sử dụng khóa bí mật cấu hình qua biến môi trường ngoài Git (`moneylens.auth.otp.secret`).
2. **Bảo vệ Secret & Fail-Closed**: Khóa `moneylens.auth.otp.secret` bắt buộc phải dài tối thiểu 32 bytes. Không cho phép fallback secret trong môi trường bình thường (`production`, `prod`, `default`, custom profile không có QA isolation). Chỉ cho phép fallback trong môi trường test cô lập có kiểm tra bảo vệ.
3. **Bảo toàn dữ liệu hiện tại**: Hoàn toàn không sửa đổi cấu trúc hay dữ liệu bảng `users`.
4. **Giới hạn số lần thử và thời hạn**:
   - TTL mặc định: **5 phút** (`300s`, `moneylens.auth.otp.ttl=5m`).
   - Cooldown gửi lại: **60 giây** (`moneylens.auth.otp.cooldown=60s`).
   - Tối đa gửi lại: **3 lần** (`moneylens.auth.otp.max-resends=3`).
   - Tối đa thử sai: **5 lần** (`moneylens.auth.otp.max-attempts=5`).
5. **An toàn trước Race Condition & Concurrency**:
   - Xác thực: Chuyển đổi trạng thái `PENDING` sang `CONSUMED` bằng mệnh đề atomic `UPDATE ... WHERE status = 'PENDING' AND expires_at > ? AND attempt_count < max_attempts`.
   - Gửi lại (Resend): Cập nhật atomic `UPDATE ... WHERE resend_count = ? AND resend_count < max_resends AND cooldown_until <= ?` ngăn chặn hoàn toàn race condition khi gửi lại đồng thời.
   - Thử sai: Ghi nhận `attempt_count` trong transaction độc lập (`REQUIRES_NEW`) bảo đảm số lần thử sai không bị rollback khi throw exception.

## Cơ chế chuyển đổi Legacy và Bắt buộc OTP
- **Mặc định (Bảo toàn môi trường hiện tại)**:
  - `moneylens.auth.otp.require-verified-registration=false`
  - `moneylens.auth.registration.mode=legacy`
  - Endpoint `POST /api/auth/register` hoạt động bình thường, tạo tài khoản active ngay cho các môi trường chưa rollout OTP.
- **Khi kích hoạt OTP bắt buộc**:
  - `moneylens.auth.otp.require-verified-registration=true` (hoặc `moneylens.auth.registration.mode=otp_required`)
  - Endpoint `POST /api/auth/register` lập tức từ chối với mã lỗi `403 Forbidden` (`Direct unverified registration is disabled. Please verify your email via /api/auth/register/request`).
  - Toàn bộ luồng đăng ký bắt buộc phải thông qua `/api/auth/register/request` và `/api/auth/register/verify`.

## Hướng dẫn Rollback
Chạy script `email-otp-registration.down.sql.proposed`:
```sql
DROP TABLE IF EXISTS pending_registrations;
```
- Tác động: Chỉ các yêu cầu đăng ký chưa hoàn tất xác thực OTP bị hủy.
- Bảng `users` và các tài khoản đã kích hoạt hoàn toàn không bị ảnh hưởng.

