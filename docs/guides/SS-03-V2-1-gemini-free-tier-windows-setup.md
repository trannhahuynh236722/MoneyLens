# Hướng dẫn Thiết lập & Thu hồi Google Gemini Free Tier trên Windows (SS-03 V2.1)

> **Lưu ý an toàn:** Tài liệu này chỉ dành cho **Chủ dự án** khi đã quyết định thực hiện smoke test có kiểm soát với Google Gemini thật. Mặc định toàn bộ hệ thống giữ `moneylens.smartsnap.hybrid.enabled=false` và `provider-mode=DISABLED`.

---

## 1. So sánh Model chính thức (Google Gemini API Docs — cập nhật 06/12/2026)

Nguồn tham chiếu chính thức từ [ai.google.dev/gemini-api/docs/models](https://ai.google.dev/gemini-api/docs/models), [ai.google.dev/gemini-api/docs/rate-limits](https://ai.google.dev/gemini-api/docs/rate-limits), và [ai.google.dev/gemini-api/docs/thinking](https://ai.google.dev/gemini-api/docs/thinking):

| Tiêu chí | `gemini-3.5-flash-lite` (Khuyến nghị chính) | `gemini-3.8-flash` (Dự phòng / So sánh) |
|---|---|---|
| **Hỗ trợ Free Tier** | Có (Text, Image, Video, Audio, PDF) | Có (Text, Image, Video, Audio, PDF) |
| **Giới hạn Free Tier (RPM)** | **15 RPM** | **5 RPM** |
| **Giới hạn Free Tier (TPM)** | **250,000 TPM** | **250,000 TPM** |
| **Giới hạn Free Tier (RPD)** | **500 RPD** | **20 RPD** (rất thấp, dễ chạm ngưỡng hoặc gặp `503` khi tải cao) |
| **Reset RPD hằng ngày** | **Midnight Pacific Time (`America/Los_Angeles`)** | **Midnight Pacific Time (`America/Los_Angeles`)** |
| **Phạm vi Rate Limit** | Tính **theo Google Cloud Project** (không phải theo từng API key) | Tính **theo Google Cloud Project** |
| **Hỗ trợ `thinkingLevel`** | `minimal` (mặc định), `low`, `medium`, `high` | `low`, `medium` (mặc định), `high` (**KHÔNG hỗ trợ `minimal`**) |
| **Đơn giá Paid (nếu bật billing)** | \$0.30 / 1M input, \$2.50 / 1M output (nên giữ **không bật Billing**) | \$0.75 / 1M input, \$3.75 / 1M output (tăng từ 01/01/2027) |
| **Vai trò trong MoneyLens** | **Model chính** cho smoke test & demo | **Model dự phòng / so sánh độ chính xác**, không dùng làm primary vì 20 RPD |

> **Lưu ý về `gemini-2.5-flash`:** Theo tài liệu Google, `gemini-2.5-flash` đã ngừng hỗ trợ (deprecated) và tự định tuyến sang `gemini-3.5-flash-lite`. Không sử dụng `gemini-2.5-flash` trong cấu hình mới.

---

## 2. Tạo Project & API Key Free Tier (Không bật Cloud Billing)

1. Mở [Google AI Studio](https://aistudio.google.com/) bằng tài khoản Google riêng của chủ dự án.
2. Tạo một **Google Cloud Project mới** dành riêng cho MoneyLens (ví dụ `moneylens-smartsnap-demo`).
3. **KHÔNG bật Cloud Billing** trên project này (kiểm tra trong Google Cloud Console -> Billing rằng project không gắn tài khoản thanh toán; khi hết Free Tier, API trả về `429` thay vì phát sinh phí).
4. Trong AI Studio -> **API keys** -> **Create API key**, chọn đúng project vừa tạo.
5. **Giới hạn API key** (API restrictions): chỉ cho phép **Generative Language API** (`generativelanguage.googleapis.com`).
6. Trong AI Studio -> **Usage / Rate Limits**, chụp lại hoặc kiểm tra chính xác RPM / TPM / RPD hiện tại của project (Free Tier thực tế có thể thay đổi theo tài khoản/khu vực).
7. Đọc và xác nhận các điều khoản Free Tier của Google AI Studio:
   - Không dùng cho dữ liệu nhạy cảm cá nhân (CCCD, thẻ ngân hàng, VietQR, hóa đơn tài chính đầy đủ).
   - Ở gói Free Tier, Google có thể sử dụng nội dung gửi lên để cải thiện sản phẩm theo điều khoản dịch vụ; MoneyLens chặn hoàn toàn hóa đơn và dữ liệu nhạy cảm, chỉ cho phép gửi vùng ảnh bao bì sản phẩm đã cắt sau khi người dùng >= 18 tuổi xác nhận 3 checkbox.

---

## 3. Cấu hình biến môi trường trên Windows (Không commit vào Git)

Mọi cấu hình thực tế nằm trong [application.properties](file:///D:/doan2/backend/src/main/resources/application.properties) thông qua biến môi trường hoặc file local không được commit (`backend/.env` hoặc `backend/application-local.properties`).

### Bước 3.1 — Đặt API key trong phiên PowerShell hiện tại (không lưu vào mã nguồn)

```powershell
$env:MONEYLENS_GEMINI_API_KEY = "AIza...KEY_CUA_BAN..."
```

Hoặc lưu User Environment Variable trên Windows (chỉ trên máy phát triển cá nhân):

```powershell
[Environment]::SetEnvironmentVariable("MONEYLENS_GEMINI_API_KEY", "AIza...KEY_CUA_BAN...", "User")
```

> **Tuyệt đối không** dán API key vào `application.properties`, mã Android (`app/`), báo cáo Markdown, hoặc Git commit.

### Bước 3.2 — Các cờ cấu hình bật Smoke Test trên Backend

Khi đã áp dụng migration `smart_snap_hybrid_ai` trên database mục tiêu và muốn chạy smoke test **tạm thời**, dùng `backend/application-local.properties` (file này không track Git) hoặc tham số JVM/ENV:

```properties
# Chỉ bật khi chủ dự án chủ động thực hiện smoke test có kiểm soát
moneylens.smartsnap.credits.enabled=true
moneylens.smartsnap.credits.gemini-configured=true

moneylens.smartsnap.hybrid.enabled=true
moneylens.smartsnap.hybrid.provider-mode=GEMINI
moneylens.smartsnap.hybrid.kill-switch-active=false
moneylens.smartsnap.hybrid.model-name=gemini-3.5-flash-lite
moneylens.smartsnap.hybrid.thinking-level=minimal
moneylens.smartsnap.hybrid.base-url=https://generativelanguage.googleapis.com
moneylens.smartsnap.hybrid.rpd-reset-zone=America/Los_Angeles
moneylens.smartsnap.hybrid.privacy-notice-version=2026-12-v1

# Cổng an toàn bắt buộc trước khi ProviderMode.GEMINI trả isAvailable() = true:
moneylens.smartsnap.hybrid.free-tier-and-billing-verified=true
moneylens.smartsnap.hybrid.quota-verified=true
moneylens.smartsnap.hybrid.privacy-policy-accepted=true

# Hạn mức bảo thủ (không vượt quá hạn mức Free Tier thực tế trên AI Studio)
moneylens.smartsnap.hybrid.project-rpm-limit=10
moneylens.smartsnap.hybrid.project-tpm-limit=150000
moneylens.smartsnap.hybrid.project-rpd-limit=200
moneylens.smartsnap.hybrid.max-concurrent-calls=2
moneylens.smartsnap.hybrid.per-account-minute-limit=4
moneylens.smartsnap.hybrid.per-account-daily-limit=15
```

Nếu thử nghiệm model dự phòng `gemini-3.8-flash` cho so sánh:
- Đổi `moneylens.smartsnap.hybrid.model-name=gemini-3.8-flash`
- Đổi `moneylens.smartsnap.hybrid.thinking-level=low` (`minimal` không được hỗ trợ trên `gemini-3.8-flash`)
- Code Backend tự động kẹp hạn mức tối đa không vượt quá `5 RPM` và `20 RPD`.

---

## 4. Quy trình Smoke Test An toàn (Tối đa 1–3 ảnh sản phẩm công khai)

1. Khởi động Backend Spring Boot với các biến môi trường trên.
2. Kiểm tra trạng thái sẵn sàng (không tốn quota Gemini):
   ```powershell
   curl.exe -H "Authorization: Bearer <ACCESS_TOKEN>" http://127.0.0.1:8081/api/v1/smart-snap/hybrid-status
   ```
   Xác nhận:
   - `"hybridEnabled": true`
   - `"providerReady": true`
   - `"providerType": "GEMINI"`
   - `"modelName": "gemini-3.5-flash-lite"`
3. Mở app MoneyLens trên thiết bị thật / emulator -> chọn quét **Sản phẩm** (sử dụng 1 sản phẩm bán lẻ công khai như chai nước / hộp sữa, **không** dùng hóa đơn hay giấy tờ cá nhân).
4. Mở sheet **Hỏi Buddy kiểm tra kỹ hơn** -> kiểm tra ảnh cắt sạch không EXIF/GPS -> tích đủ 3 checkbox đồng ý -> bấm gửi.
5. Kiểm tra trên Backend rằng:
   - `smart_snap_provider_dispatches` ghi nhận trạng thái `DISPATCHING` -> `SUCCEEDED` cùng `actual_input_tokens` / `actual_output_tokens`.
   - `smart_snap_processing_consents` ghi nhận `crop_sha256`, `privacy_notice_version = 2026-12-v1`, `client_request_id`.
   - `smart_snap_provider_usage_windows` tăng `PROJECT_DAY` theo ngày `America/Los_Angeles`.

---

## 5. Kill Switch khẩn cấp & Thu hồi API Key

### Tắt nhanh qua Kill Switch / Cấu hình
Đặt ngay một trong hai cấu hình sau và khởi động lại Backend:
```properties
moneylens.smartsnap.hybrid.kill-switch-active=true
# Hoặc tắt hẳn:
moneylens.smartsnap.hybrid.enabled=false
moneylens.smartsnap.hybrid.provider-mode=DISABLED
```

### Thu hồi & Xoá API Key (khi kết thúc demo hoặc nghi ngờ lộ key)
1. Vào [Google AI Studio -> API Keys](https://aistudio.google.com/app/apikey) -> chọn key của MoneyLens -> nhấn **Delete key** / **Revoke**.
2. Xóa biến môi trường trên Windows:
   ```powershell
   Remove-Item Env:\MONEYLENS_GEMINI_API_KEY -ErrorAction SilentlyContinue
   [Environment]::SetEnvironmentVariable("MONEYLENS_GEMINI_API_KEY", $null, "User")
   ```
3. Kiểm tra lại `git status` đảm bảo không có file `.env` hoặc `application-local.properties` chứa bí mật nằm trong vùng commit.
