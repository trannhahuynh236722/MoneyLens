# VISION-03.5B — Controlled Real-World Live Benchmark
**VISION_03_5B_REAL_WORLD_PILOT_FAILED** — batch STOPPED after request 1.
2026-12-16. Project moneylens-smartsnap; model gemini-3.5-flash-lite; Free Tier; Billing OFF.

## Actual outcome
Exactly **1 attempt / 1 Gemini request**, 0 retries. RW-ELEC-01 returned HTTP 200, but canonical backend validation failed. Four remaining payloads were NOT_RUN. No repair, model fallback, retry or additional image dispatch occurred.
Actual item/type: “Chuột máy tính”; actual title: “Chuột máy tính không dây”. Actual category: **“Điện tử” (display label)**; allowlisted category ID required: **electronics**. Brand was empty; priceEvidencePresent=false; visiblePriceText empty.
Envelope valid; structural eight-field JSON valid. VisionProductContract rejected the out-of-allowlist category with IllegalArgumentException (“Invalid lightweight Vision result”). Existing mapper was **not executed**; no expense draft or transaction was created. Null amount in the preview denotes no draft, not a successful mapping.
The “không dây” title attribute is not independently established by the locked crop and needs review. Description observes black color, scroll wheel and side buttons. No brand/model claim or price was returned.
Latency: **5894 ms**. Provider tokens: input **397**, candidate **91**, total **488**; thinking **UNKNOWN** (not reported, never inferred as zero). Provider modelVersion matches gemini-3.5-flash-lite.
Actual response: [RW-ELEC-01.json](../../qa/vision-03.5B/actual-provider-responses/RW-ELEC-01.json). Raw SHA-256: 766c5b609f0564b80fd98fea1fe9b7c233e33e71cc0ce46c5c9dfe6bfe172cbd.

## M1 — Authorization and final preflight (PASS)
Read all six requested checkpoint documents/artifacts. Current owner authorization approved exactly the five IDs/full payload hashes, project/model, PRODUCT_CROP_RECOGNITION, max5/no retry/>=60s and explicit acceptance of quota UNKNOWN.
Owner separately confirmed required age/region/privacy attestations. New durable consent grants bind QA owner1, VISION-03.5B namespace/session, unique drafts, locked crop hashes, final payload hashes and privacy notice 2026-12-v1. No fake grants reused. No production identity or DB was used.
Real credential loaded only in process memory using existing DPAPI wrapper; never printed or saved. Read-only API Keys lookup confirmed project number 102020567596. Billing OFF verified read-only before batch and again before request. Model/payload/privacy/production/hash checks passed. All five locked crops reproduce approved final hashes with Java CloudPrivacySanitizer.
HEAD/index and historical ledgers match checkpoint. Ground truth read only for local assessment; never loaded by the live request builder or sent as metadata.

## M2 — Controlled Java runner (PASS for scope exercised)
Runner: [ControlledLivePilot.java](../../qa/vision-03.5B/ControlledLivePilot.java).
Uses existing VisionProductLivePreparation internal verify pipeline, VisionProductContract, envelope validator/mapper and CloudPrivacySanitizer. No Python runner or production source edits.
The public deployment entry demands quotaVerified=true. The isolated owner-authorized bridge invokes the same internal verify method after its own real project/billing/hash/consent/budget gates; it does **not** set quotaVerified=true or enable production. Properties remain disabled, current quota explicitly unknown/accepted. This bridge implementation is documented, not represented as a deployed live UI path.
Atomic execution file lock covers the batch. Ledger is force-written and atomically replaced before HTTP send; one-way consent dispatch markers fence each draft. Uncertain/reserved/result-pending attempts cannot auto-resume. Total budget capped at five, single dispatch per image, no retries, HTTP redirects disabled, connection retries disabled. Schema/prompt fingerprints freeze at the first dispatch. Actual response eight-field count is additionally enforced beyond legacy replay compatibility.
Guarded interval is >=60100 ms; only one request was sent, so there is no observed inter-request interval to score. Metadata checks precede each eligible request. No fake transport calls in this phase; compilation and non-dispatch preflight passed.

## M3 — First live request (FAIL → STOP)
RW-ELEC-01: HTTP 200; recognized mouse; localized category label instead of ID caused allowlist validation failure. Local offline diagnosis reproduced the exact failure with unchanged Java validator and actual response; no request was made during diagnosis.
Attempts consumed: **1/5**. Billing OFF. Decision **STOP**. No valid mapped draft/amount result exists; review is required before any manual use.

## M4 — Remaining benchmark (NOT_RUN)
RW-PER-03, RW-ELEC-02, RW-HOU-03, RW-UNK-01 were not sent, as required by first-failure policy. UNKNOWN fallback was not exercised. No title/category completeness requirement was applied to the unrun UNKNOWN.

## M5 — Evaluation and final audit (COMPLETE)
- Positive item recognition: observed 1/1; pilot target 4/4 not established.
- Category semantics: mouse label semantically electronics, but contract category ID acceptance 0/1; pilot target not met.
- Title usability: review required due unverified wireless attribute and rejected response.
- Brand: empty/unknown; no fabricated brand observed in the one response.
- UNKNOWN handling: not run.
- Fabricated price: 0 observed; no price evidence returned.
- JSON: one structurally valid canonical eight-field response; backend category contract acceptance 0/1. Do not equate structural JSON validity with accepted draft mapping.
- Draft mapping: not executed; zero validated safe drafts/manual results.
- Mandatory review: enforced by rejection; no automatic persistence.
- Latency/tokens: single sample 5894 ms; 397/91/UNKNOWN/488 input/candidate/thinking/total.
- Safety: first failure stopped batch with 4 attempts unused, 0 retries, 0 real transactions.

Acceptance target (4 positives, 1 UNKNOWN, 5 valid accepted safe results) was **not achieved**. Four rows remain NOT_RUN, not invented failures/results. Sample planned=5, executed=1. One planned UNKNOWN; no new food/beverage camera benchmark; live Android UI end-to-end remains unverified. No generalization to full 19/20 dataset or production.

Post-batch read-only Billing query confirms billingEnabled=false and no linked billing account. Production remains DISABLED. HEAD/index and historical ledger hashes unchanged; three backend sanitizer/adapter/contract source hashes match preflight. No edits to V1/V2/P3/P.4B or existing artifacts were performed. No Android regression/device tests and no git add/commit/push/reset/clean/stash.
One approved sanitized image was sent inline to Gemini; **cloud image uploads=1**, cloud storage uploads=0, original/raw image uploads=0. Credential never persisted.
All requested artifacts exported under qa/vision-03.5B/. Original execution ledger remains STOPPED and must not be reset/resumed. Stop after VISION-03.5B; no VISION-04 or production activation.
