# VISION-03.5B — Owner handoff
**VISION_03_5B_REAL_WORLD_PILOT_FAILED**

Sent exactly 1/5 requests, no retry. Mouse response: HTTP200, title “Chuột máy tính không dây”, category “Điện tử”, empty brand, no price evidence. Backend requires category ID electronics; validation failed and mapper did not execute.
Batch STOPPED; Sea Makeup, vivo charger, bottle and wall UNKNOWN were NOT_RUN. No valid draft or transaction created. Wireless attribute remains unverified.
Latency5894ms; tokens input397/candidate91/thinkingUNKNOWN/total488. Billing OFF verified again after batch.

[Actual response](../../qa/vision-03.5B/actual-provider-responses/RW-ELEC-01.json) · [Results](../../qa/vision-03.5B/actual-recognition-results.json) · [Full report](VISION-03.5B-live-benchmark-report.md).
Fresh owner approval/consent and exact hashes are retained in dispatch-authorization.json; persistent ledger is STOPPED with 1 attempt consumed. No automatic resume, request repair/retry or model fallback.
Safety: one approved sanitized inline image upload; no originals/storage uploads; zero real transactions. Production DISABLED, HEAD/index/historical ledgers unchanged; no device/regression tests.
Pilot acceptance not met. This one executed sample does not establish full-dataset/production accuracy; UNKNOWN and live Android UI remain untested.
No further Gemini calls authorized by execution flow after this failure. Stop at VISION-03.5B; do not implement VISION-04 or enable production.
