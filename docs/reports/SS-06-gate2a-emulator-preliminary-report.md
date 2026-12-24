# SS-06 Gate 2A — Emulator Preliminary CameraX Verification

## Verdict

**FAIL: CameraX binding on this AVD. Downstream capture/pipeline verification BLOCKED. Physical Camera Acceptance remains BLOCKED and is not superseded.**

Controlled baseline started 2026-12-11 23:05:36 +07:00. Evidence directory `qa/ss06-gate2a/emulator-20261211-2255/` is an artifact identifier, not the actual test start time. No feature implementation or dependency change was performed.

## Verified target

| Item | Observed |
| --- | --- |
| ADB serial / AVD | `emulator-5554` / `MoneyLens_QA_Device`, confirmed with `adb emu avd name` |
| OS / API | Android 17 / API 37 |
| ABI | supported `x86_64,arm64-v8a`; installed package primary ABI `x86_64` |
| PAGE_SIZE | 16384 bytes |
| Installed package | `com.moneylens.app`, versionName `1.0`, versionCode `1`, targetSdk 36, minSdk 29 |
| Installed build | DEBUGGABLE and TEST_ONLY; lastUpdateTime 2026-12-11 21:53:58; no install/update during this run |
| Camera permission initially | granted=true, USER_SET |
| AVD config | back=`emulated`, back orientation=90, front=`none`; config unchanged |
| Camera service | one public back camera, ID `1`, sensor orientation 90, HAL reports LEVEL_3; no active client after first failure |
| Resources | AVD config RAM 2G, 4 vCPU, 1440×3120, GPU enabled=no |

Config has a camera source, so the no-source STOP condition does not apply. The source is the emulator camera, not a physical sensor. No gallery import, predefined OCR string, synthetic detector harness or external image was used to substitute for capture.

## Reproduction

1. Verify identity/package/camera service and record Git state.
2. Record initial Wi-Fi/mobile data enabled, ADB reverse tcp:8081 and tcp:8082. Disable Wi-Fi/mobile data and remove both reverse mappings before app launch to isolate backend/provider access.
3. Launch existing MoneyLens MainActivity. Existing local Home is shown; do not sign in, save transactions, edit wallets or use cloud actions.
4. Tap Camera bottom tab with permission already granted.
5. Observe error screen: `Không khởi tạo được luồng xem Camera: Dynamic range profile cannot be converted to a DynamicRange object: 8192`.
6. Tap Home, then Camera again. The identical error is reproduced. Screenshots and UI hierarchies retained for both attempts.
7. Revoke CAMERA through ADB, relaunch, open Camera. Education UI and rationale lead to the actual Android permission dialog. Select “Don’t allow”; app displays “Chưa cấp quyền” with a local-use fallback, without crashing.
8. Restore CAMERA grant through ADB and clear the user-fixed flag introduced by denial. This is an ADB regrant, not a successful UI grant-to-preview acceptance run.
9. Background with Home and bring the current app task forward. Activity returns; successful camera reopening cannot be verified because binding failed before capture.
10. End with app stopped (data preserved) before restoring connectivity/reverse mappings to prevent background network work. Restoration evidence is recorded separately.

## Test matrix

| Test | Result | Evidence / limit |
| --- | --- | --- |
| Correct AVD/package/API/ABI/page size | PASS, emulator preflight only | `preflight-full.txt` |
| Camera source available | PASS, emulator capability only | config snapshot and camera dumps |
| CameraX provider discovery | PARTIALLY VERIFIED | CameraRepository sees ID 1; initialization retries missing front-camera validation |
| Preview + ImageCapture bind | FAIL | Same 8192 error twice; no active camera client in failure dump |
| Preview visible / shutter succeeds | BLOCKED | Error UI replaces preview and shutter |
| ImageCapture success/failure callbacks | BLOCKED | No takePicture call; bind failure is not an ImageCapture failure callback |
| Permission request / deny | PASS for exercised flow | real system dialog and denied fallback; `permission-denied.png` |
| Permission regrant | PARTIALLY VERIFIED | restored via ADB; UI grant-to-preview blocked by bind defect |
| Background / foreground | PARTIALLY VERIFIED | task brought forward; no successful camera session to reopen |
| Camera release / reopen | BLOCKED | no successfully bound session |
| Repeat shutter / double tap | BLOCKED | no shutter available |
| Portrait / landscape capture | BLOCKED | no capture; config initial portrait only |
| Captured image validity / decode / SHA-256 | BLOCKED | no captured photo exists; screenshot hashes are not photo evidence |
| EXIF / ImagePreprocessor / QuickScan input / Review | BLOCKED at runtime | source inspection only |
| Crop / ROI / boxes / preview consistency | BLOCKED at runtime | no camera image or review screen |
| Invalid image / storage failures / large images | BLOCKED | not injected; no image substitution |
| Bitmap cleanup / memory leak acceptance | BLOCKED | two memory snapshots are diagnostic only, across different PIDs |
| No crash during exercised error/denial UI | PARTIALLY VERIFIED | UI remained interactive; process restart expected after permission revocation |

## Root-cause assessment

Primary finding **EMU-CAM-01**: compatibility failure between the declared CameraX 1.4.1 and API 37 dynamic-range metadata. Current declaration: [libs.versions.toml](../../gradle/libs.versions.toml), line 11. The application bind call is [CameraScreen.kt](../../app/src/main/java/com/moneylens/app/ui/screens/camera/CameraScreen.kt), line 200; the catch at line 213 displays the exception message. The observed message matches AndroidX's documented Android 17 issue for newly advertised profile `8192`.

The [official CameraX release notes](https://developer.android.com/jetpack/androidx/releases/camera#1.5.2) document the fix in 1.5.2; the [platform API reference](https://developer.android.com/reference/android/hardware/camera2/params/DynamicRangeProfiles#STANDARD_SMPTE_2094_50) identifies profile 8192 as STANDARD_SMPTE_2094_50, added in API 37. This is strong evidence of library/platform compatibility, rather than permission denial or a file-write failure. The installed APK was not rebuilt or dependency-audited in this read-only baseline, so declared source version and installed binary identity must be rechecked during a later approved patch run.

Secondary observation **EMU-CAM-02**: CameraValidator repeatedly expects a front camera although this AVD config disables it. The logs show retries and then initialization finishing with the available back camera. This explains an initialization delay, not the subsequent profile-8192 bind exception. Do not change this AVD during the baseline.

The bind catch displays the message but does not log the caught exception stack trace. Therefore the full 8192 stack is not present in the captured application log; screenshots/UI text establish the exception, and source establishes its catch site. Full available Logcat is retained, including CameraX initialization retry stacks. No storage or Camera HAL hardware failure is established.

## Read-only pipeline findings

- `ImagePreprocessor.kt:43`: validates nonempty source and decoded dimensions, samples before decode, applies EXIF plus extra rotation, bounds output to 1600px, generates normalized JPEG and 256px thumbnail. `readExifRotationDegrees` at line 104 handles 90/180/270 rotation; mirrored EXIF cases fall through to zero. These are static observations, not tested defects from an emulator photo.
- `QuickScanEngine.kt:180`: passes original file to the preprocessor; preprocessing failure yields an error draft. OCR uses its preprocessed bitmap. `finally` at line 287 recycles color/OCR bitmaps. Runtime execution and memory safety remain unverified.
- `CameraScreen.kt:539`: uses isCapturing to disable the shutter, then resets it in success/error callbacks. `captureReceiptPhoto` near line 727 writes under cache/receipts and calls ImageCapture callbacks. This code was not reached because bind failed.
- `ReceiptReviewScreen.kt:231` reads EXIF for display, `:259` starts local analysis, `:289` calls QuickScanEngine. `MoneyLensNavHost.kt:573` maps captured path to receipt_review. No Review UI was reached and ROI/box alignment cannot be accepted.

## Runtime evidence

All paths below are relative to `qa/ss06-gate2a/emulator-20261211-2255/`:

- `preflight-full.txt`: branch/HEAD, existing staged/unstaged status and diff statistics, ADB identity, package dump and complete camera characteristics.
- `avd-config-snapshot.txt`: read-only copy of config text.
- `failure1.png`, `failure2.png`: actual emulator error screens, 1440×3120; not camera captures.
- `failure1-ui.txt`, `failure2-ui.txt`: corresponding UI hierarchies.
- `permission-denied.png`, `permission-denied-ui.txt`: permission denial outcome.
- `logcat-all.log`: complete available all-buffer stream snapshot copied from device; about 74 MB, includes earlier unrelated history. No `logcat -c` was used. Local IDE AI exclusion prevents searching this .log file through IDE tools; it is retained for owner review.
- `app-logcat-excerpt.txt`: IDE-read app excerpt, including camera validator stacks. This is an excerpt, not a replacement for the all-buffer artifact.
- `failure1-memory-camera-dumps.txt`: first-failure PSS 137025 KB, RSS 264492 KB, bitmap allocations 2 / 65 KB, camera closed/no active client.
- `foreground-memory-network-check.txt`: later PID PSS 146950 KB, RSS 273828 KB; network values 0/0 and reverse list empty before restoration. PIDs differ because permission revocation restarts the app; do not infer a memory leak from the difference.
- `run-info.txt`: operation notes.

No original image dimensions, EXIF payload, normalized/thumbnail output dimensions, capture-to-review latency or photo hash exists for this failed baseline. No fabricated substitute is supplied.

## Git and safety

Branch `main`, HEAD `6fa0c673a9c8b080896b7be52f37f2c0741c8f4b`; dirty baseline is fully recorded. No Kotlin/Java/Gradle/config edits, builds, installations, app-data clearing, uninstalls, backend startup, database access, provider requests, financial saves or model changes were performed. Only new QA evidence and this separate report were created. Physical-camera report and earlier QA artifacts remain intact. Restoration verified: Wi-Fi=1, mobile data=1; ADB reverse tcp:8081 and tcp:8082 restored; CAMERA granted=true with the original USER_SET and sensitivity flags. App was force-stopped with data retained before restoring networking. The QA log stream was stopped explicitly. [Final state/Git/SHA-256 evidence](../../qa/ss06-gate2a/emulator-20261211-2255/final-state-git-hashes.txt) and [Git comparison](../../qa/ss06-gate2a/emulator-20261211-2255/git-comparison.json) confirm unchanged branch/HEAD and identical 269 porcelain entries. This is path/status equality, not a byte-level hash proof for source. Full shell logs were used to avoid truncated-tool-output comparison errors. Screenshot/log hashes are recorded; no captured-photo hash is claimed.

## Minimal proposal — not implemented

Subject to owner approval, update the shared CameraX version from 1.4.1 to a version containing the documented fix (1.5.2 minimum), keeping all CameraX modules aligned, and repeat this baseline before changing OCR/Barcode/ML models. First verify actual dependency resolution and installed APK provenance. This is a proposed library update, not a verified fix in MoneyLens. If a separate comparison AVD is needed, create it explicitly and keep this AVD unchanged. Neither dependency changes nor a new AVD were implemented.

STOP after this emulator preliminary run. Physical camera acceptance still requires the intended real device and real capture evidence. No Gate 2B work is authorized or started by this report.
