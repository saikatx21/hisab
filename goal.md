# Current Goal — Hisab AI Implementation Prompt

**Status:** Active — re-audit and implement the AI prompt features in the Android app. Do not treat as complete.
**Updated:** 2026-12-06
**Branch:** `feat/p6-secure-onboarding` (never push to main/production).

## Objective

Audit and implement the features and shortcuts from `designs/final/AI_IMPLEMENTATION_PROMPT.md` in their appropriate Hisab screens, while preserving core accounting, ledger, permissions, and existing data behavior. Keep each prompt item classified honestly as Exists, Partial, or Missing, and only count a shortcut as done when it opens a working destination.

## Progress

- The prompt contains 66 feature IDs (F-01 through F-97; gaps in numbering are intentional).
- Fresh 66-ID audit recorded in `docs/AI_IMPLEMENTATION_AUDIT.md`: **21 Exists, 36 Partial, 9 Missing**. These are current snapshot counts; the final completion audit must revisit each status after implementation and include shortcut destinations.
- Implemented locally across Home, Dashboard, Items, Reports/Books, and Menu: Home segmented/swipe views and party activity; actionable transaction rows; supported report-backed dashboard summaries and charts; searchable/pinnable reports; item browsing tabs, details and report shortcuts; menu/settings search and user management; PDF table/layout improvements; and touch/launcher shortcuts. See dated entries in `PROGRESS.md` for evidence and limitations for each slice.
- Current F-42 follow-up: `GET /items` now returns the already-stored, company-scoped `purchase_price_paise`; Android's existing parser and Room cache can consume it. Worker regression tests cover field inclusion and tenant scope. The user's later request removed the item-share button, so it must stay removed. Reserved/Available Qty remains unavailable because no reservation data exists. Android build verification is not available locally.
- Local Room/background sync: the app already had a Room catalogue, party and report cache plus offline sale queue. Added a periodic, network-constrained refresh for active catalogue, parties and up to 12 recently viewed `/reports/` routes; it uses the encrypted saved session, rechecks admin/company scope, and updates snapshots in place. A transaction prevents catalogue refresh from restoring stock while offline sales are queued. No schema migration, ledger posting, or local balance math was added. Android release verification passed after fixing a Kotlin type-inference error. Commits `a2efebc` and `3f2c65b` are pushed, and tag `v1.1.40` completed signed CI, GitHub Release upload and OTA publication. The APK is https://github.com/saikatx21/hisab/releases/download/v1.1.40/hisab-v1.1.40-release.apk.
- Home batch groundwork: Home reads its sales register and paired debtor/creditor balances from company-scoped Room snapshots first, then refreshes from the existing server endpoints. Balance amounts are never calculated on-device. Added a policy test for server-vs-cache selection; GitHub Android tests, signed release assembly, lint and package validation passed on `3f2c65b`.
- Home shortcuts now include direct routes from transaction Show All to Bank Accounts, Recycle Bin and Invoice Print Settings. Party Settings now opens party management directly from both Home entry points. Batch 1 (A–C) remains in progress; no batch is complete yet, and the single-push/stable-release gate stays closed.
- The prompt audit is written in `docs/AI_IMPLEMENTATION_AUDIT.md`; it records all 66 feature IDs and existing shortcuts. Shortcut destinations and statuses still need verification as each partial feature is implemented; some missing gaps require server/domain support rather than UI-only placeholders.
- The v1.1.40 snapshot was released. v1.1.41 is now released with the Bank Accounts shortcut work; signed Android CI passed. This does not mark the overall AI prompt implementation complete or count any incomplete feature batch as complete.
- Home Bank Accounts shortcut: added an admin-visible account directory, masked account numbers, used existing company-scoped bank-account API data, and opened it from Home Show All and More. Commit `70d4504` passed signed Android CI; stable v1.1.41 is published at https://github.com/saikatx21/hisab/releases/tag/v1.1.41 and OTA. Codemagic status was not independently verified. F-16 remains Partial for unsupported Bill-wise P&L/SMS settings.
- Home party shortcut follow-up: `ea887e7` routes both Party Settings entries to the existing party-management screen instead of the generic More tab. `3cffeca` and `32ce134` introduce shared 2.5-second Snackbar success feedback for party/item create/edit/group/deactivate/transaction, item-photo upload and stock adjustment. These three commits are local and unpushed pending the three-batch delivery gate; only `git diff --check` and source-reference checks have run. Android/JDK/Gradle are unavailable locally.
- Batch counter: **0/3 feature batches complete**. The Room/background refresh work is foundation work, not counted as a feature batch. The v1.1.40 delivery requested by the user ships the current reviewed snapshot only; the broader implementation goal remains active.
- Requirements that need unsupported data remain Partial/Missing: do not fabricate reserved/available quantity, godown filtering, invoice balances, sales orders, unsupported reports, or routes/data not present in the app.

## Existing Shortcuts / Entry Points (Current Local Evidence)

- Root navigation: Home, Stock, Dashboard, Books and More; root tabs retain visited fragment state; pushed report/detail pages use back navigation and hide the root tab bar.
- Home: Transactions/Parties segmented switch with swipe; transaction quick links (Add Transaction, Sale Report, Transaction Settings, Show All); party quick links (Party Statement, Import Party, Party Settings, Show All); sale/party FAB; transaction Show All routes to supported sale, bank, book, settings and recycle-bin destinations; party Show All routes to party management/import, debtor and creditor breakdowns; transaction overflow and party details use existing routes.
- Dashboard: debtor, creditor, profit, stock, bank, expense, loan and sales graph entries open report-backed drilldowns where an existing report route exists.
- Items/Stock: Stock tools sheet, item/stock Show All report sheet, Products/Services/Categories/Units browsing, search and filters, add-item FAB, long-press multi-select actions, item detail, import/export/reconcile/adjust/scan, and Android launcher shortcuts for supported stock actions/reports.
- Reports/Books: searchable report catalogue, pin/unpin for supported reports, report-specific filters, and CSV/PDF preview/share actions where available.
- Menu: grouped business/cash-bank/utility entries, global menu search, searchable Settings rows, admin User Management and invoice format settings.
- Not all reference shortcuts are supported: unsupported network, online store, loyalty, SMS/reminders, additional fields, order reports, and unavailable accounting reports remain explicit gaps.

## Current Worktree / Delivery

- Work is on `feat/p6-secure-onboarding`, three local commits ahead of origin (`ea887e7`, `3cffeca`, `32ce134`). Do not push to `main`, `master`, or `production`; retain the one-push gate until all three feature batches are complete.
- Current release checkpoint includes Android and Worker changes; the legacy website is explicitly excluded.
- The worktree has many unrelated and sensitive untracked files. Stage only reviewed task-specific paths. Never stage `.env`, `otpserver.env`, logs, APKs, customer data, or unrelated design assets.
- F-42 API/test/map changes shipped in v1.1.40. The Worker list endpoint change is pushed but was not deployed to production.
- This checkout lacks a local Android Gradle wrapper/JDK; GitHub Actions and Codemagic supplied signed verification. Targeted Worker tests pass 17/17. The Worker unit suite reports 690/693 locally with three auth-session HTTP 500s outside changed paths; this remains an open baseline/environment issue.
- Current local Android changes passed `git diff --check` and targeted source-reference checks only. Do not claim Android compilation, tests or runtime behavior passed; verification must occur in CI after the planned batch push.
- Earlier Worker baseline correction: updated the field-encryption fixture to apply migration `0052_item_party_attribution.sql`, which the company-scoped party activity query needs, and corrected the bank-account test to ensure create responses do not leak account numbers. The previous full Worker `test:unit` run passed 693/693. Current F-42 `node --check src/index.js` and `node --test test/api-recovery.test.js` pass; 17/17.

## Next Steps

1. Complete the row-by-row audit for all 66 IDs against current Android screens, Worker data and shortcut destinations; replace stale counts with evidence.
2. Implement each supported Partial/Missing feature in its intended screen, grouped A–J, preserving later user changes and existing accounting behavior.
3. Add regression checks for each implementation slice and run available Worker/static verification. Android build verification requires CI because this checkout has no Java or Gradle wrapper.
4. Update `docs/ARCHITECTURE_MAP.md`, `PROGRESS.md` and this goal card after each slice.
5. Re-audit all IDs before marking the goal complete; keep unsupported or ambiguous behavior explicitly open rather than claiming it exists.

## Files / Sources Used So Far

### Product and workflow references

- `AGENTS.md` (user-supplied working rules and phase/ledger constraints).
- `Indian-BookKeeping-Software-Functional-Spec.md` (current checkout's functional spec; inventory/catalogue, stock valuation, reports and party/accounting constraints are relevant).
- `PROGRESS.md` (current resume card and historical verification notes).
- `docs/ARCHITECTURE_MAP.md` (feature-to-file map).
- `designs/final/AI_IMPLEMENTATION_PROMPT.md` (66 feature IDs; F-42 requires item name, unit, share, sale/purchase prices and stock).
- Hisab app-state and ponytail skill guidance was applied for project context and minimal implementation; no dependency was added.

### Current F-42 files inspected/changed

- `android/app/src/main/java/com/example/pos/data/Db.kt` — ProductEntity cache and Room 6→7 migration.
- `android/app/src/main/java/com/example/pos/net/PosApi.kt` — parse purchase-price paise from catalogue response.
- `android/app/src/main/java/com/example/pos/ui/shell/CatalogAdapter.kt` — sale/purchase/stock display and Android share chooser.
- `android/app/src/main/java/com/example/pos/ui/shell/CatalogSharePolicy.kt` — share identifier fallback.
- `android/app/src/main/res/layout/item_catalog_row.xml` and `android/app/src/main/res/values/strings.xml` — tile controls and copy.
- `android/app/src/test/java/com/example/pos/CatalogSharePolicyTest.kt` — share identifier regression test.
- `worker/src/index.js` — `GET /items` now includes stored purchase price.
- `worker/test/api-recovery.test.js` — regression assertions cover the list field and differing company-scoped values.

### Earlier slices documented in progress

- Home and shell: `HomeFragment.kt`, `HomePartyBalanceCachePolicy.kt`, `HomePartyBalanceCachePolicyTest.kt`, `ShellActivity.kt`, `ShellDestination.kt`, `MoreFragment.kt`, related layouts and destination tests.
- Dashboard: `DashboardFragment.kt`, dashboard policies, existing report endpoints and tests.
- Items/stock: `StockFragment.kt`, `StockQuickAction.kt`, `StockQuickActionPolicyTest.kt`, catalogue and item-detail policies/tests.
- Reports/PDF: `BooksFragment.kt`, `BookReportPresentation.kt`, `ReportRenderer.kt`, `ReportPdfLayoutPolicy.kt` and related tests.
- Menu/settings: `MoreFragment.kt`, `SettingsSearchPolicy.kt`, Worker auth/settings routes and tests.

## Verification Boundary

Do not say Android tests/build passed until the exact Gradle command runs successfully. A SQLite simulation validates the ALTER statement but does not replace a Room migration test or Android compile. Record Worker check commands and results in `PROGRESS.md`.
