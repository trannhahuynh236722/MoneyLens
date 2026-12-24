# MoneyLens V2 · VISION-03.4.1 Final Report

**`VISION_03_4_1_READY_WITH_KNOWN_BACKLOG`** · 16/12/2026

1. **Milestones**:
   - M1 (Physical Device Preflight): **PASS** (`c2c7dab2`, `vivo V2022`, Android `12`, SDK `31`)
   - M2 (Camera & Gallery Physical QA): **PARTIAL** (Camera/Compose flows PASS; Android 12 `DocumentsUI` lacks Android 13+ Photo Picker tabs)
   - M3 (Expense Draft Physical Device): **PASS** (14/15 `VisionProductQaUiTest` flows PASS on `c2c7dab2`)
   - M4 (Expense Confirmation & Idempotency): **PASS** (`VisionProductQaUiTest` + `3/3` backend `VisionProductQaConfirmationMvcTest`)
   - M5 (Final Android QA & Closure): **PARTIAL** (see test counts below)
2. **Physical device tested**: `c2c7dab2` (`vivo V2022`, Android `12`, SDK `31`, `39G` free).
3. **APK SHA-256**: `41998dbcadea208dfcd47fcde5bfbc5a7cf4a70ec5f4a98169d4d22948464ca8`.
4. **Camera & Gallery**: Camera flows PASS on `c2c7dab2`; Gallery Photo Picker `Photos` tab PASS `1/1` on `emulator-5580`, while Android 12 on `c2c7dab2` uses `DocumentsUI` without `Photos`/`Collections`/`Albums` tabs.
5. **Photo Picker root cause**: `ENVIRONMENT_LIMITATION / TEST_BUG` — Android 12 (SDK 31) fallback vs Android 13+ System Photo Picker; AVD Photo Picker v17 also does not surface `Vision02-Isolated` under `Collections` scroll.
6. **Expense Draft**: Verified Vietnamese title, category pre-fill, null price/brand, user editing, rotation, and offline/error/timeout/cancel fallbacks (`14/15` PASS on `c2c7dab2`).
7. **Expense Confirmation & QA store**: Verified `1` QA transaction per valid confirmation, `0` production transactions, idempotency replay/conflict (`3/3` backend MVC + loopback UI tests PASS).
8. **Test counts**:
   - Physical `c2c7dab2`: `VisionProductQaUiTest` **14/15 PASS, 1 FAIL**; `VisionPhotosTabQaTest` **0/1 PASS, 1 FAIL**.
   - Emulator `emulator-5580`: `VisionProductQaUiTest` **14/15 PASS, 1 FAIL**; `VisionPhotosTabQaTest` **1/1 PASS**.
   - Backend offline (`mvnw -o`): **25/25 PASS**.
   - Gradle offline (`testDebugUnitTest`, `assembleDebug`, `assembleDebugAndroidTest`): **PASS**.
9. **Remaining issues**: Picker UI tests require Android 13+ Photo Picker or a `DocumentsUI` branch for Android 12 (`c2c7dab2`).
10. **Safety**: `0` Gemini requests · `0` cloud uploads · Billing `OFF` · Production flags `DISABLED` · `HEAD` `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b` & staged diff `0fef0111...` unchanged.
11. **Next step**: Add Android 12 `DocumentsUI` selector support in `VisionPhotosTabQaTest` if Android 12 physical devices are targeted, or run Photo Picker tests on an Android 13+ physical device.
