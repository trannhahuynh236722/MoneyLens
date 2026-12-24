# MoneyLens V2 · VISION-03.4 Final Integration Report

**`VISION_03_4_READY_WITH_KNOWN_BACKLOG`** · 16/12/2026 · **Offline Only (`0` Gemini requests, `0` uploads)**

## 1. Milestone Summary

| Milestone | Status | Summary |
|---|---|---|
| M1 · Architecture & Contract Audit | **PASS** | Baseline, flags, schema SHA-256 (`dfaa8b82...`), and architecture verified |
| M2 · Backend Contract Consolidation | **PASS** | 8-field flat schema integrated into `VisionProductContract` & `VisionProductLivePreparation`; `20/20` tests PASS |
| M3 · Account-Aware Mapping | **PASS** | `VisionProductQaAccounts` maps all 5 VISION-03.3 keys via `CategoryService`; `2/2` tests PASS |
| M4 · Expense Confirmation & DB Safety | **PASS** | `VisionQaConfirmationStore` idempotency, ownership, amount > 0, currency/date; `3/3` Spring MVC tests PASS |
| M5 · Android End-to-End Offline QA | **PARTIAL** | `testDebugUnitTest` & `assembleDebug` PASS; `VisionPhotosTabQaTest` `1/1` PASS; `VisionProductQaUiTest` `14/15` PASS, `1` FAIL (`systemPhotoPickerSelectsIsolatedQaAlbum`) |

## 2. Final 18-Question Checklist

1. **Is the eight-field schema integrated into Java?** Yes — [`VisionProductContract.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductContract.java) & [`VisionProductLivePreparation.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductLivePreparation.java).
2. **Is the provider envelope handled correctly?** Yes — separated into `extractCandidateText` -> `validateCandidate` -> `mapToSuggestion`.
3. **Does `thoughtSignature` remain compatible?** Yes — verified in `VisionProductContractConsolidationTest` & `VisionProductQaTest`; stripped from business fields.
4. **Are category IDs mapped using the correct account?** Yes — [`VisionProductQaAccounts.java`](file:///D:/doan2/backend/src/main/java/com/moneylens/backend/smartsnap/hybrid/VisionProductQaAccounts.java) uses `CategoryService` per authenticated user.
5. **Are currency and date defaults correct?** Yes — `VND`/`Asia/Ho_Chi_Minh` (user 1) and `USD`/`America/Los_Angeles` (user 2).
6. **Does Expense Draft preserve null values?** Yes — `amount=null`, `merchantName=null`, `purchaseDate=null`, `currency=null`, `brand=null` when uncertain.
7. **Is amount required before saving?** Yes — `0`, `null`, and invalid minor-unit scale rejected with HTTP `400` in `VisionProductQaConfirmationMvcTest`.
8. **Can the user edit title and category?** Yes — verified in [`VisionProductQaEntry.kt`](file:///D:/doan2/app/src/debug/java/com/moneylens/app/ui/screens/camera/VisionProductQaEntry.kt) and `VisionProductQaUiTest`.
9. **Does one confirmation create exactly one transaction?** Yes — idempotency key + fingerprint replay (`200`) and conflict (`409`) verified in `VisionProductQaConfirmationMvcTest`.
10. **Does Android Gallery work?** Yes via Photos tab (`VisionPhotosTabQaTest`: `1/1` PASS); `systemPhotoPickerSelectsIsolatedQaAlbum` on Collections tab failed (`1/15` in `VisionProductQaUiTest`) due to AVD Photo Picker v17 Collections scroll.
11. **Does Android Camera work?** Yes — camera/review/confirm scenarios in `VisionProductQaUiTest` (`14/15` PASS).
12. **Does screen rotation preserve state?** Yes — `rememberSaveable` + activity recreation/rotation checks in `VisionProductQaUiTest` passed.
13. **Are offline errors handled?** Yes — offline, provider error, invalid JSON, timeout, and manual-entry fallback verified in `VisionProductQaUiTest` & `VisionProductLivePreparationTest`.
14. **Did all relevant regression tests pass?** Backend: **25/25 PASS** (`20` M2 + `2` M3 + `3` M4). Android JVM: **PASS** (`testDebugUnitTest`). Emulator: `VisionPhotosTabQaTest` **1/1 PASS**, `VisionProductQaUiTest` **14/15 PASS** (1 known AVD Collections scroll failure).
15. **Was a Debug APK built?** Yes — `app/build/outputs/apk/debug/app-debug.apk` (SHA-256 `41998dbcadea208dfcd47fcde5bfbc5a7cf4a70ec5f4a98169d4d22948464ca8`).
16. **Was Production unchanged?** Yes — `hybrid_enabled=false`, `vision_product_mode=DISABLED`, V1/V2/P3 preserved, 0 real transactions.
17. **Was Git index preserved?** Yes — `HEAD` `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`, staged diff SHA-256 `0fef0111707b9958c76df3784e49358a01f8cfd097e3cc0b656c7ae32110468a`, 3 protected ledgers unchanged.
18. **Are there remaining blockers?** Only the known AVD Photo Picker v17 Collections scroll test (`systemPhotoPickerSelectsIsolatedQaAlbum`, superseded by `VisionPhotosTabQaTest`), plus live Gemini activation remains gated on separate owner authorization.
