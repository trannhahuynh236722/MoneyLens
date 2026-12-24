# MoneyLens Smart Snap — Bộ đánh giá sản phẩm (SS-03 V2.1)

## 1. Quy tắc dữ liệu & Quyền riêng tư
- Manifest [ss03-v2-1-product-eval-manifest.json](file:///D:/doan2/docs/evaluation/ss03-v2-1-product-eval-manifest.json) chỉ chứa **24 mẫu sản phẩm bán lẻ công khai, không nhạy cảm** tại Việt Nam (sữa, nước giải khát, mì gói, đồ dùng gia đình).
- **Tuyệt đối không** đưa hóa đơn cá nhân, CCCD/CMND, thẻ ngân hàng, mã VietQR, số điện thoại, email hay ảnh riêng tư của người dùng vào bộ kiểm thử hoặc gửi ra Cloud.

## 2. Cấu trúc phân nhóm (24 mẫu)
- **`KNOWN_IN_MEMORY` (8 mẫu):** Sản phẩm đã từng được người dùng xác nhận trong `ProductMemoryRepository`. Kiểm tra khả năng nhận diện lặp lại nhanh trên thiết bị, giữ đúng giá lịch sử theo dung tích/hương vị và **tránh gọi AI Cloud** (`8/8` cloud calls avoided).
- **`UNSEEN_NEW_PRODUCT` (16 mẫu):** Sản phẩm mới chưa có trong bộ nhớ, bao gồm:
  - Nhãn hiệu Việt Nam (`Vinamilk`, `TH True Milk`, `Omachi`, `Không Độ`, `Chin-su`, `Oishi`, `Probi`, `Highlands`, `Sunlight`).
  - Văn bản rõ vs văn bản rất ít / logo cách điệu (`180ml`, `75g`, `80g`).
  - **Cùng thương hiệu khác dung tích / khối lượng:** `Vinamilk 180ml` vs `1L`, `TH True Milk 180ml` vs `1L`, `Omachi 80g` vs `117g`, `Lay's 80g` vs `150g`, `Coca-Cola 320ml` vs `1.5L`.
  - **Cùng thương hiệu khác hương vị:** `Ít đường` vs `Không đường`, `Tôm chua cay` vs `Xốt bò hầm`, `Tảo Biển` vs `Vị Tự Nhiên`, `Nguyên Bản` vs `Zero Sugar`.
  - Góc chụp nghiêng / mất một phần chữ (`angled_partial_shot`).
  - Mã vạch đọc được (`readable_barcode`) vs không đọc được (`unreadable_barcode`).

## 3. 4 Pipeline đánh giá trong `HybridEvaluationRunner`
1. `QUICK_SCAN_ONLY`: Chỉ chạy ML Kit / parser cục bộ.
2. `QUICK_SCAN_PLUS_PRODUCT_MEMORY`: Quick Scan + đối chiếu `ProductMemoryRepository` trên thiết bị.
3. `HYBRID_GEMINI_FLASH_LITE`: Định tuyến Hybrid với model chính `gemini-3.5-flash-lite`.
4. `HYBRID_GEMINI_FLASH`: Định tuyến Hybrid với model dự phòng/so sánh `gemini-3.8-flash`.

## 4. Chính sách chống báo cáo độ chính xác giả (Anti-Fake Accuracy Policy)
- Mặc định khi chưa phê duyệt smoke test Gemini thật, [`PendingRealGeminiEvaluationAdapter`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridEvaluationRunner.kt#L35-L42) gắn trạng thái **`PENDING_REAL_PROVIDER`**.
- [`SimulatedHarnessContractAdapter`](file:///D:/doan2/app/src/main/java/com/moneylens/app/data/smartsnap/HybridEvaluationRunner.kt#L48-L55) chỉ dùng để kiểm tra hợp đồng `SmartResultFusion` trong CI với nhãn `SIMULATED_HARNESS_CONTRACT_CHECK`, **không bao giờ được báo cáo là độ chính xác của Google Gemini thật**.
