# Dashboard verification — 2026-11-06

## Implemented
Home: official Home V2 hierarchy, semantic Light/Dark palette, compact header/spending card, saved max-five quick categories, real week/day selection, real recent transactions and detail navigation. Month link opens a real local calendar.
Statistics: actual month/quarter/year ranges with previous/next, income/expense totals, donut/legend, daily or monthly bars, explicit empty states, calendar link and system report share.
Account: guest variant (no demo identity), original mascot/decor/icons, finance/settings groups, login/privacy/notification routes, explicit unavailable notices, durable Light/Dark/System selector, CSV export through Android CreateDocument.

## Evidence
- Production APK and instrumentation APK built; :app:testDebugUnitTest PASS.
- Six new JVM tests: five summary/period/trend/CRUD snapshot cases, one CSV quoting/formula-prefix/empty-header case.
- Final production version: shell-30 direct instrumentation, 4 tests x 4 configurations = 16 PASS (108s).
- Configurations: Light390 1170x2532@480; Dark360 1080x2340@480; Light360 1080x2340@480; Dark390 1170x2532@480.
- final-{configuration}/: ten full-device screenshots each, captured from the emulator with UiAutomation, including Home, Statistics, guest Account, calendar, period states, bottom/scroll states and theme sheet.
- final-{configuration}-fixture/: separate synthetic fixture chart screenshots. These are explicitly QA data, not production dataset evidence.
- Additional shell-32 focused scroll/theme-choice plus startup/auth/permissions regression: 6 PASS, 51s, Dark360.
- scroll-check-dark360/: improved bottom captures, actual forced Dark/Light choices. Empty Home action is asserted visible after scrolling to the final item.
- Manual CSV: Profile -> Export -> Android Downloads picker -> SAVE -> success notice. Download/MoneyLens-2026-11-06.csv copied to MoneyLens-empty-export-20261106.csv (93 bytes, UTF-8 BOM + eight-column header).
- Original device overrides restored to 1080x2340, density480, night yes.
- Install only via adb install -r; direct am instrument. No connected UTP runner, uninstall or data clear.
- Dashboard navigation checks the original transaction preference file hash before/after. At this checkpoint the actual dataset is empty; that does not recover data lost in the earlier Stage1 incident.
- Persist/reload/CRUD tests use unique private QA preference namespaces, removed only after the test. Chart fixtures never touch production transactions.

## Comparison and intentional differences
High-fidelity context/screenshots and variables read directly. Visually inspected Light/Dark, narrow/wide captures and populated charts.
- Fixed calendar SVG layer mapping after screenshot inspection.
- Reused the official Statistics house asset for the account/navigation Home icon: the exported Account Home group rendered as a person, contrary to the reference screenshot.
- Original Home uses text glyphs and a clover, not a header cat. Kept those exact Home glyphs; original cat PNGs are used in Statistics/Account.
- Native status/gesture bars replace Figma's fake 9:41/status glyphs. Safe touch targets and the native navigation inset add vertical space; narrow screens scroll.
- Real current dates, zero values, neutral no-spend cells and empty charts intentionally replace Figma demo amounts and colored demo days.
- Guest profile intentionally replaces sample identity/email and Edit profile with local-mode text and Login.
- Trend follows the selected period (days in month, months in quarter/year), rather than showing the reference's fixed six sample months.
- Previous/next period controls, guest messaging and local-mode footer differ from the static prototype to support real use.
- Pixel-perfect identity is not claimed; native text metrics, small spacing and safe-area heights differ. Major hierarchy, assets, palette and functional data behavior are implemented and device-verified.
- Goals, authentication backend, app lock, actual scheduled reminders and AI remain explicitly unavailable. Financial options/categories/wallets/budgets are now implemented in the subsequent local finance slice; see ../finance/RESULTS.md. CSV explicitly exports transactions only.

## Files
Production: HomeScreen.kt, AnalyticsScreen.kt, SpendingCalendarScreen.kt, ProfileScreen.kt, MoneyLensNavHost.kt, MainActivity.kt, Theme.kt, AppearanceSettings.kt, DesignComponents.kt, DashboardArtwork.kt, MoneyLensBottomBar.kt, SpendingSummary.kt, TransactionExport.kt; original downloaded SVG/PNG assets under app/src/main/assets/figma.
Tests: SpendingSummaryTest.kt, TransactionExportTest.kt, DashboardScreensTest.kt, DashboardChartsTest.kt, TransactionSummaryStoreTest.kt; StartupNavigationTest.kt selectors updated for the new Account labels.
Documentation: MIGRATION_STATUS.md, this directory.
TransactionStore.kt and the existing transaction JSON format were not modified in the dashboard or finance slices.

## Final integrated finance recheck

After connecting Budget/Wallets/Categories, the actual final APK passed 5 dashboard/transaction/chart tests × all four Light/Dark 360/390 configurations (20/20). Additional finance UI and storage/startup runs bring final device evidence to 33 successful executions. Build/unit suite passed. See ../finance/RESULTS.md, ../finance/final-instrumentation.log and ../finance/SCREENSHOTS.md for final captures and the expanded file inventory. Earlier screenshots above remain the dashboard checkpoint, not the newest finance integration.
