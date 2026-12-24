# VISION-03.2 · Gemini Model-Specific Quota Audit

**Status: `BLOCKED_QUOTA_UNVERIFIED`** · 15/12/2026 · **0 network requests**

## 1. Model & Project Verification (PASS)

- **Project**: `moneylens-smartsnap` (`102020567596`), **Billing OFF** (`billingEnabled: false`), **Free Tier**.
- **Target Model ID**: `gemini-3.5-flash-lite` — verified in:
  - [`application.properties`](file:///D:/doan2/backend/src/main/resources/application.properties#L112): `moneylens.smartsnap.hybrid.model-name=gemini-3.5-flash-lite`
  - [`VisionProductLivePreparation.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductLivePreparation.java#L20): `MODEL = "gemini-3.5-flash-lite"`

## 2. AI Studio 28-Day Rate Limits vs. Red Banner Analysis

| Model | 28-Day Peak RPM | 28-Day Peak TPM | 28-Day Peak RPD |
|---|---:|---:|---:|
| Gemini 3.8 Flash | `5/5` | `3.96K/250K` | `12/20` |
| Gemini 3.5 Flash-Lite | `5/15` | `8.05K/250K` | `19/500` |

- **28-Day Peak vs. Live Quota**: These figures represent **peak usage over the 28-day window**, NOT real-time remaining quota for the current Pacific Time day (resetting at 00:00 PT).
- **Red Banner**: *"You have reached a rate limit. Configure billing to increase your limits and continue working."*
  - **Scope**: The banner does **not** state whether the limit applies project-wide or to a specific model.
  - **Gemini 3.8 Flash**: Shows `5/5` RPM peak in the 28-day table (hitting its 5 RPM ceiling).
  - **Gemini 3.5 Flash-Lite**: There is **no** direct evidence proving the banner is caused by `gemini-3.5-flash-lite`, nor is there direct evidence proving `gemini-3.5-flash-lite` is unaffected and has >= 5 RPD / 1 RPM / 2,500 TPM available right now. Per safety rules, we do **not** infer availability from 28-day peaks and do **not** probe `generateContent`.

## 3. Error History Audit (Distinguished by Category)

| Category | Observed Evidence | Interpretation |
|---|---|---|
| Live Gemini `429` / `RESOURCE_EXHAUSTED` / `RATE_LIMIT_EXCEEDED` / `QUOTA_EXCEEDED` | **0** live occurrences in `qa/vision-01b/`, `qa/vision-01b.1/`, `qa/vision-03/` | No live 429 recorded; 3 historical `503`s appeared in 28-day AI Studio dashboard |
| Schema error (`INVALID_ARGUMENT`) | QA01 `HTTP 400 INVALID_ARGUMENT` in [`actual-recognition-results.json`](file:///D:/doan2/qa/vision-01b/actual-recognition-results.json) | Provider schema constraint-state limit (not a quota error) |
| Cloud Monitoring (`HTTP 403`) | `HTTP 403 Forbidden` in [`quota-preflight.json`](file:///D:/doan2/qa/vision-03/owner-review/quota-preflight.json) | Monitoring API requires Billing enabled; **NOT** evidence that Gemini quota is exhausted |
| Offline simulated `429` tests | [`controlled-tests.json`](file:///D:/doan2/qa/vision-01b/controlled-tests.json), [`test_candidate_offline.py`](file:///D:/doan2/qa/vision-03/schema-candidate/test_candidate_offline.py) | Fake-transport guard tests only |

## 4. Conclusion

**`BLOCKED_QUOTA_UNVERIFIED`** — Current real-time quota for `gemini-3.5-flash-lite` on `moneylens-smartsnap` cannot be verified from 28-day peak metrics and an unscoped AI Studio banner without live probing.
