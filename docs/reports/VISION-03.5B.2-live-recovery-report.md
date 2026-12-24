# VISION-03.5B.2 — Controlled Live Recovery Benchmark
**VISION_03_5B_2_LIVE_RECOVERY_PARTIAL**
Date:2026-12-16. New batch independent of historical VISION-03.5B.

## Outcome
Exactly **one NEW attempt / one Gemini request**, zero retries. Mouse inference, normalization, strict contract validation, safe mapper and account category mapping passed. Batch did not complete: terminal review/continue handling raised IllegalStateException, before review acknowledgement was recorded. Runner set the NEW ledger STOPPED at1/5; four remaining images were NOT_RUN.
This is a runner control-plane failure in the implementation used for this task, not a model/category/contract failure. The earlier commentary gave a local PASS/CONTINUE verdict, but durable REVIEW_PASS acknowledgement was not recorded. The exception message was suppressed by the runner; no more specific runtime cause is asserted.
No runner repair/restart, ledger reset/resume or second HTTP send occurred. Historical VISION-03.5B remains FAILED, STOPPED1/5, byte unchanged.

## M1 — Recovery preflight (PASS)
Read all requested reports, recovery preview, regression results and B.0 exact-payload manifest. Re-read current backend source and existing four test reports:13+3+8+2=26 tests, zero failures/errors/skips. No test suite rerun.
Confirmed map-based adapter call, normalizer, strict validator, safe title mapper and account-aware category mapping. Historical raw/ledger/runner, protected ledgers and HEAD/index hashes matched baseline.
Read-only API Keys lookup confirmed credential project102020567596; Cloud Billing metadata confirmed moneylens-smartsnap billingEnabled=false. Correct model gemini-3.5-flash-lite configured. Quota UNKNOWN explicitly owner accepted and did not block the run.
All five locked crops passed unchanged Java sanitizer and reproduced exact approved payload hashes. No image replacement, new crop, payload recompression pipeline or original image upload.
Production remained hybrid.enabled=false/provider-mode=DISABLED.

## M2 — New runner and ledger (prepared; terminal control failed after first response)
New [ControlledRecoveryPilot.java](../../qa/vision-03.5B.2/ControlledRecoveryPilot.java) derived from the historical runner without overwriting it. Separate B.2 authorization/session/draft UUIDs/consent store and execution ledger.
Existing explicit age/region/privacy attestations remain applicable to unchanged payloads/notice2026-12-v1; new owner live authorization binds new durable consent grants to the exact IDs/crop+payload SHA-256, QA owner1, project/model/scope/budget/pacing. No fake approvals or old dispatch grants reused.
Allowlist is built from owner1 visible active EXPENSE categories via VisionProductQaAccounts.profile. Actual IDs210–214 and labels are snapshotted in preflight/ledger; no category214 production constant is used.
Existing adapter internal verify pipeline actually calls map-based contract, normalizer, strict validator and safe mapper. Runner independently verifies equivalent map-based result and active account identity mapping; it does not apply legacy Set validation to raw labels.
Public deployment flags remain disabled; isolated authorized bridge retains quotaVerified=false rather than claiming quota verified. Backend source untouched.
Atomic execution lock, force-write+atomic ledger reservation before send, one-way draft dispatch claims, five-attempt cap, no connection retry/redirect/model fallback, and >=60100ms pacing guard retained. New existing-ledger invocation is refused; no uncertain auto resume.
Before first send, ledger freezes prompt/schema/source/compiled normalizer+mapper fingerprints. Current sources/classes were checked unchanged again after stop.
Prompt SHA-256:a75ca480718dfd0adee8ac7bc4869138bbf3dda03244f061034bfb66d89c9d85.
Schema SHA-256:ab90fcefc074693902033ca776587fb139e2f55c49b871f1e3c907e185d74265. Flat8 fields unchanged. Generic prompt asks canonical ID from current allowlist. No expected labels, filenames or ground truth sent.
The terminal command channel failed after first response. It did not successfully acknowledge review or advance to request2; this gate therefore does not certify complete runner orchestration.

## M3 — Request1 RW-ELEC-01 (inference PASS)
HTTP200. Product name “Chuột máy tính”; item type “Chuột”.
Raw category **214** → normalized **214**, decision **CANONICAL**. Active current-account category:214 / “Thiết bị điện tử”, semantic ELECTRONICS.
Raw title “Chuột máy tính” → safe editable title “Chuột”. Brand=null, amount=null, needsUserReview=true. No unsupported model/connectivity/brand claim in this response/draft. Observation remains explicitly AI-unverified; no transaction/draft persisted.
Envelope validator PASS; canonical8-field contract PASS; normalizer PASS; strict validator PASS; safe mapper PASS; account mapper PASS.
Latency **4597ms**. Actual tokens input **473**, candidate **89**, thinking **UNKNOWN**, total **562**. Billing OFF rechecked before request. Attempts consumed1/5.
Local evaluation PASS; intended decision CONTINUE. Actual execution STOP due subsequent control-channel exception.
Response: [actual-provider-responses/RW-ELEC-01.json](../../qa/vision-03.5B.2/actual-provider-responses/RW-ELEC-01.json).
Raw SHA-256:ecf3ef040d13300ffb99e09bddd3f325bdc6c410cf4e7932d1f6877362986022.

## M4 — Remaining requests (NOT_RUN)
RW-PER-03, RW-ELEC-02, RW-HOU-03 and RW-UNK-01 were not sent. UNKNOWN fallback not exercised. No manual category fallback was miscounted as category success. No budget was spent to complete the sample after the runner stopped.

## M5 — Evaluation and final audit
Observed positive item recognition1/1, correct account category mapping1/1, valid contract1/1 and safe editable draft1/1. Planned targets4 positives +1 UNKNOWN/5 contracts/safe results are not met because four cases are unrun. Fabricated prices/brands observed0; automatic transactions0.
Raw canonical ID cases1; EXACT_LABEL0; EXACT_ALIAS0; AMBIGUOUS0; UNAVAILABLE0. Raw category accuracy1/1 evaluated. No executed case required label/alias rescue; do not report normalization recovery as raw model category accuracy, or claim live alias handling tested.
Latency min/median/max **4597/4597/4597ms** (one sample). Missing thinking tokens remain UNKNOWN.
Direct mouse comparison:
- Historical B: HTTP200, label “Điện tử” outside semantic ID allowlist → strict validationFAIL, mapperNOT_EXECUTED, raw title “Chuột máy tính không dây”;5894ms;397/91/UNKNOWN/488 tokens.
- New B.2: HTTP200, canonical account ID214 → all inference/mapping stagesPASS, generic editable title “Chuột”;4597ms;473/89/UNKNOWN/562 tokens.
Same payload hash; new current-account numeric allowlist and hardened generic prompt differ. Improvement cannot be attributed only to alias normalization. Historical live FAIL remains unchanged.

Post-stop read-only Billing query again returned billingEnabled=false/no billing account for moneylens-smartsnap. Production DISABLED. Final29-file hash audit verified protected historical runner/raw/ledgers, HEAD/index, frozen backend sources/classes and locked crops/payloads unchanged.
NEW sanitized inline image uploads1; original/raw uploads0; Cloud Storage uploads0; retries0; real transactions0. Only local QA previews, no DB/production process. Credentials neither saved nor printed.
No Android regression, phone test, full backend suite, git add/commit/push/reset/clean/stash, VISION-04 or production enablement.
All requested artifacts exported in qa/vision-03.5B.2/, including truthful four NOT_RUN rows, control-channel failure evidence and independent recovery comparison.
Planned sample5 but executed1; planned UNKNOWN1 unrun. No full19/20-dataset accuracy claim, no new food/beverage camera coverage, no live Android end-to-end verification.
Stop at VISION-03.5B.2. Preserve both STOPPED ledgers; do not automatically resume or send remaining images.
