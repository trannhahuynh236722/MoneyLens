# VISION-03.5B.3 — Runner control-plane closure

Final status: **VISION_03_5B_3_RUNNER_CLOSURE_PASS**. Scope: offline only. Gemini requests 0, uploads 0, real transactions 0. New four-image live dispatch remains **NOT_AUTHORIZED**.

## M1 — Evidence-based diagnosis

Read the B.2 recovery report, handoff, control-channel failure record, historical runner and ledger. Mouse inference remains PASS; historical B.2 batch remains STOPPED at 1/5.

An offline Windows PTY probe using the legacy BufferedReader/exact-command parser replayed the prior tool input pattern: `review PASS\n`, `send RW-PER-03\n`, then CR. Java received the single line `review PASSsend RW-PER-03` and threw `java.lang.IllegalStateException: INVALID_COMMAND`. The complete sanitized stack and character codepoints are in `qa/vision-03.5B.3/legacy-terminal-probe.json`. No transport call occurred.

This confirms a reproducible terminal-delivery failure mode under the same pattern. The historical exception message, stack and exact received line were not retained, so identical historical bytes are not asserted. Proper LF/CRLF work in the isolated StringReader matrix. That matrix also shows pending review can silently survive EOF or finish; legacy exception handling recorded only the class.

Evidence: `control-root-cause.json`, `legacy-input-matrix.json`.

## M2 — New orchestration

Added `ReviewOrchestrator.java` under the new gate directory; the historical runner was not overwritten. It has no stdin command loop, HTTP client, API-key handling or live dispatch command.

The explicit decision API requires image ID, response SHA-256, expected ledger revision, reviewer identity, evidence note, verdict and benchmark checks. There is no default PASS. Pending review advances only after durable acknowledgement. In fake tests, the assertion reviewer evaluates the independent fixture and safe draft before submitting a decision; these decisions are never real owner approvals or live grants.

State sequence: READY → RESERVED (attempt committed before exchange) → AWAITING_REVIEW → REVIEW_PASS → READY/COMPLETE. REVIEW_FAIL, malformed response, transport exception, interruption, stale decision or acknowledgement failure stops the batch. A file lock serializes budget changes; unique temporary files, force and atomic replacement persist transitions. A durable stop fence prevents continuing after a failed stop write. A recovered RESERVED attempt stops as uncertain and is never resent. Duplicate invocation returns existing metadata without another exchange.

Benchmark review is separate from expense review: every draft retains `needsUserReview=true`. The map-based envelope/category-normalization/strict-validation/safe-draft path is reused with active EXPENSE categories from the QA profile. Passed backend source, prompt, schema and normalizer were not edited. This runner is an offline-only orchestration implementation; future live integration must use the existing backend adapter after approval.

## M3 — Verification

Compiled the new Java QA sources against existing backend classes. Final verification process exited 0.

**13/13 scenarios PASS**: review FAIL; invalid response; HTTP429; timeout; review interruption; review expiry; missing review; acknowledgement failure; stale review; duplicate invocation; concurrent duplicate invocation; real child-process crash after reservation; full five-response sequence. The full sequence also asserts that budget exhaustion cannot dispatch an extra item.

Five independently constructed synthetic responses have different hashes; four PRODUCT and one UNKNOWN. They are test fixtures, not Gemini recognition evidence. UNKNOWN maps to null title/category/brand/amount with mandatory user review.

Read back the actual full-sequence ledger: COMPLETE, revision16, attempts5, five REVIEW_PASS entries. All four continuations and completion are persisted. Wall-clock reservation intervals were **60100, 60100, 60101, 60101 ms**. Failure branches use a virtual clock; the complete five-response flow uses real time. Crash testing actually halts a child process after reservation, then verifies STOP/no exchange on recovery.

The first verification run exposed a harness assertion error: Jackson LongNode and IntNode differ in tree equality after JSON roundtrip although their numeric values match. Preserved its evidence in `first-verification-failure.json`, `numeric-roundtrip-probe.json` and the first `verification/` tree. Fixed only the assertion to check durable revision/count and one dispatch log entry; reran all scenarios in a separate `verification-run2/` directory. No failed evidence was replaced.

Primary artifacts: `fake-transport-results.json`, `runner-state-transition-results.json`; each scenario links its ledger. No Android regression or phone test ran.

## M4 — Four-image proposal

Prepared `proposed-four-image-batch.json` with full approved payload/crop hashes and order:

1. RW-PER-03 — Sea Makeup.
2. RW-ELEC-02 — Vivo charger.
3. RW-HOU-03 — drinking bottle.
4. RW-UNK-01 — wall UNKNOWN.

All four payloads and four locked crops match the B.0 hashes. RW-ELEC-01 is excluded; its B.2 PASS evidence is referenced without resuming either historical ledger.

The authorization draft is inactive. Maximum new requests4, retries0, interval≥60000ms (recommended60100ms), previous review PASS required, stop-on-error. Fresh owner authorization/session/consent, read-only credential/project/Billing OFF checks and runtime fingerprint freeze remain activation conditions. Expected labels are local review data and must not be forwarded into AI requests.

## M5 — Safety and handoff

All21 checked files match: 13 protected files (Git index, historical ledgers/raw responses/runner and backend pipeline sources) plus eight payload/crop files. HEAD remains `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`. Production configuration remains enabled=false/provider-mode=DISABLED. V1/V2/P3/P.4B were not modified; this gate writes only new QA artifacts and reports. No git add/commit/push/reset/clean/stash.

Billing was last verified OFF in B.2; this offline gate made no cloud query and did not alter billing. A future live gate must verify OFF again. No live transport is activated. Atomic filesystem replacement and process interruption were tested; power-loss durability is not independently certified.

See `final-safety-audit.json` and the owner handoff. Stop here for owner review of the four-image proposal; no VISION-04 or production activation.
