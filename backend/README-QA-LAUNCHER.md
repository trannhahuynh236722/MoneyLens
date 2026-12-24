# MoneyLens QA Backend Launcher Guide

Hướng dẫn khởi động, kiểm tra và dừng **MoneyLens QA Backend** bằng một bước duy nhất qua PowerShell hoặc nút **Run** trong Android Studio.

---

## 1. Kiến trúc & Cam kết an toàn

Launcher [`start-qa.ps1`](start-qa.ps1) khởi chạy [`QaFinanceServerRunner`](src/test/java/com/moneylens/backend/qa/QaFinanceServerRunner.java) ở chế độ cô lập hoàn toàn:
- **Cổng HTTP:** `8082` (từ chối cổng `8081`).
- **Database:** Tự động khởi tạo container Docker `mariadb:10.4.32` (Testcontainers) với schema ngẫu nhiên `moneylens_qa_<32hex>`, tách biệt hoàn toàn khỏi XAMPP `127.0.0.1:3306` / `moneylens_db`.
- **Dữ liệu seed mẫu:** Tạo sẵn tài khoản QA tổng hợp (`qa.finance101@example.com` / `QaFinance101!`, `qa.finance202@example.com` / `QaFinance202!`).
- **Email & OAuth:** Email dùng `qa-in-memory` (không gửi SMTP thật); Google Sign-In tắt (`moneylens.auth.google.enabled=false`).
- **Bảo vệ môi trường:** Chặn khởi động nếu phát hiện các biến môi trường ghi đè datasource/Spring như `SPRING_DATASOURCE_URL`, `SPRING_PROFILES_ACTIVE`, `MONEYLENS_DB_PASSWORD`, v.v., đồng thời cách ly các secret cá nhân khỏi tiến trình QA.

---

## 2. Cách chạy bằng nút Run trong Android Studio

1. Mở project `D:\doan2` trong **Android Studio**.
2. Ở thanh công cụ phía trên, bấm vào danh sách cấu hình Run (mặc định đang chọn `app`) và chọn:
   **`MoneyLens QA Backend`**
   *(Cấu hình được lưu tại `.idea/runConfigurations/MoneyLens_QA_Backend.xml`, không ảnh hưởng cấu hình Run `app` của Android).*
3. Nhấn nút **Run** màu xanh (`Shift+F10`).
4. Theo dõi toàn bộ log biên dịch Maven, khởi tạo MariaDB Testcontainers và Spring Boot trong cửa sổ **Run**.
5. Khi thấy dòng Tomcat started on port `8082` và `Database connection verified successfully`, QA Backend đã sẵn sàng để bạn chuyển sang chọn lại cấu hình `app` và chạy ứng dụng Android.

---

## 3. Cách chạy bằng PowerShell

Mở PowerShell tại `D:\doan2\backend` và chạy:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start-qa.ps1
```

Tuỳ chọn bổ sung:
- `-SkipCompile`: bỏ qua bước `mvnw.cmd -o -B test-compile` nếu vừa biên dịch trước đó.
- `-Port <port>`: đổi cổng QA nếu cần (mặc định `8082`, luôn chặn `8081`).

---

## 4. Cách dừng Backend

- **Trong Android Studio:** Nhấn nút **Stop** màu đỏ (`Ctrl+F2`) ở thanh công cụ hoặc trong tab **Run** của `MoneyLens QA Backend`.
- **Trong PowerShell:** Nhấn **`Ctrl+C`**.

Khi dừng, shutdown hook của `QaFinanceServerRunner` (`qa-finance-server-shutdown`) sẽ đóng Spring Boot/Tomcat và dừng container `mariadb:10.4.32` (Testcontainers Ryuk cũng tự dọn container nếu tiến trình JVM kết thúc đột ngột).

---

## 5. Cách xác nhận MariaDB QA đã kết nối & Backend sẵn sàng

Kiểm tra các dòng log sau xuất hiện ở cuối quá trình khởi động:

1. **Docker & Container:**
   ```text
   [QA-BACKEND] Docker Engine ready: ...
   [QA-BACKEND] Docker container execution check: PASS (mariadb:10.4.32).
   ```
2. **MariaDB Testcontainers khởi động:**
   Log Testcontainers hiển thị container `mariadb:10.4.32` đã started và `FinanceQaSchemaSupport` khởi tạo schema + seed hoàn tất.
3. **Tomcat & Database readiness check PASS:**
   ```text
   Tomcat started on port 8082 (http) with context path '/'
   Started MoneylensBackendApplication in ... seconds
   Database connection verified successfully; startup readiness check passed.
   ```
4. **Kiểm tra cổng `8082` đang lắng nghe (tuỳ chọn trong PowerShell):**
   ```powershell
   Get-NetTCPConnection -LocalPort 8082 -State Listen
   ```

---

## 6. Cách xem log

- **Khi chạy bằng Android Studio:** Xem trực tiếp ở tab **Run → `MoneyLens QA Backend`** (luồng log realtime từ PowerShell, Maven, Testcontainers và Spring Boot).
- **Khi chạy bằng PowerShell:** Log in trực tiếp ra màn hình terminal hiện tại.

---

## 7. Xử lý sự cố thường gặp

### A. Docker không hoạt động (`Docker Engine is not reachable`)
- Mở **Docker Desktop** và chờ đến khi trạng thái chuyển sang *Engine running*.
- Kiểm tra nhanh trong PowerShell:
  ```powershell
  docker info
  ```
- Sau khi Docker Desktop sẵn sàng, nhấn **Run** lại `MoneyLens QA Backend`.

### B. Port `8082` đã bị chiếm
Launcher **không bao giờ tự động kill tiến trình** đang giữ cổng `8082`:
- **Nếu QA Backend đã chạy sẵn:** Launcher sẽ báo `QA Backend is ALREADY running on port 8082 (PID: ...)` và thoát an toàn để tránh chạy trùng 2 server.
- **Nếu bị tiến trình khác chiếm:** Launcher báo rõ `PID` và tên tiến trình đang giữ cổng `8082`. Kiểm tra và tự tắt tiến trình đó nếu muốn:
  ```powershell
  Get-Process -Id <PID>
  Stop-Process -Id <PID>
  ```

### C. Lỗi JDK 21 không tìm thấy
- Launcher tự tìm JDK 21 trong `JAVA_HOME`, thư mục `.gradle\jdks`, `.jdks`, `Program Files`, và `PATH`.
- Đảm bảo máy có JDK 21 (ví dụ Gradle JDK toolchain trong `C:\Users\<user>\.gradle\jdks\`) hoặc set `JAVA_HOME` trỏ tới JDK 21.
