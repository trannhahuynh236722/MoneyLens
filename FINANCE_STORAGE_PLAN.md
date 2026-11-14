# Local finance extension: preservation and rollback

This plan precedes implementation of Budget, Wallets and Categories.

## Existing transactions
Keep SharedPreferences transactions/items and the TransactionUi JSON fields exactly as they are. Do not rewrite existing transactions on feature initialization. Existing records have no wallet and must remain unassigned until the user explicitly selects one.

## Separate versioned metadata
Use a dedicated moneylens_finance preferences file with a version=1 JSON document. It stores category catalog/defaults, wallets/opening balances, monthly budgets, transaction-ID-to-wallet associations and local transfer records. Built-in categories are taxonomy, not demo transactions. Initial wallets and budgets are empty.

Load errors or unsupported versions make the finance store read-only and preserve the original text. Mutations are serialized with a Mutex, persist off the main thread, and publish state only after successful commit. Preserve an immutable before-first-change JSON snapshot in a rollback key.

## Cross-store transaction saves
Existing TransactionStore persists the transaction first. Then save its optional wallet association in finance metadata. If association persistence fails, keep the saved transaction and clearly report that the wallet was not saved. Keep one stable draft transaction ID across retry/recreation so retry updates the same transaction rather than adding a duplicate. Never claim an unassigned transaction belongs to a wallet.

Balances derive from opening balances plus currently existing assigned income/expense and transfers. Deleted transactions' orphan associations are ignored, so existing deletion remains safe without changing its storage format. Transfers live only in finance metadata and never inflate income/expense statistics.

## Category edits
Do not silently rename category labels in historical transactions. Permit name/type changes only for unused categories; permit icon/color changes and reversible archive for used categories. Keep archived metadata and historical totals. Show explicit guidance where historical rename is unavailable.

## Budgets
Store per-month overall and optional category limits. Derive actual spending from existing transactions. Missing budgets remain unset, not demo amounts. Do not claim OS notification scheduling or automatic rollover until implemented.

## Rollback
- Existing transaction storage needs no format migration and can be read by the pre-extension APK.
- Downgrading code ignores the separate finance metadata.
- For metadata rollback, first export current user data and copy the app-private finance preference file to a local backup; restore only the versioned finance document from its immutable rollback snapshot. Never restore transactions or the entire app-private archive automatically.
- If the snapshot contains initiallyAbsent=true, remove only document_v1 from the finance preferences; never restore that marker as a finance document.
- A metadata rollback can remove later wallets/budgets/assignments, so it is a deliberate recovery operation, not an error handler.
- Keep source/backups/stage1-close-20261106 artifacts intact. QA must use unique private namespaces and direct instrumentation; no UTP cleanup, pm clear or uninstall.
