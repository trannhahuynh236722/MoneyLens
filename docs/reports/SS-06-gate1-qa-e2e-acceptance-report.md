# SS-06 Gate 1 — Tuyến QA cô lập và nghiệm thu Smart Snap remote

**Ngày:** 11/12/2026 (Asia/Saigon). **Phạm vi:** Smart Snap remote từ AVD với dữ liệu tổng hợp và provider DISABLED.

## Phán quyết

**PASS trên tuyến QA đã kiểm thử.** AVD đã gửi HTTP thật đến Spring Boot QA. Backend đã ghi vào MariaDB Testcontainers, và AVD đã mở chi tiết remote sau khi dừng tiến trình app. Các phép thử dùng snapshot đã duyệt tổng hợp ở đầu vào repository; màn chi tiết là UI Android thật. Phạm vi này bao gồm xác nhận remote, toàn vẹn tài chính và phục hồi; đánh giá CameraX/OCR với ảnh thực thuộc gate sau.

## Topology và preflight

```mermaid
flowchart LR
    A["MoneyLens_QA_Device / API 37<br/>APK debug QA"] -->|"adb reverse tcp:8082"| B["Spring Boot QA<br/>127.0.0.1:8082"]
    B -->|"JDBC guard · port động 65152"| C["MariaDB Testcontainers 10.4.32"]
    A --> D["Draft journal và Product Memory<br/>storage QA theo accountKey"]
```

- Host chỉ thấy backend QA lắng nghe tại loopback `8082` trong phép kiểm tra. AVD `emulator-5554` chỉ có reverse `8082` cho phiên QA. Không có listener HTTP `8081` trong kiểm tra này.
- `GET /__qa/identity` từ host và AVD trả 200 với `isolated-qa`, provider `DISABLED`, schema `moneylens_qa_3e9d5e72b0f04a63a19abb210a6c4054`, cổng container đã map 65152. AVD gọi `GET /api/transactions` không xác thực và nhận 401. Hoàn tất smoke trước login và transaction writes.
- `-Pmoneylens.isolatedQa=true` chọn chính xác `http://127.0.0.1:8082/` và bỏ task reverse tự động. Negative build với override `http://127.0.0.1:8081/` bị từ chối ngay khi cấu hình Gradle. APK chứa URL 8082 và không chứa URL chính xác 8081 trong DEX. SHA-256 APK host và bản cài khớp `0ac1527d17d52bd83b7e6c2ae4d15fdd9c51530f3d47c4e84f962163bfaee538`.
- Launcher đã từ chối biến môi trường mật khẩu DB thường ở lần thử đầu. Rerun với biến được loại riêng khỏi tiến trình QA, giữ cấu hình host. JDBC guard kiểm tra host, cổng, schema, phiên bản và các cờ integrity trước khi cung cấp connection. Xác minh đọc độc lập trong container trả `10.4.32-MariaDB` và đúng schema QA.
- Runner test-only cố định loopback:8082, bật scan confirm, tắt hybrid/credits, đặt provider `DISABLED` và bật kill switch. Phiên kiểm thử không gọi Gemini và không thay đổi Billing. Không kết nối DB production.

## Schema và triển khai

Tách DDL `snaps` đầy đủ từ fixture integration thành `qa/smart-snap-core.sql` để runner và test scan nạp cùng nguồn. Runner dùng core transactions, wallets/assignments/transfers, migration Phase 1 và migration scan-link chuẩn. Startup và identity xác minh đủ bảy bảng trọng yếu, gồm transaction items, snap-link và scan idempotency. Schema dùng một lần; HTTP QA chỉ kiểm thử tài khoản tổng hợp A=101 và B=202. Hai migration Phase 1 và fixture mới được mở ngoại lệ Git ignore theo đúng đường dẫn để xuất hiện trong working tree khi bàn giao.

## SCAN 04, 05, 09 và 10

| Ca | ID | Bằng chứng HTTP và DB | Ví A |
|---|---:|---|---:|
| SCAN 04 — Basket | 1 | 3 dòng theo thứ tự; dòng 1 giữ đơn giá và thành tiền NULL. Replay cùng khóa trả HTTP 200 và ID 1. DB có 1 link và 1 ledger. | 500.000 → 455.000 ₫; replay giữ 455.000 ₫ |
| SCAN 05 — Receipt | 2 | 2 dòng; dòng 0 có 0,500 kg × 200.000 ₫ = 100.000 ₫. Dòng còn lại 20.000 ₫; giảm giá 5.000 ₫ và VAT cộng thêm 5.000 ₫. API tính 120.000 ₫, lưu 115.000 ₫ và trả `CONFIRMED_TOTAL_DIFFERS`. | 455.000 → 340.000 ₫ |
| SCAN 09 — Readback | 1, 2 | Sau `am force-stop`, tiến trình instrumentation mới đọc GET 200 của A, GET 404 của B và mở `RemoteTransactionDetailScreen` bằng cùng ID. DB xác nhận header, items, assignment, link và ledger theo từng ID. | Đọc lại không đổi ví |
| SCAN 10 — Mất trước gửi và mất response | 3 | Fault injection trước dispatch: ví và số request tới mạng không tăng. Retry thật nhận 201 từ backend nhưng interceptor bỏ response trước khi repository đọc. Sau force-stop, journal là `OUTCOME_UNKNOWN`; retry cùng khóa nhận replay, cùng ID và một ledger. | 340.000 → 330.000 ₫ lúc commit; replay giữ nguyên |
| SCAN 10 — Media finalize lỗi | 4 | Thiếu file nguồn tạo `MEDIA_FINALIZATION_PENDING`. Có file nguồn thì hoàn tất trên repository mới, bộ đếm POST không tăng. DB có một header, link, assignment và ledger. | 330.000 → 320.000 ₫ một lần |
| Phase F — Price Memory lỗi ghi sau commit | 5 | Chặn file tạm Price Memory trong storage QA. Giao dịch vẫn commit, log ghi nhận 1 lỗi học giá, số quan sát không tăng. Chưa xác minh cơ chế backfill cho lần ghi lỗi này. | 320.000 → 310.000 ₫ |

Truy vấn container chọn theo đúng mapping từ identity và dùng transaction SQL chỉ đọc. Tổng cộng 5 giao dịch được chủ động xác nhận, 14 dòng item, 5 liên kết Snap, 5 assignment và 5 dòng idempotency. Số dư DB tính lại cho ví A #1001 là **310.000 ₫**. Ví B #2001 giữ **300.000 ₫**, 0 assignment.

## Price Memory, riêng tư và phục hồi

- Basket đầu tạo 1 quan sát cho giá hợp lệ. Dòng giá null và giá tham khảo đều không tạo quan sát. Receipt thêm 2 quan sát. Media commit và recovery sau restart mỗi ca thêm 1 quan sát hợp lệ. Cuối ca, A có 5 quan sát còn B có 0.
- Test dùng storage cô lập theo mỗi run, journal thật, Retrofit/HTTP thật và lưu trữ tệp hiện có. Fault injection dùng interceptor để mô phỏng mất response sau commit và lỗi trước dispatch; không dùng fake API cho các đường E2E chính.
- `MEDIA_FINALIZATION_PENDING` không gửi lại POST. Ca lỗi ghi Price Memory chỉ chứng minh log và giữ giao dịch, chưa chứng minh có thể phục hồi quan sát thiếu.
- Không xuất JWT, khóa, mật khẩu hay dữ liệu cá nhân vào báo cáo.

## Kiểm thử

| Bộ | Kết quả |
|---|---:|
| Backend Testcontainers — scan confirm 7, transactions/items 18, wallet balance 5, transaction idempotency 22 | 52 qua, 0 lỗi, 0 bỏ qua |
| Android JVM — confirm repository 9, Advanced Price Memory 4 | 13 qua, 0 lỗi, 0 bỏ qua |
| Android AVD live — read-only preflight, confirm/fault injection, restart/readback | 3 qua |
| Android AVD regression — Transaction Items Detail và Advanced Price History | 2 qua |

[Ảnh Smart Basket remote #1](../../qa/ss06-gate1/basket-remote.png) · [Ảnh Smart Receipt remote #2](../../qa/ss06-gate1/receipt-remote.png)

## Git trước và sau

Branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Baseline trước Gate 1 có 63 ` M`, 2 `A `, 13 `AM` và 789 `??`. Diff staged có 15 file và +710 dòng. Diff unstaged có 76 file, +14.783 / −1.977 dòng. Không thay đổi index.

Các tệp Gate 1 sửa gồm `.gitignore`, `app/build.gradle.kts`, `QaFinanceServerRunner.java`, `FinanceQaSchemaSupport.java` và `SmartSnapScanTransactionMariaDbIntegrationTest.java`. Tệp mới gồm fixture `smart-snap-core.sql`, `SmartSnapGate1QaTest.kt`, báo cáo này và hai ảnh QA. Hai file SQL Phase 1 đã tồn tại trước Gate 1, chỉ thay đổi khả năng hiển thị của Git.

## Backlog và điểm dừng

- Kiểm thử pipeline camera/AI bằng ảnh Việt Nam thực và thiết bị vật lý ở gate được phê duyệt tiếp theo.
- Xem xét cơ chế phục hồi lần ghi Price Memory bị mất sau commit. Gate 1 đã phát hiện và cô lập lỗi; giao dịch, ví và lịch sử cũ không hỏng.
- Kiểm thử media với nguồn ảnh thực và kịch bản kill riêng tại trạng thái media pending nếu cần nghiệm thu đa giai đoạn sâu hơn. Gate này đã thử retry media không thêm POST, và kill/restart tại trạng thái mất response.
- Dừng tại Gate 1, chờ chủ dự án nghiệm thu.


## Xác minh cuối

Git status sau Gate 1 có 63 ` M`, 2 `A `, 13 `AM` và 796 `??`. Diff staged vẫn 15 file và +710 dòng. Diff unstaged có 76 file, +14.793 / −1.977 dòng. Chênh lệch 7 tệp untracked gồm 5 tệp mới và 2 migration Phase 1 có sẵn vừa được bỏ ignore theo đường dẫn.
Sau khi lưu bằng chứng, đã dừng launcher QA. Không còn listener 8082 hoặc container QA chạy với mapping 65152.
