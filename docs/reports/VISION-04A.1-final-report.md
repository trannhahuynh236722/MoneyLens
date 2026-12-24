# VISION-04A.1 Hybrid Fallback Final Report

**VISION_04A_1_HYBRID_FALLBACK_READY**. The debug SmartSnap QA review now preserves a valid replay result, attempts one on-device OCR/P3 fallback when permitted, or offers manual entry with the permitted image. Buddy uses the existing mascot and Vietnamese copy. Title and account-scoped category are editable, amount starts empty, and saving requires explicit confirmation. P3 proposes an identity only when its frozen parser supports it and leaves category and amount blank.

| Milestone | Result | Evidence |
| --- | --- | --- |
| M1 Architecture audit | PASS | Android ML Kit spatial OCR and pure Kotlin P3 run on-device. The isolated loopback backend supplies historical replay, account settings, and the in-memory QA confirmation store. |
| M2 Coordinator | PASS | Debug source set only. The existing fixture adapter is used for historical replay and simulated responses. Source and execution mode are tracked separately. |
| M3 Failure routing | PASS | All A–L scenarios covered across JVM and emulator. Policy denial, invalid or UNKNOWN responses, cancellation, and repeated events were tested. |
| M4 Android review | PASS | Nine emulator tests passed. Buddy states, manual entry, account-scoped review, rotation, and one explicitly confirmed QA expense were verified. The backend idempotency test also passed. |
| M5 Offline acceptance | PASS | 16 Android JVM tests, 23 backend regression tests and 1 loopback harness test passed. Debug QA APKs built offline and Release Kotlin compiled. |

Historical RW-ELEC-01 and RW-PER-03 used saved provider responses. Simulated HTTP 503 and 429 ran actual Android OCR and P3 on an isolated text fixture and suggested “Trà sen.” Simulated timeout and synthetic UNKNOWN on blank images preserved the image and offered manual entry. The QA01 replay supported title and category edits, explicit VND amount input, and exactly one isolated expense. [Emulator results](../../qa/vision-04a.1/m4-android-fallback-results.json) · [Screenshots](../../qa/vision-04a.1/screenshots)

The frozen benchmark reproduced 86/86 decoded records for each of V1, V2 and P3 with zero differences. The Debug QA APK SHA-256 is `249a87862d278d977a9554507c399ed76b8a972634cecb73e28e2dd4a5417d79`. Release compiles with the existing no-op QA entry. [Acceptance evidence](../../qa/vision-04a.1/final-acceptance-results.json)

Implementation files:
- [QaHybridVisionCoordinator.kt](../../app/src/debug/java/com/moneylens/app/ui/screens/camera/QaHybridVisionCoordinator.kt)
- [VisionProductQaEntry.kt](../../app/src/debug/java/com/moneylens/app/ui/screens/camera/VisionProductQaEntry.kt)
- [QaHybridVisionCoordinatorTest.kt](../../app/src/testDebug/java/com/moneylens/app/ui/screens/camera/QaHybridVisionCoordinatorTest.kt)
- [VisionProductQaUiTest.kt](../../app/src/androidTest/java/com/moneylens/app/VisionProductQaUiTest.kt)

The final integrity check matched Git HEAD, index, 32 historical ledger files, the protected provider responses, and frozen parser sources and fixtures. Production routing and feature gates stayed unchanged. B.8 remains STOPPED at revision 3, and the live real-world benchmark remains 2/5. This gate made zero Gemini or external AI requests, zero cloud uploads, zero provider retries and zero real transactions. It used an emulator and no physical phone. [Final safety audit](../../qa/vision-04a.1/final-safety-audit.json)

The offline tests establish fallback mechanics and review safety on isolated QA inputs. They do not establish new real-world recognition accuracy. The next step is owner review of the offline evidence. VISION-04B remains a separate decision and was not started.
