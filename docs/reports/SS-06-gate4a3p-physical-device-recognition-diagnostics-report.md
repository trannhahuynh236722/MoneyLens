# SS-06 Gate 4A.3-P · NIVEA Creme physical-device diagnostics

## Executive summary

**BLOCKED_ORIGINAL_TEST_IMAGE_UNAVAILABLE.** Read-only inspection confirmed a V1 brand-attribution weakness and a misleading OCR-preview label in the source. Neither establishes that the physical attempt failed at that exact stage. No original photo, normalized ROI, OCR box dump, detector trace or attempt ID was recovered. Gate 4A.3 remains BLOCKED for its separate dataset and benchmark requirements.

## Evidence inventory

- Owner-reported ground truth: brand NIVEA, product line Creme, full identity NIVEA Creme. Price and pack size unknown. The owner reports low confidence, confirmation required, and no confirmed transaction.
- Separate screenshot descriptions: OCR panel `NIVEA`; generic labels `Hand, Nail`; name alternatives `NIVEA/NIYEA` and brand alternatives `Creme/Cheme`. No attempt IDs or timestamps linking these observations. Kept as separate observations.
- ADB read-only: physical device reported `V2022`, serial `c2c7dab2`, API 31. Installed package `com.moneylens.app` version 1.0/code 1, debuggable/test-only, last update reported 2026-12-14 14:22:32. No PID returned. The package metadata does not map the installed binary to a unique source revision.
- Repository search found no NIVEA-named capture. Device paths `cache/gate4a3p`, `cache/ss06-gate4a3p` and `files/qa/ss06-gate4a3p` returned no such directory. No uniquely identified QA draft or capture path was supplied. General capture storage and other account drafts were left untouched. The filtered ADB event-buffer query returned 0 matching MoneyLens process lifecycle entries. With no current app PID, there was no safely attributable recognition log or session ID to collect. The zero count applies only to the bounded query and does not imply the app never ran.
- Recovered **0 original images** and **0 correlated attempts**. Hash, size, format, EXIF and actual rotation are unavailable for every requested image artifact. No substitute image was used.

## Camera, OCR and image labeling

CameraX `CameraScreen` builds `ImageCapture` with the flash setting and saves a JPEG through `captureReceiptPhoto`. It does not pin dimensions at that call site. Review decodes a sampled preview, applies EXIF and the user's rotation, then maps the drag against the displayed bitmap bounds with normalized coordinates. Quick Scan separately decodes and applies EXIF plus the same requested rotation, with a 1,600 px analysis bound. Actual capture dimensions, preview/analysis aspect agreement and rotation are unverified for this attempt. [Capture](../../app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt#L730) · [ROI UI](../../app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L1586) · [Preprocessing](../../app/src/main/java/com/moneylens/app/data/smartsnap/ImagePreprocessor.kt#L40)

Manual ROI takes priority; otherwise Detector V2 supplies a crop only for a unique detection. Source defaults are bundled detector V2, 320×320 input, score threshold 0.35 and NMS IoU 0.45. `cropProductPixels` floors/ceils edges and clamps them to the bitmap without explicit padding. Product OCR receives the grayscale/contrast-enhanced ROI, while barcode, generic image labeling and visual embedding receive its color counterpart. This flow does not send the full frame to labeling when a smaller selected crop is applied. A full-size ROI or an ROI that includes a hand can still produce those generic labels. The historical label and its crop cannot be paired. [Detector](../../app/src/main/java/com/moneylens/app/data/smartsnap/LiteRtProductObjectDetector.kt#L26) · [Crop](../../app/src/main/java/com/moneylens/app/data/smartsnap/ProductRoiEvidence.kt#L23) · [Quick Scan](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L297)

OCR uses ML Kit Latin DEFAULT_OPTIONS on the already oriented bitmap with input rotation 0. Boxes are collected and sorted by top bucket and left, then flattened into text. Per-block confidence and boxes are not persisted by this normal product path. The direct OCR string is stored as `productRawOcr`; the UI button labeled “Xem văn bản gốc từ ảnh” instead displays `rawOcrPreview`, built after ROI/receipt checks and text filtering. Thus “NIVEA” in this panel does not establish whether raw OCR saw Creme. The labeler uses the default generic model with threshold 0.55 and renders labels separately. Neither `Hand` nor `Nail` is a verified retail identity. [OCR and labeling](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L42) · [OCR panel](../../app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L1162)

## Parser, confidence and UI consistency

- **V1 is the default.** It scores plausible title lines by character composition and order; when its brand lookup misses it may take the second plausible title line as the brand. With `NIVEA` then `Creme` as separate eligible lines, this path can propose NIVEA as name and Creme as brand. This is a source-level deduction, not a replay. The parser returns the selected OCR title string; no NIVEA → NIYEA substitution was found on that path. OCR spelling, another attempt, a saved/edit field or Memory remain possible for the reported NIYEA.
- **V2 is opt-in in `QuickScanEngine.compareProductLayout`.** It classifies spatial evidence and can abstain or return NEEDS_CONFIRMATION. It does not establish that these sparse NIVEA strings would yield a correct identity. There was no physical V2 run.
- `HybridRecognitionEngine.assessLocal` reparses the filtered OCR preview and can use matching account-scoped Memory. Without a matching Memory item or name plus barcode it does not mark generic labels alone IDENTIFIED. The reviewed Cloud branch is separate, guarded by login and ROI checks, and strips visible price evidence before fusion. No Cloud branch ran in this investigation.
- UI brand chip reads `productBrand` directly. The editable title derives from `extractedTitle`; reanalysis applies one merged draft and preserves explicit user edits. The visible title can therefore represent different provenance from the current OCR. The local scan runs in a keyed `LaunchedEffect` and the separate Cloud callback checks login and ROI. No stale callback or name/brand swap was proven. Attempt-level evidence is needed to confirm consistency across the reported screenshots. [Parser V1](../../app/src/main/java/com/moneylens/app/data/smartsnap/ProductScanParser.kt#L154) · [V2 entry](../../app/src/main/java/com/moneylens/app/data/smartsnap/QuickScanEngine.kt#L232) · [Hybrid](../../app/src/main/java/com/moneylens/app/data/smartsnap/HybridRecognitionEngine.kt#L79) · [UI merge](../../app/src/main/java/com/moneylens/app/ui/screens/camera/ReceiptReviewScreen.kt#L350)

## Root cause classification and fix priorities

| Category | Finding and confidence | Next action |
|---|---|---|
| R5 | High confidence in source mechanism. V1 can assign a product line as brand on dictionary miss. Physical attribution unverified. | Remove positional brand promotion in a separate approved change. Preserve alternate role candidates and require corroboration. |
| R7 | High confidence in source provenance defect. “Original text” label reads filtered input. Stale UI state unproven. | Distinguish raw OCR, filtered input, user edit and Memory. Add a per-attempt ID linking stage results and discard callbacks with stale IDs. |
| R1/R2/R3/R4 | Unverified hypotheses. Missing original, transform parameters and session-specific outputs prevent determining camera loss, ROI loss, OCR miss or contaminated label input. | Capture a private QA trace linking original SHA-256, EXIF, ROI and OCR/labeler input hashes. Compare full frame and selected ROI, then enhanced vs color using identical pixels for both parsers. |
| R6 | No safety regression demonstrated in the reported attempt. Physical state not independently verified. | Retain confirmation, null price and account scope. Add assertions for evidence provenance before changing recognition behavior. |
| R8 | Confirmed evidence gap. | Recover the original and uniquely identify the attempt, or ask owner to approve a separately labeled new physical test. |

## Verification and handoff

- Existing targeted JVM suites **30/30 PASS**, 0 failures, 0 skips. Filters covered ProductLayoutParser, Product Focus/Visual Memory, Quick Scan, Hybrid/Fusion and Product Memory. No instrumented OCR, AVD or physical replay ran. Phase 3's full/ROI, enhanced/color and V1/V2 matrix was not run.
- No application source, defaults, model, Git index/history, device app data, Admin Web, or database changes. No APK install or transaction. **0 Gemini requests, 0 external AI requests and 0 Cloud uploads**.
- Stop at diagnostics. The next implementation proposal is attempt-scoped provenance and conservative brand extraction, after owner approval. A new physical test requires separate owner approval.

[Trace CSV](../../qa/ss06-gate4a3p/recognition-trace.csv) · [Per-stage evidence](../../qa/ss06-gate4a3p/per-stage-evidence.json) · [Git before/after](../../qa/ss06-gate4a3p/git-state-before-after.txt)
