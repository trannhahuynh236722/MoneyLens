# VISION-03.5B.8 Completion Report

**VISION_03_5B_8_STOPPED**. RW-ELEC-02, the first and only live request, returned HTTP 503 `UNAVAILABLE` in 1,575 ms. Gemini reported high demand. The provider response was retained privately. The ledger stopped at revision 3 with 1 of 3 requests consumed, 0 retries, and no pending owner review. There were no consecutive request starts to measure. [Ledger](../../qa/vision-03.5B.8/request-execution-ledger.json) · [Response metrics](../../qa/vision-03.5B.8/response-metrics/RW-ELEC-02.json)

| Image | Status | HTTP | Latency | Total tokens |
| --- | --- | --- | --- | --- |
| RW-ELEC-01 | Historical PASS_INFERENCE | 200 | 4,597 ms | 562 |
| RW-PER-03 | Historical REVIEW_PASS | 200 | 4,261 ms | 596 |
| RW-ELEC-02 | FAIL at provider | 503 | 1,575 ms | UNKNOWN |
| RW-HOU-03 | NOT_RUN | — | UNKNOWN | UNKNOWN |
| RW-UNK-01 | NOT_RUN | — | UNKNOWN | UNKNOWN |

Coverage remains **2/5 unique images**. Two of four planned product images have successful recognition and category mapping. Both evaluable product responses had valid structured output and usable, review-required drafts with null amount. Neither passing result had a recorded unsupported brand or price claim. B.8 returned no candidate, category, draft, or semantic review. The UNKNOWN sample was unsent. RW-ELEC-01 retains its historical semantic PASS and failed durable acknowledgement. [Consolidated results](../../qa/vision-03.5B.8/consolidated-results.json)

M1 and M2 passed. The original QA credential matched project 102020567596. The runner sent the locked RW-ELEC-02 sanitized payload to `gemini-3.5-flash-lite` for product crop recognition. Quota remained UNKNOWN under the owner's B.8 authorization. Cloud Billing was OFF before and after. Repository Production Vision configuration remained DISABLED. Deployed runtime was not queried. Git HEAD, index, and the historical evidence passed the protected snapshot check. The B.8 offline integration exercised the Java adapter, committed a durable fake review, and made zero Gemini calls. [Preflight](../../qa/vision-03.5B.8/preflight-results.json) · [Final audit](../../qa/vision-03.5B.8/final-safety-audit.json)

VISION-04B is not ready and was not started. The missing live passes are RW-ELEC-02, RW-HOU-03 and RW-UNK-01. No phone connection is needed for this benchmark or its handoff.
