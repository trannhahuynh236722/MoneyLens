# SS-06 Gate 4A.3-P.4A · Real-world dataset preparation

## 1. Executive summary

**BLOCKED_GROUND_TRUTH_OR_PROVENANCE.** The audit located 147 decodable image representations, including archives, with 78 distinct SHA-256 values. The available assets support development review. Zero images qualify for scoring, zero have owner-approved ground truth, and zero are locked into a holdout or workflow smoke.

## 2. Initial repository state

D:/doan2 on main at 6fa0c673a9c8b080896b7be52f37f2c0741c8f4b. The staged patch fingerprint was b147b53f22a5fa57848d5571b3c508cd5a126caf and the index entry fingerprint was 0396bf3995b8e3cbaaa63d797e73c71659b50bb0. The preflight records existing staged and working-tree changes.

## 3. Frozen parser verification

V1, V2 and P3 matched P.3.1 source hashes. The handoff check also matched the preflight hashes of protected main source, runtime configuration, Hybrid QA and historical artifacts across 268 files. The R, N and S input bytes matched both historical dataset locks.

## 4. Dataset discovery

The authorized private downloader run contains 20 loose images and 20 ZIP image members. The documented repository image tree contains 85 loose images and 16 ZIP image members. Six additional repository images are internal synthetic QA crops. Private incoming, dataset, product, gallery, receipts, barcode, basket and negatives folders were absent. No image assets were found in the relevant P.3 QA artifact folders.

## 5. Dataset provenance

Twenty distinct packshots matched the downloader report by SHA-256. Sixteen distinct files matched the legacy Real16 manifest. The draft intake lists 17 owner-phone-camera originals, which appear across 18 distinct original/normalized hashes and 17 thumbnail hashes. Six distinct synthetic QA assets have internal provenance. One additional distinct legacy asset still needs provenance and purpose review. The sanitized exposure audit records the available evidence.

## 6. Image integrity

Pillow verified headers and decoded pixel data for all 147 representations. Formats were 122 JPEG, 20 WebP and 5 PNG. The audit recorded raw dimensions, format, file byte count, orientation and SHA-256. A separate pass reread and matched all 147 hashes. No decode-invalid files were found.

## 7. Image quality

A private contact-sheet review covered all 20 downloaded packshots. It found common catalog views, angled cartons, a partly cropped can wordmark, reflective metal, retail text overlays and a promotional composite. These observations support challenge tagging, while full-size text legibility and SKU-level review remain pending. Legacy imagery had decoder and metadata checks only. Difficult valid images were preserved by reference.

## 8. Exact duplicate audit

The 147 representations reduced to 78 byte identities. There were 37 groups with repeated SHA-256 and 69 redundant representations, including ZIP copies and historical copies. Exact copies are identified in the inventory and excluded from unique manifest entries.

## 9. Near-duplicate audit

Orientation-adjusted 64-bit difference hashes with Hamming distance at most 5 flagged 66 pairs in 18 connected candidate groups. The candidate groups are screening results. A reviewer must adjudicate visual duplicates, shared backgrounds and other derivative relationships before any split is locked. The 17 historical thumbnail paths and normalized hashes were separately associated with original capture lineages.

## 10. Development exposure audit

Downloader assets remain staff-reviewed development candidates. Real16 assets already participated in the historical evaluation. The synthetic crops keep their historical internal QA scope. Prior exposure of draft camera positives requires confirmation, and copies and derivatives inherit the original capture's eligibility. No historically exposed asset entered independent scoring.

## 11. SKU and packaging review

The 20 packshots cover 12 downloader target families. This is neither a count of verified exact SKUs nor a count of independent camera samples. Contact-sheet variations include different packaging within the same brand, brand spans partially outside the frame, and separate retail overlays. Exact identity, package size and variant are pending. P006, P007, P011 and P012 have one downloaded image each.

## 12. Dataset split

The development/reference manifest lists 78 unique byte identities, including derivatives, synthetic assets and development candidates pending review. It is an inventory, with no permission to score. Q, B, X and M each have zero approved assets. No decode-invalid originals required quarantine. Unknown provenance continues to block reuse even when the asset is visible in the audit.

## 13. Quick Scan dataset

Target 32 positive independent captures. Available candidates include 17 historical camera originals in the draft ledger and 20 downloaded packshots for development review. There are 0 eligible and 0 locked Quick Scan holdout images. No sample is approved for the initial smoke.

## 14. Smart Basket dataset

Target six positive multi-product scenes. There are 0 approved scenes and 0 annotated instances. The instance schema preserves separate IDs for repeated SKUs and original-image geometry. A later, separately approved Basket adapter must produce region, crop and OCR provenance. Quick Scan trace results are not Basket evidence.

## 15. Negative controls

Target four reviewed no-product or ambiguous controls. Eligible and locked counts are zero. No negative identity safety rate has been measured.

## 16. Product Memory Gallery isolation

Existing Real16 reference/query folders were audited as legacy assets. No Gallery candidate was approved or seeded. Future gallery/query separation applies to the SKU, source capture, crops, thumbnails and archive copies.

## 17. Ground truth preparation

The annotation policy separates L1 actual identity, L2 visible and OCR-recoverable evidence, and L3 parser interpretation. All 17 owner-camera draft labels require review and their privacy flag is false. No scoreable label is approved. Actual price stays unknown in the preparation record.

## 18. Brand span annotations

The prepared schema captures exact visible brand lines, reading order, actual OCR IDs when present, and independent descriptor, slogan and competing-wordmark roles. No real OCR geometry or accepted spans were fabricated. Existing NIVEA and Purité screenshot-derived records remain historical and text-only.

## 19. Rights and privacy review

Downloader metadata associates source pages and references with byte hashes while retaining an unverified rights status. The old draft privacy flag remains false. Synthetic provenance is documented for six assets. Source filenames, raw paths, URLs and packshot contact sheet remain in the private workspace. The repository contains only sanitized artifacts.

## 20. Dataset lock

The readiness snapshot hashes the manifest, sanitized audit, annotation contract and scoring proposal. The private snapshot additionally refers to original hashes and private inventory. Locked development and holdout counts are zero. Before scored evaluation, owner approval must freeze actual images, identity, eligibility, lineage checks, pipeline and metric denominators.

## 21. Proposed benchmark metrics

The scoring contract defines brand, name, variant and size, exact groups and semantic brand roles, abstention, unsupported identity, OCR CER/WER, ROI matching and Basket distinct-instance counts. It distinguishes scorable denominator, attempts, failure coverage and unavailable inputs. Every real-world metric is NOT_RUN.

## 22. Acceptance targets

Proposed Quick Scan thresholds are at least 85% brand recall, 95% brand precision, 85% name recall and 80% multi-line brand-role recall, with descriptor-as-name at most 5%. Negative identity, inferred price, edit overwrite and shadow production mutation targets are zero. Basket thresholds wait for a reviewed detector baseline. Report counts with every percentage and flag inadequate sample diversity.

## 23. Trace ingestion readiness

The contract follows the P.3.1 PARSER.evidence.threeWayComparisonV1 extension, SHA-256 and Gson stage serialization. It checks UUID and attempt consistency, stage ordering, evidence references, canonical fingerprints, parser representation hashes where available and exact original-image linkage. A complete comparison can live in a valid partial trace. No Android export or executable ingestion test was run.

## 24. Offline harness readiness

The existing Kotlin evaluator remains available for the locked synthetic cohorts. P.4A adds an image audit utility and prepares the manifest, eligibility and scoring contracts. Real-world ingestion and scoring were not run because no sample is approved and locked.

## 25. Android QA protocol

The protocol describes one targeted P.4B smoke on the owner's existing Vivo V2022 after authorization and acceptance of one development sample. Verify QA UUID, parser statuses, one canonical snapshot, verified trace export, and preservation of draft fields and user edits. Runtime execution remains pending.

## 26. Dataset gap analysis

The planned pilot is 32 Quick Scan positives, six Basket scenes and four negatives. The lock covers 0/42. Start with privacy and identity review of the 17 existing owner-camera originals. Keep existing packshots for development only after rights and use review. Collect remaining independent positive gaps after review, emphasizing unknown or multi-line marks, size absent with descriptor copy, and angle, glare or clutter. Add six Basket scenes and four no-product controls if review of existing assets produces none.

## 27. Safety audit

No provider, Cloud, download, database, transaction, device or Git write operations were invoked. No Gradle tasks ran. All originals and archive members matched the recorded SHA-256 on read-back. The index fingerprints matched preflight.

## 28. Files changed and created

New repository artifacts are under qa/ss06-gate4a3p4a and the two P.4A reports under docs/reports. The private preparation folder holds inventory, hash manifest, contact sheet, read-back evidence and lock snapshot. It references originals without moving or copying them.

## 29. Remaining limitations

Rights or purpose approval, legacy exposure, SKU and text recoverability, and candidate near-duplicate adjudication remain open. Existing camera labels cannot be used for a workflow smoke until approved. Basket instance ground truth and real Android trace ingestion remain pending. The draft readiness snapshot cannot authorize independent evaluation.

## 30. Proposed P.4B scope

Review one existing development candidate for rights, privacy and identity. Once owner approval is recorded, run the documented one-attempt Android smoke and verify the exported JSON offline. Keep independent scoring and the Basket runtime adapter in separately scoped work.
