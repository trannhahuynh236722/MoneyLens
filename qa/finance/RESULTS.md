# Local finance continuation — 2026-11-06

## Implemented behavior

- Budget: real monthly overall/category limits, month navigation, edit/remove, actual category spending and progress, in-app warning from 80%. Home reads the saved current-month overall limit. No sample budgets are inserted.
- Wallets: create/edit name, kind, original icon and opening balance; explicit default; reversible archive/restore; balances derived from assigned transactions plus transfers. Old transactions remain unassigned. Transfers require distinct active wallets and sufficient funds and do not create income/expense transactions.
- Categories: expense/income catalogs, search, create/edit icon/color/default, reversible archive/restore. Categories referenced by old transactions retain name/type; UI explains this and allows creating a new category. At least one active category per type is retained.
- Financial options: real navigation to wallets/budgets/categories and persistent default category/wallet selection. VND, Vietnamese number format, Monday week start and calendar-month budgets are explicitly fixed values.
- Manual transaction form: actual category/wallet pickers, default choices for new records, explicit wallet mapping for old records, same stable draft ID on retry, preserved original time/icon/note when editing. Cross-store save failure reports partial success instead of claiming the wallet was saved. Existing transaction search includes custom/historical categories.
- Account financial rows and Home spending card navigate to these screens. Existing startup/auth/search/theme/transaction routes remain.

## Preservation

FINANCE_STORAGE_PLAN.md was written before adding storage. TransactionStore.kt and transactions/items JSON fields are unchanged. Version-1 metadata lives in separate moneylens_finance/document_v1 with an immutable before-first-change rollback snapshot. Unsupported/corrupt documents are preserved and read-only. Serialized IO commits publish Compose state only after success. No auto-assignment or demo financial data is applied to production.

Actual transaction and finance preference files are SHA-256 checked before/after dashboard and fixture UI tests. Fixtures have unique private preference namespaces; cleanup deletes only those namespaces. Installs use adb install -r and tests use direct am instrument. No UTP connected tests, uninstall or clear-data command was used in this continuation. This does not recover the data potentially lost in the historical Stage1 incident.

## Design and visual review

Official Education high-fidelity context plus screenshots read: Budget 4:268, Wallets 73:1172, Categories 75:1339, Financial options 86:510; editor references 82:3793, 73:1243, 75:1462. Existing Theme Light/Dark variables and Manrope are reused. Original PNG mascots and layered category/wallet SVGs are bundled locally; no temporary Figma URLs are fetched at runtime.

Reviewed Dark360 screenshots for real empty finance routes, wallet/category editors, populated wallet transfers, saved budget, Home budget and existing-record editing. The final Light390 and dashboard matrix are recorded below after verification.

Differences from the static prototype: native status/gesture bars and scrollable keyboard-safe sheets; actual dates and empty states; guest/local mode; explicit previous/next months; no fabricated wallets or demo budget rows. Finance headers use a common back/title/subtitle layout; Budget has a separate month selector; native field/text metrics and small spacing differ. This is a functional local implementation with original artwork and shared theme, not a pixel-perfect certification of every finance frame.

## Tests

- FinanceModelsTest: three JVM tests for legacy categories/unassigned records, transfer conservation with edited/deleted transaction snapshots and monthly limits.
- FinanceStoreTest: three device tests for persistence/reload/rollback, unchanged legacy JSON, wallet association/archive, validation, historical category preservation and unsupported-version read-only behavior.
- FinanceScreensTest: three isolated device UI flows: create wallet/default → save assigned expense → transfer without inflated totals; custom category/default → transaction form → save monthly budget → reactive Home; edit transaction preserving ID/time/icon/note/wallet. Reloaded metadata equals the saved state.
- DashboardScreensTest now also follows real Home → Budget and Account → financial options/wallets/categories, opens/cancels editors and checks production data hashes.
- Early UI-test runs failed on off-screen selectors while the IME was open. Tests now scroll explicitly, select the correct Switch role, close the IME before final save and assert the actual resulting state. The new-wallet default checkbox initialization was also corrected (a null new ID must not match a null default ID).

## File inventory

New production:
- app/src/main/java/com/moneylens/app/data/FinanceModels.kt
- app/src/main/java/com/moneylens/app/data/FinanceStore.kt
- app/src/main/java/com/moneylens/app/ui/screens/finance/FinanceComponents.kt
- app/src/main/java/com/moneylens/app/ui/screens/finance/FinanceOptionsScreen.kt
- app/src/main/java/com/moneylens/app/ui/screens/finance/BudgetScreen.kt
- app/src/main/java/com/moneylens/app/ui/screens/finance/WalletsScreen.kt
- app/src/main/java/com/moneylens/app/ui/screens/finance/CategoriesScreen.kt

Modified integration: navigation/MoneyLensNavHost.kt; ui/screens/home/HomeScreen.kt; ui/screens/profile/ProfileScreen.kt; ui/screens/transaction/TransactionsScreen.kt; ui/screens/transaction/form/TransactionFormScreen.kt (all below app/src/main/java/com/moneylens/app).

New tests: app/src/test/java/com/moneylens/app/FinanceModelsTest.kt; app/src/androidTest/java/com/moneylens/app/FinanceStoreTest.kt; app/src/androidTest/java/com/moneylens/app/FinanceScreensTest.kt. Updated app/src/androidTest/java/com/moneylens/app/DashboardScreensTest.kt.

Original assets added under app/src/main/assets/figma: 50d64.svg, 2d88a.svg, 49d69.svg, fd77d.svg, bce62.svg, 763a6.svg, e52c3.svg, 0c385.svg, 4d6dd.svg, ff415.svg, 55c93.png, 3945e.png; wallet layers 840d9.svg, b9df8.svg, dcb29.svg, 41ac5.svg, d3dd5.svg, 34670.svg, f9835.svg, 53c83.svg, 9d536.svg, 4247e.svg, 66411.svg, 2dd09.svg, 9955e.svg.

Documentation: FINANCE_STORAGE_PLAN.md, MIGRATION_STATUS.md, qa/finance/*, dashboard checkpoint updates in qa/dashboard/*.

## Outstanding services and limits

Authentication/backend/sync, savings goals, app lock, AI/camera processing and actual scheduled reminders remain unavailable and are labeled accordingly. Budget rollover and scheduled notifications are not implemented. CSV export contains transactions only, not a full backup of wallet/category/budget metadata. Used categories cannot be renamed across transaction history without a future deliberate migration. Archived wallets retain balances/history; there is no destructive wallet deletion.

## Final execution evidence

- Production source build + unit tests + instrumentation build shell-45: BUILD SUCCESSFUL, 7s, 69 tasks. Subsequent test-only APK rebuild shell-49: exit 0. See build-and-unit-tests.log.
- Final integrated run shell-51: exit 0, 304.435s. DashboardScreensTest (3), TransactionSummaryStoreTest (1), DashboardChartsTest (1) all PASS at Dark360, Light390, Light360, Dark390: 20/20 test executions.
- FinanceStoreTest (3) + StartupNavigationTest (4): 7/7 PASS, Dark360, 42.047s.
- FinanceScreensTest: Dark360 shell-50 3/3 PASS, 36.953s; Light390 shell-51 3/3 PASS, 42.814s. Six successful local finance UI executions.
- Final overall evidence: 33 successful device test executions (20 dashboard/CRUD/chart + 6 finance UI + 7 storage/startup regression); unit suite also PASS. Failed development iterations are described above, not counted as passes.
- final-production-{dark360,light390,light360,dark390}: 18 fresh actual-data screenshots each, including Home/bottom/calendar, Statistics month/quarter/year/bottom, guest Account/bottom, forced appearance choices and finance routes/editors.
- final-production-{configuration}-fixture: two synthetic chart screenshots each; final-fixture-dark360/light390: finance flow captures. The fixture harness uses MoneyLensTheme and does not configure native status-bar icon colors; system-bar contrast is evaluated from the actual MainActivity production screenshots.
- Inspected original artwork, header metrics, Light/Dark card colors, 360dp wrapping, wallet/category/budget editors, populated charts and Home bottom action. No action is permanently hidden by the navigation bar; lower content scrolls into view.
- Device overrides restored: 1080x2340, density480, night yes. Actual financial file hash assertions passed. The production dataset remains empty.
- Full final direct output: final-instrumentation.log. Reproduction commands: RUN_TESTS.md. Historical/diagnostic folders are not the final evidence.
