# Group 3 — frontend implemented, Figma PARTIAL
2026-11-09

Kotlin created:
- ui/screens/profile/AccountSecurityScreen.kt
- ui/screens/camera/SnapInboxScreen.kt
- ui/components/Group3Asset.kt
- androidTest/Group3UiTest.kt

Kotlin modified:
- navigation/MoneyLensNavHost.kt
- ui/screens/profile/ProfileScreen.kt

Routes: Profile > Bảo mật -> account_security; Profile > Snap Inbox -> snap_inbox. Back pops navigation. Inbox uses existing shared bottom bar and capture opens existing Camera/permission route. No alternate bar or exported deep link added.

Security: header, original shield/cat hero, five setting rows, local-device card, logout explanation. All security operations explicitly unavailable, no active protection/session claim, no biometric/PIN/auth storage.
Inbox: header/original cat/circle/dot, actual presentation pending count, three filters, empty explanation, fixture receipt/cart/bag rows, status, sorting sheet, unsupported-processing sheet and capture callback. Production input empty: no pending-image repository exists. No production fixtures, finance writes, upload/sync/AI/backend. Source hero claim adjusted for security truthfulness.

Original assets now downloaded successfully through cmd curl after initial PowerShell MCP timeouts; see ASSET_MANIFEST.csv. No whole-screen screenshot is app UI. Local asset guard avoids crash on absent packaging; missing render is not considered accepted.

Validation:
- Final production app and Android Test APK build shell-69 SUCCESS (build-final.json).
- Full instrumentation shell-67 OK (27 tests), 99.512s: Group3 8, Group2 5, navigation 3, transaction safety 11. All original preferences preservation assertions pass.
- Final contrast-only adjustment: MoneyLensTextButton for Inbox actions, explicit readable logout tint; harness dark OS icon appearance set. Final Group3 rerun shell-72 PASS 8/8, 44.632s (tests-final.json).
- Initial 26-test run had one lazy-scroll selector failure at 150%; test fixed to performScrollToNode. Later full 27-test run passed.
- Only emulator-5556. No clear data, uninstall, backups or emulator-5554 access.

19 fresh full-window captures under screenshots/group3, final contrast rerun replaces same names. MainActivity production NavHost captured for both routes in Light. Other captures mount actual production screens in a Scaffold harness: Security Light/Dark/150% top+bottom; Inbox empty and fixture Light/Dark/150%; item/sort sheets. These are not all full production graph appearance captures. Keyboard N/A (no editable fields). Scrolling tested; alternate physical screen widths/foldables NOT VERIFIED.

Visual comparison: VISUAL_COMPARISON.html renders 390×844 source beside captures scaled to 390px width; viewport height differs, so no pixel-parity claim. References retained as PNG base64 and full design contexts. Visually inspected Security light/dark, Inbox fixture light and empty large; illustrations render. Other variants available for review; exhaustive asset-geometry certification NOT COMPLETE.

Remaining visual differences:
- Security safety copy/unsupported controls intentionally replace misleading source enabled toggles and active-session claim.
- Hero/card heights, typography wrapping, native chip shapes, fills and spacing differ; Inbox source hero is blue, current semantic container differs.
- Receipt lines/row tile colors and mascot slot geometry need precise source metrics.
- Capture native fill differs from source gradient.
- Current-device card does not yet span full source width.
- Fixture scroll content exceeds viewport; capture reachable by scrolling. Source fixture says 05 with three shown rows; isolated test uses 03 actual pending items.
- Shared navigation canonical remains open; source fixture list screenshots are screen harnesses without the shared bar, production-empty Inbox does include it.
- Dark source/empty/sheet frames were not supplied; no dark Figma acceptance inferred.
- System bar production appearance and alternate-size acceptance remain open.

Group 3 functional frontend gate achieved; final rerun 8/8 PASS; visual gate PARTIAL, never FIGMA VERIFIED. Whole-project UI is not complete.
Group 4: source parity corrections above; notification settings; auth/onboarding, finance/savings, statistics/settings, plus Group2 navigation canonical and confirmation backdrop.
