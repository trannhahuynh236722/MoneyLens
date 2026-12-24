# MoneyLens V2 · VISION-03.5A Dataset Audit

## 1. P.4A Inventory Summary
- **Total representations**: `147` (122 JPEG, 20 WebP, 5 PNG) -> **`78` distinct SHA-256**.
- **Breakdown by provenance**:
  - `DOWNLOADER_REPORT_HASH_MATCH`: **20** Vietnamese product packshots (`Vinamilk`, `TH true MILK`, `Hảo Hảo`, `Omachi`, `Coca-Cola`, `C2`, `Aquafina`, `G7`, `Oreo`, `Clear`, `Sunlight`, `Vikoda`). `rights=UNVERIFIED`, `owner_approval_status=PENDING`.
  - `OWNER_PHONE_CAMERA` / `REAL16_MANIFEST_HASH_MATCH`: **17** originals (`18` original/normalized hashes + `17` thumbnails; `16` match `GroceryStoreDataset` hashes, `1` Pepsi packshot-like `img_7f0d823840db`). All `approvals=PENDING`.
  - `INTERNAL_SYNTHETIC_MANIFEST`: **6** synthetic QA images (excluded).
  - `REVIEW_PENDING`: **1** `contact_sheet_real16.png` (excluded).

## 2. Benchmark Selection & Coverage (14 / 20)

| Group | Target | Selected | Missing | Selected Asset IDs |
|---|---:|---:|---:|---|
| `FOOD` | 4 | 4 | 0 | `RW-FOOD-01` (`A0006`), `RW-FOOD-02` (`A0007`), `RW-FOOD-03` (`A0015`), `RW-FOOD-04` (`A0049`) |
| `BEVERAGE` | 4 | 4 | 0 | `RW-BEV-01` (`A0001`), `RW-BEV-02` (`A0004`), `RW-BEV-03` (`A0012`), `RW-BEV-04` (`A0013`) |
| `PERSONAL` | 3 | 2 | 1 | `RW-PER-01` (`A0017`), `RW-PER-02` (`A0018`) |
| `HOUSEHOLD` | 3 | 1 | 2 | `RW-HOU-01` (`A0019`) |
| `ELECTRONICS` | 2 | 0 | 2 | *(none in P.4A dataset)* |
| `CHALLENGE` | 2 | 2 | 0 | `RW-CHL-01` (`A0010`), `RW-CHL-02` (`A0020`) |
| `UNKNOWN` | 2 | 1 | 1 | `RW-UNK-01` (`A0048`) |
| **Total** | **20** | **14** | **6** | **14 selected, 6 missing** |

## 3. Owner Action Required
1. Supply **6** owner-captured photos in Vietnam: `1 PERSONAL` (non-Clear), `2 HOUSEHOLD` (non-Sunlight), `2 ELECTRONICS`, `1 UNKNOWN` (clean non-product object/scene, no PII/QR/IDs).
2. Confirm `owner_approval_status` (rights & privacy) for the selected candidates before any `VISION-03.5B` live dispatch.
