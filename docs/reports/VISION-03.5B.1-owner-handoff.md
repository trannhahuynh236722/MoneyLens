# VISION-03.5B.1 — Owner handoff
**VISION_03_5B_1_CONTRACT_HARDENING_PASS**

Exact real response replays offline successfully: category electronics → owner QA1 active category214, title “Chuột máy tính”, brand=null, amount=null, needsUserReview=true. No transaction or draft persisted.
[Recovered preview](../../qa/vision-03.5B.1/recovered-expense-draft-preview.json) · [Replay evidence](../../qa/vision-03.5B.1/offline-replay-results.json) · [Full report](VISION-03.5B.1-contract-hardening-report.md).

Normalizer accepts only exact unique current-allowlist IDs/labels/taxonomy aliases after Unicode/case/whitespace normalization. Ambiguous/unavailable category stays null for manual selection. No production ID hardcoding; strict validation follows normalization.
Prompt now requires canonical ID rather than display label. Unverified AI brand/detail stays in observations; mouse “không dây” is removed from editable title and remains unverified.
Targeted backend tests offline: **26/26 PASS**, including13 new regressions and byte-exact actual-response replay. No Android/device suite.

This gate: Gemini0, uploads0, transactions0. Billing OFF checkpoint preserved, production DISABLED. HEAD/index, historical raw/preflight/ledgers unchanged.
Original live outcome remains FAILED and ledger remains STOPPED1/5. Do not retry/resume it. New live verification requires a separate scope; stop before VISION-04.
