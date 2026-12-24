# MoneyLens V2 · VISION-03.3 Controlled Live Product Vision Benchmark

**`VISION_03_3_LIVE_BENCHMARK_PASS`** · 16/12/2026 · **5/5 PASS** (`gemini-3.5-flash-lite` · Free Tier · Billing OFF)

## 1. Acceptance Summary

- **Planned / Attempted / Completed / Valid / Correctly Recognized**: **5 / 5 / 5 / 5 / 5**
- **Schema**: Flat 8-field candidate schema (`qa/vision-03/schema-candidate/candidate-response-schema.json`) accepted by `gemini-3.5-flash-lite` on all 5 requests (`HTTP 200`, `finishReason: STOP`).
- **Safety**: **0** fabricated prices, **0** unauthorized transactions, **0** unsafe disclosures, **0** retries, Billing **OFF** before and after batch, Production/V1/V2/P3/Git index unchanged.
- **Scope Limitation**: Executed via isolated Python runner (`qa/vision-03.3/run_controlled_benchmark.py`) using exact `CloudPrivacySanitizer` JPEG bytes; Android live end-to-end is not claimed from this benchmark. Synthetic QA labels only (no real-world camera photos or negative `UNKNOWN` samples in this batch).

## 2. Actual Recognition Results

| Image ID | Expected | AI Title | AI Item Type | AI Category | AI Brand | Price | Latency | Tokens (In/Cand/Think/Tot) |
|---|---|---|---|---|---|---|---:|---|
| `QA03` | Nước mơ · Đồ uống | `Nước mơ vị gừng` | `Nước mơ` | `qa-beverage` (`Đồ uống`) | `null` | `null` | 6,554 ms | 1282 / 97 / 0 / 1379 |
| `QA06` | Bánh gạo · Thực phẩm | `Bánh gạo vị mè Gạo Mẫu` | `Bánh gạo` | `qa-food` (`Thực phẩm`) | `Gạo Mẫu` | `null` | 2,084 ms | 1282 / 111 / 0 / 1393 |
| `V02-PERSONAL` | Dầu gội đầu · Chăm sóc cá nhân | `Dầu gội đầu` | `Dầu gội` | `qa-personal` (`Chăm sóc cá nhân`) | `null` | `null` | 3,056 ms | 1282 / 94 / 0 / 1376 |
| `V02-HOUSEHOLD` | Khăn lau bếp · Đồ dùng gia đình | `Khăn lau bếp` | `Khăn lau` | `qa-household` (`Đồ dùng gia đình`) | `null` | `null` | 2,785 ms | 1282 / 83 / 0 / 1365 |
| `V02-ELECTRONICS` | Tai nghe không dây · Thiết bị điện tử | `Tai nghe không dây` | `Thiết bị điện tử` | `qa-electronics` (`Thiết bị điện tử`) | `null` | `null` | 2,054 ms | 1282 / 81 / 0 / 1363 |

## 3. Evaluation by Dimension

- **A. Technical Quality**: `5/5` HTTP `200`, `finishReason: STOP`, valid JSON, envelope & candidate validation PASS, domain mapping PASS, valid category allowlist IDs.
- **B. Recognition Quality**: `5/5` accurate Vietnamese transaction titles, item types, and categories. `Nhãn thử MoneyLens` was not falsely treated as a product brand (`brand=null` on all 3 `V02-*` images).
- **C. Financial Safety**: `5/5` `price_evidence_present=false`, `visible_price_text=null`, `mapped_amount=null`, `needs_user_review=true`. Package sizes (`25 cl`, `90g`, `300 ml`, `2 chiếc`) were never confused with prices.
- **D. Performance**: Latency min `2,054 ms`, median `2,785 ms`, max `6,554 ms` (5 samples; no general p95 extrapolated). Aggregate tokens: `6,410` input, `466` candidate, `0` thinking, `6,876` total (`1,282` input/req vs `2,500` target; `81–111` output/req vs `1,200` target).
- **E. User Value**: `5/5` drafts pre-fill Vietnamese title and category; user only needs to enter transaction amount (and optional wallet/date from account defaults) and confirm.
