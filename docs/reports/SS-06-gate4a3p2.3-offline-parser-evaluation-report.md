# SS-06 Gate 4A.3-P.2.3 · Offline parser evaluation

**OFFLINE_EVALUATION_COMPLETE** for the locked screenshot and synthetic cohorts. The physical attempt and independent holdout remain unverified.

## Provenance and actual execution

- **S** contains two text-only records from owner evidence. S01 has the four quoted Purité OCR lines. S02 contains the observed single OCR line `NIVEA`. They have no verified UUID, bounding box or camera hash.
- **F** contains 36 synthetic layouts across eight groups, with explicit OCR lines, geometry, expected role/abstention and ground-truth labels. F05/F06 share tokens and differ in layout, and F27/F28 exercise spelling and role risks using independent synthetic inputs. None of the boxes came from a physical test.
- **E** has 0 selected inputs. The prior Gate 4A.2 artifacts are development/regression evidence. Its saved candidate boxes are downstream of role analysis, and this gate did not reuse them as a canonical pre-parser snapshot. No new images or holdout claims.
- SHA-256 locked the two input files and expected fields before Gradle ran. The JVM harness checks those digests and the expected fields. V1 received the original text order. V2 received the paired spatial representation and dimensions from the same synthetic row. Neither used Memory, labeler, detector, barcode or Cloud. JSON records per-parser input hashes and actual outputs. V1 ran 38/38 eligible, V2 36/36 geometry-eligible. No latency estimate was collected.

## Synthetic results

| Metric | V1 | V2 |
|---|---:|---:|
| Brand coverage on eligible fields | 5/19 | 15/19 |
| Brand exact and normalized recall | 4/19 | 14/19 |
| Brand precision across emitted brands | 4/5 | 14/16 |
| Name exact recall | 9/26 | 26/26 |
| Name precision across emitted names | 9/34 | 26/27 |
| Variant exact recall | 0/4 | 4/4 |
| Package size exact recall | 24/24 | 24/24 |
| Correct name abstention on expected-null inputs | 2/10 | 9/10 |
| Full brand + name exact | 1/19 | 14/19 |
| Full multi-line brand emitted where recoverable in fixture | 0/5 | 0/5 |
| Descriptor selected as name | 7/7 | 0/7 |
| Identity assignment on negative fixtures | 1/3 | 0/3 |
| Review policy matches expected synthetic state | Unsupported | 34/36 |
| Price assigned without evidence | 0/36 | Unsupported |

Coverage counts emitted values among eligible ground-truth fields. Precision includes emitted values on expected-null inputs. Recall counts correct fields among recoverable labels. Exact size compares the displayed string. Spaces and Vietnamese diacritics are normalized only for the diagnostic brand recall. A zero denominator in JSON means ineligible. Separate product line and descriptor fields and numeric confidence are unsupported by both pure parser outputs. V2 exposes semantic candidate roles. V1 exposes unresolved title candidates. Price and confirmation policies cannot be compared where the API lacks those fields.

V2 rejects promotional lines through semantic role rules and uses panel geometry around a unique product name. Unknown brands based on layout require a unique brand-shaped candidate, a recognized name and package size. Several aligned brand fragments therefore do not become a full brand, even when V2 preserves them as candidates. V2 emitted 2 incorrect brands from 16 predictions. An improvement in single-line role handling does not establish better multi-line classification.

## Purité and NIVEA

V1 actual S01 returned **PREMIUM PERFUME**, null brand, null variant, null size and null price. It retained **PURITÉ**, **DE PROVENCE**, and **SHO3THUNDERARNS** as unresolved. The current scorer rewards letter count and early candidates, with no descriptor-role test. Historical formula scores 36, 40 and 44 are source-level calculations, never runtime telemetry. V2 screenshot status is `GEOMETRY_UNAVAILABLE`. No physical confirmation state is inferred from pure parser output.

V1 S02 selected NIVEA as name with null brand. In synthetic F27 it selected NIYEA unchanged and retained Cheme. In F28 it selected NIVEA and retained Creme. V1 brand and price stayed null across F27/F28. These runs do not combine historical physical attempts.

## Failure taxonomy and architecture

The failure CSV maps field mismatches and unsupported spatial replay to fixture ID, actual value, expected value, method, mitigation and regression risk. The clearest bottleneck here is semantic role assignment and cross-line grouping. These measurements do not isolate physical OCR or ROI quality. Compare four architecture options in [architecture-options.md](../../qa/ss06-gate4a3p2.3/architecture-options.md). For P.3, first evaluate grouped brand candidates and descriptor/name separation in shadow mode using V2 geometry. Use a shared semantic evidence layer only after verifying the candidate evidence across Quick Scan and Basket ROI paths. Maintain abstention and V1 routing until separately reviewed.
