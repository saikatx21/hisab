# Current Goal — Hisab AI Implementation Prompt

**Status:** Paused while the authorized Android + Worker stable build is completed; resume only when the user asks. Do not treat as complete.
**Updated:** 2026-12-06
**Branch:** `feat/p6-secure-onboarding` (never push to main/production).

## Objective

Audit and implement the features and shortcuts from `designs/final/AI_IMPLEMENTATION_PROMPT.md` in their appropriate Hisab screens, while preserving core accounting, ledger, permissions, and existing data behavior. Keep each prompt item classified honestly as Exists, Partial, or Missing, and only count a shortcut as done when it opens a working destination.

## Progress

- The prompt contains 66 feature IDs (F-01 through F-97; gaps in numbering are intentional).
- Last consolidated working inventory: **7 Exists, 35 Partial, 24 Missing**. This is provisional; historical totals in older Progress entries conflict and need one fresh 66-row audit before final counts are reported.
- Implemented locally across Home, Dashboard, Items, Reports/Books, and Menu: Home segmented/swipe views and party activity; actionable transaction rows; supported report-backed dashboard summaries and charts; searchable/pinnable reports; item browsing tabs, details and report shortcuts; menu/settings search and user management; PDF table/layout improvements; and touch/launcher shortcuts. See dated entries in `PROGRESS.md` for evidence and limitations for each slice.
- Current F-42 follow-up: Android item cards show the cached unit as a theme-aware pill, saved sale price, cached purchase price, stock availability and a share action. Reserved/Available Qty remains unavailable because no reservation data exists. A Room 6→7 additive migration caches nullable purchase price; existing rows remain NULL until catalogue refresh. This is not yet Android-build verified.
- Approval is pending to add the already-stored, company-scoped `purchase_price_paise` field to `GET /items`. Until it is implemented, the item list cannot supply purchase price for offline caching.
- Requirements that need unsupported data remain Partial/Missing: do not fabricate reserved/available quantity, godown filtering, invoice balances, sales orders, unsupported reports, or routes/data not present in the app.

## Existing Shortcuts / Entry Points (Current Local Evidence)

- Root navigation: Home, Dashboard, Items, and Menu; root tabs retain visited fragment state; pushed report/detail pages use back navigation and hide the root tab bar.
- Home: Transactions/Parties segmented switch with swipe; transaction quick links and three-column Show All sheet; add-sale FAB; party quick links and party Show All sheet; add-party FAB; party rows open statements; dashboard-style home cards and transaction overflow actions use existing report/settings routes.
- Dashboard: debtor, creditor, profit, stock, bank, expense, loan and sales graph entries open report-backed drilldowns where an existing report route exists.
- Items/Stock: Stock tools sheet, item/stock Show All report sheet, Products/Services/Categories/Units browsing, search and filters, add-item FAB, long-press multi-select actions, item detail, import/export/reconcile/adjust/scan, and Android launcher shortcuts for supported stock actions/reports.
- Reports/Books: searchable report catalogue, pin/unpin for supported reports, report-specific filters, and CSV/PDF preview/share actions where available.
- Menu: grouped business/cash-bank/utility entries, global menu search, searchable Settings rows, admin User Management and invoice format settings.
- Not all reference shortcuts are supported: unsupported network, online store, loyalty, SMS/reminders, additional fields, order reports, and unavailable accounting reports remain explicit gaps.

## Current Worktree / Delivery

- Work is on `feat/p6-secure-onboarding`, tracking origin. Do not push to `main`, `master`, or `production`.
- Current release checkpoint includes Android and Worker changes; the legacy website is explicitly excluded.
- The worktree has many unrelated and sensitive untracked files. Stage only reviewed task-specific paths. Never stage `.env`, `otpserver.env`, logs, APKs, customer data, or unrelated design assets.
- No commit or push has been made for this local batch. No stable APK was built for this batch.
- Android Gradle wrapper/installation is unavailable here, so Android unit tests and compilation are unverified. Worker tests and static checks are available through Node.
- Worker baseline correction in this continuation: updated the field-encryption fixture to apply migration `0052_item_party_attribution.sql`, which the company-scoped party activity query now needs. Updated the bank-account test to verify the real sensitive-data contract (no account number in create response; authorized detail GET returns decrypted value). The focused suite passes 16/16 and full Worker `test:unit` passes 693/693.

## Next Steps

1. Complete F-42 with the additive catalogue API field only after explicit approval; add a company-scoped Worker regression test.
2. Verify the Room 6→7 migration and item/share implementation; run available Worker and static checks.
3. Update `docs/ARCHITECTURE_MAP.md` and `PROGRESS.md` with exact files, evidence, and limitations.
4. Re-audit all 66 prompt IDs in one table and reconcile stale totals.
5. Report that Android build verification needs CI/device. Do not claim the overall implementation complete or publish a release while scope/verification remains open.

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
- `worker/src/index.js` — `GET /items` currently omits purchase price, while item detail includes it; the list-response change is awaiting approval.
- `worker/test/api-recovery.test.js` — existing item-list/detail and tenant-separation fixtures; planned regression test for the list field.

### Earlier slices documented in progress

- Home and shell: `HomeFragment.kt`, `ShellActivity.kt`, `ShellDestination.kt`, related layouts and destination tests.
- Dashboard: `DashboardFragment.kt`, dashboard policies, existing report endpoints and tests.
- Items/stock: `StockFragment.kt`, `StockQuickAction.kt`, `StockQuickActionPolicyTest.kt`, catalogue and item-detail policies/tests.
- Reports/PDF: `BooksFragment.kt`, `BookReportPresentation.kt`, `ReportRenderer.kt`, `ReportPdfLayoutPolicy.kt` and related tests.
- Menu/settings: `MoreFragment.kt`, `SettingsSearchPolicy.kt`, Worker auth/settings routes and tests.

## Verification Boundary

Do not say Android tests/build passed until the exact Gradle command runs successfully. A SQLite simulation validates the ALTER statement but does not replace a Room migration test or Android compile. Record Worker check commands and results in `PROGRESS.md`.
