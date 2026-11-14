# Group 4 — frontend implemented; Figma visual acceptance PARTIAL
2026-11-09

## Inventory
55 catalog items: 55 IMPLEMENTED / 0 PARTIAL / 0 MISSING **in Code_Status only**. This changes source completeness for Onboarding03 and Notification Settings, not global visual completeness. FIGMA VERIFIED: 0. Figma_Status for corrected screens remains PARTIAL. Other Home, Transactions, Finance, Savings, Analytics and Camera AI bodies were not recertified.

## Kotlin
Modified:
- app/src/main/java/com/moneylens/app/ui/screens/auth/StartupScreens.kt
- app/src/main/java/com/moneylens/app/ui/screens/profile/AccountSecurityScreen.kt
- app/src/main/java/com/moneylens/app/ui/screens/camera/SnapInboxScreen.kt
- app/src/main/java/com/moneylens/app/navigation/MoneyLensNavHost.kt
Created:
- app/src/main/java/com/moneylens/app/ui/screens/profile/NotificationSettingsScreen.kt
- app/src/androidTest/java/com/moneylens/app/Group4UiTest.kt

No store/repository, OCR, CameraX, auth, scheduler, cloud, database or AI backend changes. PermissionScreens.kt unchanged.

## Implemented changes
Onboarding03: retained original Cafe/Shopping/receipt artworks, exact 131×125 source card metrics at 100%, image geometry and 13sp bold labels. Source gradient uses B8A9ED / F2E5F4 (.45) / FFFDF9 with source endpoint 294.704,756.547 in 390×844. Existing first two pages use the same gradient and large-text spacing policy. Large text adds vertical space before description/artwork/footer and grows memory-card caption area; skip has sufficient horizontal space. No mascot was added because 48:565 has none. Original arrow action and three indicators retained; native touch semantics say Tiếp tục.

Notification Settings: new notification_settings route from Profile > Thông báo, Back, hero/cat/bell, actual Android permission state refreshed on resume, four reminder rows, other choices, quiet-hours information sheet, Save explanation. Permission row opens original permission/notifications education unchanged; tested Để sau returns to settings. Unsupported scheduler/reminder/news/quiet-hours actions explain unavailability; no fake enabled toggles, persisted selections or success notices.

Security: narrowed header back slot; 154dp minimum hero/116dp art slot; safe two-line heading; source icon tiles/colors; 64dp row minimum; full-width current-device card and 13/10sp typography. Security unavailable copy retained. No active protection or authenticated session claim.

Inbox: source E7F1F8 light hero, 148dp minimum height, original 128px circle/dot and cat artwork slot, segmented selection group with Role.Tab; original tile colors for receipt/cart/bag; 91dp row minimum, 23px-style status pill source F8E5EF fill; source capture gradient E9ACBB -> D88EB0 and original camera icon. Native informational/sort sheets remain honest frontend actions. Empty state accurately reports no pending-image repository; fixtures stay in androidTest. Opening either screen never inserts data.

## Figma and assets
Fresh contexts plus screenshots: 4:37, 86:460, 48:565, 76:1617, 70:812, 79:3002, 4:127, 4:203, 67:8, 77:1725. Session 7388fb42-b6c7-4b93-98b0-26e8b42e93c1. Source references retained under figma/, full screen contexts retained for correction targets. ASSETS.md lists real files and provenance. No full-screen screenshot becomes app UI.

NAVIGATION_DECISION.md documents conflicting legacy text-glyph Home/Transactions and SVG Analytics/Profile/Inbox. Proposed SVG canonical for user decision. No shared bar styling changed. Active tint, highlight and differing geometry remain unresolved; no silent canonical selection.

## Verification
- Development group build shell-75 SUCCESS.
- Initial Group4 instrumentation shell-82: 13/13 PASS, 83.794s.
- Initial screenshot review found Skip clipping at large text and test harness scroll state retention. Fixed content padding, caption height and keyed harness, then rebuilt.
- Final build shell-86 SUCCESS: assembleDebug, assembleDebugAndroidTest, testDebugUnitTest. Unit task executed in earlier Group4 builds; final shell-86 is UP-TO-DATE for JVM tests. JVM case count not asserted.
- Final complete instrumentation suite shell-89: **41/41 PASS**, 174.126s, zero failures. Group4UiTest 13; Group3UiTest 8; Group2AppUiTest 5; BottomNavigationUiAuditTest 3; TransactionSafetyGateTest 11; CameraReceiptSaveUiE2eTest 1. Exact tool evidence in tests-final.json.
- Only emulator-5556, reinstall -r. No emulator-5554, clear-data, uninstall or backup operation.
- Test ContextWrapper namespaces isolate navigation fixtures; original transaction/finance/onboarding/appearance maps asserted unchanged. Screen fixtures are presentation-only.
- No editable fields: keyboard N/A. Large-text scrolling/action reachability asserted; 150% Onboarding03 title/description non-overlap measured.
- Physical alternate devices/window widths are NOT VERIFIED.

## Screenshots and comparison
38 fresh real-window captures from MainActivity under screenshots/group4. Production NavHost captures: security-production-light, inbox-production-light, notifications-production-light. Others mount production composables in a native Activity/Scaffold harness with overridden theme/font density and isolated fixtures; they are not full production-graph appearance screenshots. Onboarding uses its production full-window IntroStage.

VISUAL_COMPARISON.html pairs every capture with its source at equal displayed width (390px). Source artboard 390×844 vs native emulator viewport: equal width does **not** establish identical viewport or pixel parity. Light populated references are only structural context for Dark/150%/empty/sheet states because separate source frames were not supplied.

Known differences, therefore PARTIAL:
- Safety copy/unavailable labels replace Figma illustrative enabled switches, active security/session claim and example quiet hours.
- Native system bars/time/insets, source/device viewport ratios and scroll positions differ.
- Notification banner badge/permission-row geometry, native Save fill/icon and unsupported labels differ from source; no scheduler implied.
- Onboarding01 legacy skip backdrop and chart primitives still differ; all three pages are functionally consistent but not certified 1:1.
- Onboarding labels/native line boxes and 150% reflow differ from fixed source; large-text source absent.
- Security source tiles render in final 150% capture, readable original icon strokes confirmed. Security still uses semantic surfaces and native logout outline rather than source pink button; hero safety text changes layout. Exact mascot/circle geometry not certified pixel-identical.
- Inbox source 05 pending/three shown rows differs from truthful fixture 03; production is 00. Native chip/row metrics and contrast text differ. Shared navigation choice unresolved.
- Dark segmented-tab selection needs stronger visual distinction in a later visual pass; semantics tests pass but that is not a contrast certification. Some onboarding comparison captures are scrolled after action-reachability checks; source/device geometry cannot be certified from them. No source sheet/empty/Dark frames retrieved for these targets. Sheets/empty state are frontend implementations with no dedicated Figma parity claim.
- Group2 confirmation backdrop and dialog viewport/scrim scaling remain PARTIAL; untouched by this scope.

## Next work
User canonical-navigation decision; exact-viewport visual pass for corrected targets; source empty/sheet/Dark references if present. Then full audits of Home, Transactions, Finance, Savings, Analytics and Camera AI plus Group2 confirmation/success backdrop. No claim that project UI is 100% complete.
