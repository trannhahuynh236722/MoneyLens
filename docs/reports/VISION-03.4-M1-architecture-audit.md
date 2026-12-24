# VISION-03.4 M1 · Architecture & Contract Audit

**Status: `PASS`** · 16/12/2026 · **0 Gemini requests · 0 cloud uploads · Production UNCHANGED**

## 1. Checkpoint & Git Baseline

- `HEAD`: `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` (MATCH)
- Staged diff SHA-256: `0fef0111707b9958c76df3784e49358a01f8cfd097e3cc0b656c7ae32110468a` (MATCH, 19 files)
- Git index SHA-256: `307ff9137f48820d101830a0473bfc6f499fdf658b5b260a74dd6bf2084c1faf` (MATCH)
- Production flags: `hybrid_enabled=false`, `vision_product_mode=DISABLED`, `model_name=gemini-3.5-flash-lite`.
- Schema [`candidate-response-schema.json`](file:///D:/doan2/qa/vision-03/schema-candidate/candidate-response-schema.json) canonical compact SHA-256: `dfaa8b82c897cc709c83556d64de78cc4727c200def9e6c0fd4e30b0d72f79cd` (MATCH).

## 2. Existing Implementation Audited

- [`VisionProductContract.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductContract.java): Currently parses a 5-field flat JSON (`name`, `type`, `category`, `brand`, `description`), handles `thoughtSignature` as opaque envelope metadata, and blocks price/currency text.
- [`VisionProductLivePreparation.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductLivePreparation.java): Builds the 5-field request, enforces `CloudPrivacySanitizer`, `ProcessingConsentService`, `ProviderBudgetGuard`, and `claimOnce`.
- [`VisionProductQaAccounts.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductQaAccounts.java): Uses real `CategoryService` on isolated QA rows (`210`–`214` for user 1 VND `Asia/Ho_Chi_Minh`; `310`–`311` for user 2 USD `America/Los_Angeles`).
- [`VisionQaConfirmationStore.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionQaConfirmationStore.java): Enforces `Idempotency-Key` + payload fingerprint, ownership, currency & minor-unit scale, recording date, active `EXPENSE` category, and `amount > 0` (rejects `null` or `0`).
- [`VisionProductQaEntry.kt`](file:///D:/doan2/app/src/debug/java/com/moneylens/app/ui/screens/camera/VisionProductQaEntry.kt): Debug QA Compose/Retrofit flow; Release uses no-op.

## 3. Integration Plan (M2–M5)

1. **M2**: Upgrade `VisionProductContract` & `VisionProductLivePreparation` to the 8-field flat candidate schema (`captureType`, `name`, `type`, `category`, `brand`, `description`, `priceEvidencePresent`, `visiblePriceText`), separating `EnvelopeParser` → `CandidateExtraction` → `CandidateValidator` → `DomainMapper` → `ExpenseDraft`, keeping `thoughtSignature` compatible and `amount = null`.
2. **M3**: Extend `VisionProductQaAccounts` mapping for `qa-beverage`, `qa-food`, `qa-personal`, `qa-household`, `qa-electronics` using authenticated account categories, currency, and recording date.
3. **M4**: Verify all confirmation & idempotency scenarios on `VisionQaConfirmationStore` (isolated QA store, no production DB).
4. **M5**: Update Android QA category allowlist / replay wiring if needed, run backend & Android offline tests + `assembleDebug` + emulator smoke test if available offline.
