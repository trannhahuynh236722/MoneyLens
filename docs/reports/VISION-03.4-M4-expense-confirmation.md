# VISION-03.4 M4 · Expense Confirmation & Database Safety

**Status: `PASS`** · 16/12/2026 · **3/3 Spring MVC tests PASS** (`0` Gemini requests, `0` uploads, production DB untouched)

## 1. Verification Summary

- Ran [`VisionProductQaConfirmationMvcTest.java`](file:///D:/doan2/backend/src/test/java/com/moneylens/backend/smartsnap/hybrid/VisionProductQaConfirmationMvcTest.java) (`@WebMvcTest` with `vision-qa` profile and isolated [`VisionQaConfirmationStore.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionQaConfirmationStore.java)):
  - **Exactly-once & Idempotency**: `201` on first valid save, `200` (`Idempotency-Replayed: true`) on identical retry, `409` on payload mutation or second key for already-saved draft.
  - **Amount & Currency Safety**: `400` on `0`, `0.5` (VND minor-unit violation), or mismatched currency (`USD` for `VND` account).
  - **Ownership & Category**: `404` on cross-account draft access; `400` on archived (`215`), `INCOME` (`216`), or foreign (`310`) category; `404` on unapproved image.
  - **Tests**: **3/3 PASS** (`0` failed, `0` skipped).
