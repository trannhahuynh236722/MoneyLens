# SS-06 Gate 4A.3-P.2 · Physical recognition trace analysis

**BLOCKED_TRACE_UNAVAILABLE.** Both read-only `adb devices -l` checks returned an empty device list. The installed APK, physical device serial/model and app-private QA directory could not be inspected. This establishes that the trace was unavailable to this audit. Whether the app saved it remains unknown.

## Evidence inventory and attempt correlation

- Owner supplied the Quick Scan OCR and UI observations and a separate Smart Basket observation. Quick Scan reportedly showed the same four lines as raw OCR and parser input: `PURITÉ`, `DE PROVENCE`, `PREMIUM PERFUME`, `SHO3THUNDERARNS`. The UI showed `PREMIUM PERFUME` as name, blank brand, the other three lines as unresolved, `Tableware` as a generic label, unknown price, low confidence and confirmation required.
- Read the [P.1 implementation report](SS-06-gate4a3p1-recognition-provenance-parser-hardening-report.md) and [P.1.1 forensic audit](SS-06-gate4a3p1.1-git-index-forensic-audit.md). P.1 describes an explicit opt-in debug action and storage in `noBackupFilesDir/product-recognition-qa/`. A successful app build/run notification supplies no trace UUID or installed APK identity.
- No trace was recovered. UUID, timestamp, schema validation, image digest, orientation, ROI source/coordinates, preprocessing hashes, OCR blocks/lines, label input hash and scores, per-field parser and Hybrid results, and UI provenance remain unverified. No capture was recovered or copied. No private evidence files were created.
- The Quick Scan observations are consistent with current V1 code, but cannot prove same-attempt association between OCR, parser and UI. Smart Basket has no attempt linkage to the quoted Quick Scan text.

## Source-backed findings

| Area | Finding | Physical attempt limitation |
|---|---|---|
| V1 brand | `ProductScanParser.parse` flattens lines for attribute lookup. `detectBrand` uses the existing dictionary. It has no geometry-based brand grouping or positional fallback. The supplied brand strings do not match that lookup. A blank brand and unresolved lines are expected from the supplied text. | Installed build and actual parser input were unverified. |
| V1 name | `scoreTitleLine` adds twice the letter count and a line-order bonus, then subtracts digits. On the quoted candidate order, `PREMIUM PERFUME` scores 44, `DE PROVENCE` 40 and `PURITÉ` 36. The rule rewards the longer descriptor and has no semantic exclusion for it. | This is a source calculation using owner-provided text. No parser replay ran. |
| Layout and V2 | `ProductLayoutParser` classifies OCR lines and uses bounding boxes for panel adjacency. Its current role classifier uses explicit brand markers and dictionary evidence among its rules. Geometry could support a combined brand candidate through alignment, vertical gap, size and panel consistency. Two adjacent text strings alone are insufficient to establish the brand role. | Without verified boxes and dimensions, no valid V1/V2 comparison can be made for brand, grouping, name, variant, unresolved candidates, false attribution or confirmation. |
| ROI and labeling | The Product branch of `QuickScanEngine` sends the color product crop to the labeler and the enhanced product crop to OCR when ROI is available. V1 does not use generic labels to choose the name or brand. Quick Scan and Hybrid pass generic labels to `CategorySuggestionEngine`. Current category rules contain no literal `TABLEWARE` match term. | `Tableware` alone cannot establish crop contamination or how any category was chosen in the physical attempt. The actual pixels, ROI and label scores were unavailable. |
| OCR quality | The fourth supplied line is ambiguous. | The original pixels and per-line geometry are absent, so the intended text and any concentration of errors in small or stylized type remain unknown. |
| Basket isolation | `SmartBasketEngine` detects and ranks regions using full-frame spatial OCR, then crops each ranked ROI and runs crop-level OCR, V1 and optional Memory. It carries a detection score separately from recognition evidence. | The reported 36% has no verified relationship to Quick Scan confidence. The specific Basket crop, displayed score source and spelling difference are uncorrelated. |

Source locations under `app/src/main/java/com/moneylens/app/data/smartsnap/` include `ProductScanParser.kt` (parse, detectBrand, scoreTitleLine), `ProductLayoutParser.kt` (classifyText, panelAround), `QuickScanEngine.kt` (Product OCR and labeling), `HybridRecognitionEngine.kt` (local assessment), `CategorySuggestionEngine.kt` (suggest) and `SmartBasketEngine.kt` (per-region recognition).

## Git before and after

`D:/doan2`, branch `main`. Both snapshots match. The second snapshot was taken immediately before creating this report.

| Check | Before and after |
|---|---|
| HEAD | `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` |
| Staged binary diff Git hash | `8677c8c0665dde380443d5b0d77be46d384e3430` |
| Full porcelain v1 with untracked files Git hash | `0bd81c770857861ea743cd7d6f93d99080e4abef` |

Git hashes use the CMD stream piped to `git hash-object --stdin`. The report is the only workspace file created.

## Safety and next steps

Zero Gemini requests, external AI requests, uploads, APK installations, new physical scans, transactions and database operations. Source, index, Git history, Billing and parser defaults were untouched.

1. With owner approval, continue evidence collection from the connected original phone. Identify the installed package and inspect the app-private QA directory. Correlate by UUID, timestamp and OCR content. Recover original capture only with a unique match and identical SHA-256.
2. Once evidence is available, compare V1 and V2 from the same OCR lines and geometry. Evaluate multi-line brand candidates and descriptor rejection while retaining confirmation for ambiguous roles.
3. For a later implementation gate, make category evidence from generic labels independently auditable and link Basket ROI, detection and recognition evidence per item. Preserve unknown price and current confirmation safeguards.
