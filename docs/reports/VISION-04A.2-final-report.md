# VISION-04A.2 SmartSnap UX Polish

**VISION_04A_2_UX_POLISH_READY**. All five milestones passed in isolated Debug QA. The existing Gemini replay → on-device OCR/P3 → manual entry flow and its contracts are unchanged.

| Milestone | Result | Evidence |
| --- | --- | --- |
| M1 Visual audit | PASS | Reviewed the 12 prior screenshots and matched Git and all 50 protected files. |
| M2 Amount and keyboard | PASS | VND opened a numeric keypad and formatted 25.000 ₫. USD used decimal entry and displayed $12.50. Done dismissed the keyboard, cleared focus, and retained the input. |
| M3 Buddy | PASS | Existing mascot with stage-specific Vietnamese guidance, visible replay provenance, and a separate confirmed-save state. |
| M4 Review and confirmation | PASS | The header clears the status bar at the top of the review. The focused amount stays above the IME and the footer is reachable. Rotation preserved the review. The emulator saved one isolated expense, and the backend repeat-confirmation test returned the original result. |
| M5 Offline acceptance | PASS | 18 Android JVM, 3 backend confirmation, and 11 emulator test executions passed with zero failures and zero skips. Debug QA APKs built offline and Release Kotlin compiled. |

The emulator exercised both historical Gemini replays, simulated 503/429 with actual on-device OCR/P3, and simulated timeout or UNKNOWN with manual entry. The USD flow also passed at 1.3× font scale. The locked mouse replay displays “Chuột máy tính” from the archived evidence. Its original mapped title and raw provider response are preserved. [Before keyboard](../../qa/vision-04a.1/screenshots/04-amount-entry.png) · [VND after](../../qa/vision-04a.2/screenshots/04-amount-entry.png) · [USD at 1.3×](../../qa/vision-04a.2/screenshots/ux-usd-decimal-large-font.png) · [Confirmed QA expense](../../qa/vision-04a.2/screenshots/06-confirmation-success.png)

Debug QA APK SHA-256 `ccfbc345ea821e376252b1129eac84bae8cdd28432c2cff997c39d9f0d598846`. Release excludes the Debug QA review implementation and uses the existing no-op gate. [Acceptance results](../../qa/vision-04a.2/final-acceptance-results.json)

Code and tests changed:
- [VisionProductQaEntry.kt](../../app/src/debug/java/com/moneylens/app/ui/screens/camera/VisionProductQaEntry.kt)
- [QaVisionReviewPresentation.kt](../../app/src/debug/java/com/moneylens/app/ui/screens/camera/QaVisionReviewPresentation.kt)
- [BuddyStatusCard.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/BuddyStatusCard.kt)
- [QaVisionReviewPresentationTest.kt](../../app/src/testDebug/java/com/moneylens/app/ui/screens/camera/QaVisionReviewPresentationTest.kt)
- [VisionProductQaUiTest.kt](../../app/src/androidTest/java/com/moneylens/app/VisionProductQaUiTest.kt)

The QA confirmation contract does not support saving merchant or note fields in this product flow. The collapsed section retains supported brand and recognition observations as unverified information. The QA profile has no separate locale field, so formatting uses Vietnamese and US locales for its two account time zones and the device locale for other profiles.

The post-test audit matched Git HEAD, index, 32 ledger hashes, and all other protected files. B.8 remains STOPPED at revision 3 and live coverage remains 2/5. Production Vision remains DISABLED in configuration. The gate used zero Gemini or external AI requests, cloud uploads, provider retries, real transactions, and physical phone access. VISION-04B and B.9 were not started. [Safety audit](../../qa/vision-04a.2/final-safety-audit.json)
