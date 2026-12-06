# Current Goal — Hisab AI Implementation Prompt

**Status:** Active — re-audit and implement the AI prompt features in the Android app. Do not treat as complete.
**Updated:** 2026-12-06
**Branch:** `feat/p6-secure-onboarding` (never push to main/production).

## Objective

Audit and implement the features and shortcuts from `designs/final/AI_IMPLEMENTATION_PROMPT.md` in their appropriate Hisab screens, while preserving core accounting, ledger, permissions, and existing data behavior. Keep each prompt item classified honestly as Exists, Partial, or Missing, and only count a shortcut as done when it opens a working destination.

## Progress

- Reclassified Other Income reports from Missing to Partial after verifying the app’s admin-only transaction register and the Worker’s stored fields. The transaction list exists, but category/item reporting, report filters/exports, and a complete reporting contract do not. Snapshot: 26 Exists, 34 Partial, 6 Missing.
- Stable release `v1.1.42` is published. Commit `45807ae` passed signed Android tests/build/lint and APK validation; tag workflow published the APK to GitHub Releases and OTA. APK: https://github.com/saikatx21/hisab/releases/download/v1.1.42/hisab-v1.1.42-release.apk. Overall objective remains active.
- Services error panels now include a Retry action that reruns the existing workspace read for service items, rate cards, projects and timesheets. F-97 remains Partial; static diff check passed and CI verification is pending.
- Finance entry follow-up: Android now offers bank-account creation, new loan-disbursement and fixed-asset-purchase forms. UPI/card methods can be mapped to active company bank accounts; each sale snapshots the selected account and appears in its transaction history and bank register without a duplicate voucher. Worker regression tests pass (7 banking, 5 finance reports, 18 API recovery); Android build awaits CI because this workspace lacks Java/Gradle. Migration `0054` is authored but not deployed. F-51 remains Partial because cheque support is absent.
- Books now has a searchable Loan Statement shortcut. Admins select a company loan and view the Worker-recorded payment rows, including its authoritative principal/interest split. Refresh/retry and session/company guards are included. The current API returns only the 500 newest payments and offers no range filter or pagination, so F-79 remains Partial. Counts remain 26 Exists, 34 Partial, 6 Missing.

- Party Groups now render in a refreshable dialog with loading, empty, fetch-error/retry states and existing session/admin guards. This closes one F-07 list gap; F-07 remains Partial pending other dynamic detail/report lists. No Worker/API/domain changes.
- Item-detail report dialogs now refresh through their current endpoints and expose retry on load failure; CSV/PDF share buttons stay disabled until a result loads. No report calculations or accounting behavior changed.
- Global Search now shows retryable load errors separately from empty results, keeps same-session cached results visible after refresh failure and clears party data when the auth/company session changes.
- Item Details now includes an inline current-month movement report using the existing stock report and posted adjustment data. It is labeled “This Month · All Godowns” because the API does not provide movement location; no stock values are recalculated. F-46 stays Partial for location-specific transaction filtering.
- The linked-company switcher now distinguishes empty data from failed requests and supports pull-to-refresh/retry without changing the existing link/switch operations.
- Shared section headings, row titles and empty-state titles now run through the existing Title Case formatter. It preserves `FY` and `P&L`; subtitles, amounts, IDs and stored values are unchanged. F-95 remains Partial for standalone chips/buttons and remaining dynamic inputs.
- Company legal-name, merchant UPI-name and company-user display-name inputs also title-case on blur. Usernames, VPA addresses and company codes remain unchanged.
- Item default stock-location names also title-case when the editor field loses focus.
- Party balance report errors now have a visible Retry action; failed requests remain errors and never become zero balances.
- Title Case follow-up: item category, party-group name and group-label editors title-case on blur with the existing formatter. Existing validation/save normalization, identifiers and ledger behavior are unchanged. Counts remain 26 Exists / 33 Partial / 7 Missing; this closes only one slice of F-95.
- Menu Godown Management now lists company-scoped locations through the existing `GET /locations` endpoint and allows inventory writers to add locations through `POST /locations`. The dialog has refresh, retry, loading, empty and error states, and rejects stale responses after a company/session switch. No Worker source, API contract, migration, stock value or ledger behavior changed. F-50 and F-97 remain Partial because other destinations/list surfaces are still incomplete.
- Latest static verification: `git diff --check` passed; Python `xml.etree.ElementTree` parsed `android/app/src/main/res/values/strings.xml`. `where.exe java` returned exit 1, so Android Gradle compilation was unavailable. No tests were run in this slice.
- Party Details now exposes a visible Retry row when the existing party-ledger request fails; pull-to-refresh remains available. Retry calls the same server read and never converts failure to a zero balance. F-97 remains Partial until all list surfaces are covered.
- Home transaction and party read errors now have separate messages and visible Retry rows that rerun the existing Home refresh path. F-97 remains Partial while other list and background-sync paths need review.
- Expanded `DisplayText`'s preserved-token list for domain acronyms (`FIFO`, `DR`, `CR`, `VPA`) and date-format tokens (`DD`, `MM`, `YY`, `YYYY`), plus common `HTTPS`, `JSON`, `PIN`, `UI` and `URL` abbreviations. Saved data is not rewritten. F-95 remains Partial pending a full label/input audit.
- The admin company-card preview now shares the rendered card as a PNG using the existing FileProvider authority and a dedicated cache path with read-only chooser grants. The preview switches to Basic Details before capture. No company data fields or backend APIs changed; F-61 remains Partial because email and uploaded-logo data are unavailable.
- Menu → My Business now includes admin-only read-only Other Income and Expense Categories. Category rows open their existing company-scoped transaction history. All lists support refresh/retry and distinct loading/empty/error states; no local financial calculations or posting were added. F-50 remains Partial for other unavailable destinations.
- More → Cash, Bank & Assets now exposes read-only loan-account and fixed-asset directories backed by the existing company-scoped endpoints. Server EMI, outstanding principal, asset cost and accumulated depreciation are displayed as returned; no client calculations or posting flows were added. Both lists have refresh/retry/empty/error states and scope guards. F-51 remains Partial because the cheque feature has no data model or route.
- Expanded `DisplayText`'s preserved-token list for the app's domain acronyms (`FIFO`, `DR`, `CR`, `VPA`) and date-format tokens (`DD`, `MM`, `YY`, `YYYY`), plus common `HTTPS`, `JSON`, `PIN`, `UI` and `URL` abbreviations. This affects presentation only; saved data is not rewritten. F-95 remains Partial pending a full label/input audit.
- Pull-to-refresh (approved): added AndroidX SwipeRefreshLayout 1.2.0 on Home, Items, and the shared pushed-page container. Home, Items, Dashboard, Item Details, Parties, Party Statement, Party Balance drill-down, the Party Statement picker, open Books reports, company users, Recycle Bin parties, Services, Global Search and Bank Accounts reload through existing paths; the party balance search filter survives refresh, and request/session guards prevent stale results. Refresh indicators stop on completion/error/cancellation. Static verification is pending; local Android compilation is unavailable because Java is missing. F-07 remains Partial until remaining dynamic detail/report lists are wired.
- The prompt contains 66 feature IDs (F-01 through F-97; gaps in numbering are intentional). F-11 was rechecked against the live Home quick-link code and corrected to Exists because all four requested actions route correctly. F-45 now has app-bar Settings, filter and overflow actions, reusing existing routes; audit status corrected to Exists. F-63 now has Basic Details and Business Details tabs backed by the existing tenant profile response; edit writes remain limited to the existing allowed contact fields. F-95 title-cases displayed item-unit and stock-summary labels and normalizes party/item/business names on field blur; stored IDs and unit codes remain unchanged.
- Fresh 66-ID audit recorded in `docs/AI_IMPLEMENTATION_AUDIT.md`: **26 Exists, 33 Partial, 7 Missing**. These are current snapshot counts; the final completion audit must revisit each status after implementation and include shortcut destinations.
- Implemented locally across Home, Dashboard, Items, Reports/Books, and Menu: Home segmented/swipe views and party activity; actionable transaction rows; supported report-backed dashboard summaries and charts; searchable/pinnable reports; item browsing tabs, details and report shortcuts; menu/settings search and user management; PDF table/layout improvements; and touch/launcher shortcuts. See dated entries in `PROGRESS.md` for evidence and limitations for each slice.
- Latest profile slice: More now lets an admin edit the existing company legal name, phone and address with Save/Cancel, using only the already-whitelisted `/settings` fields. F-61/F-63/F-64/F-67 remain Partial because tabs, email/logo, remaining metadata and visibility controls are not available. No Worker or database schema change.
- Audit cross-check corrected F-44: the existing `ITEM_ACTIVITY` report is Item Wise P&L with server-reported gross profit and working Books/Stock shortcuts; only custom additional fields remain missing from that prompt row (item sharing stays removed per user instruction).
- Business Card now includes an accessible contact-card readiness meter and tip based on saved name, phone and address (F-62 Missing→Partial); it is not a whole-profile or compliance score.
- Godown filter: user approved an additive company-scoped Worker response backed by existing FIFO lot location IDs. `GET /items/location-stock` now supplies exact milli-unit quantity text and carrying value per item/location; Android Items and Item Details consume those server values without a schema migration or local stock calculation. The selector is blocked while local queued sales remain unsynced, with a clear message that server FIFO snapshots cannot reflect them. `git diff --check`, `node --check worker/src/index.js`, and Android XML parsing pass. Java is unavailable locally, so Android build/runtime verification remains pending; no production deploy/build has happened.
- Current F-42 follow-up: `GET /items` now returns the already-stored, company-scoped `purchase_price_paise`; Android's existing parser and Room cache can consume it. Worker regression tests cover field inclusion and tenant scope. The user's later request removed the item-share button, so it must stay removed. Reserved/Available Qty remains unavailable because no reservation data exists. Android build verification is not available locally.
- Local Room/background sync: the app already had a Room catalogue, party and report cache plus offline sale queue. Added a periodic, network-constrained refresh for active catalogue, parties and up to 12 recently viewed `/reports/` routes; it uses the encrypted saved session, rechecks admin/company scope, and updates snapshots in place. A transaction prevents catalogue refresh from restoring stock while offline sales are queued. No schema migration, ledger posting, or local balance math was added. Android release verification passed after fixing a Kotlin type-inference error. Commits `a2efebc` and `3f2c65b` are pushed, and tag `v1.1.40` completed signed CI, GitHub Release upload and OTA publication. The APK is https://github.com/saikatx21/hisab/releases/download/v1.1.40/hisab-v1.1.40-release.apk.
- Home batch groundwork: Home reads its sales register and paired debtor/creditor balances from company-scoped Room snapshots first, then refreshes from the existing server endpoints. Balance amounts are never calculated on-device. Added a policy test for server-vs-cache selection; GitHub Android tests, signed release assembly, lint and package validation passed on `3f2c65b`.
- Home shortcuts now include direct routes from transaction Show All to Bank Accounts, Recycle Bin and Invoice Print Settings. Party Settings now opens party management directly from both Home entry points. Batch 1 (A–C) remains in progress; no batch is complete yet, and the single-push/stable-release gate stays closed.
- Current Android-only prompt slices: Home Show All/Books expose All Transactions through the existing posted-voucher Day Book; thin native scrollbars are enabled in Home, Items and pushed pages; item edit forms present names through the shared title-case formatter; admins can edit and share a company card with a readiness meter, using tenant-scoped contact fields and GSTIN opt-in; success messages use dark pill feedback anchored above available tab actions. Audit counts are **26 Exists, 33 Partial, 7 Missing**; Batch 1 (A–C) remains in progress.
- The prompt audit is written in `docs/AI_IMPLEMENTATION_AUDIT.md`; it records all 66 feature IDs and existing shortcuts. Shortcut destinations and statuses still need verification as each partial feature is implemented; some missing gaps require server/domain support rather than UI-only placeholders.
- The v1.1.40 snapshot was released. v1.1.41 is now released with the Bank Accounts shortcut work; signed Android CI passed. This does not mark the overall AI prompt implementation complete or count any incomplete feature batch as complete.
- Home Bank Accounts shortcut: added an admin-visible account directory, masked account numbers, used existing company-scoped bank-account API data, and opened it from Home Show All and More. Commit `70d4504` passed signed Android CI; stable v1.1.41 is published at https://github.com/saikatx21/hisab/releases/tag/v1.1.41 and OTA. Codemagic status was not independently verified. F-16 remains Partial for unsupported Bill-wise P&L/SMS settings.
- Home party shortcut follow-up: `ea887e7` routes both Party Settings entries to the existing party-management screen instead of the generic More tab. `3cffeca` and `32ce134` introduce shared 2.5-second Snackbar success feedback for party/item create/edit/group/deactivate/transaction, item-photo upload and stock adjustment. These three commits are local and unpushed pending the three-batch delivery gate; only `git diff --check` and source-reference checks have run. Android/JDK/Gradle are unavailable locally.
- All Parties Report slice: Home Party Show All opens a searchable company-scoped directory with debtor/creditor balances from existing server reports and correct empty/error copy. It includes inactive parties because `/parties` defaults to all records. Missing balance rows are interpreted as zero only because the Worker report filters zero balances; no balance arithmetic is done on-device. Static `git diff --check` passed. F-25 and F-71 remain Partial for unimplemented/unsupported items; Batch A–C is not complete. This slice is local and unpushed. The searchable Books report catalogue now links to the same All Parties Report and recognizes the report name in search. Report tables now pass party, item, supplier, category, account, location and voucher-type names through the shared Title Case formatter. Home payment modes also use it, retaining UPI capitalization. Identifiers and amounts are preserved; an existing stock-transfer test now expects title-cased location names. F-95 remains Partial.
- Batch counter: **0/3 feature batches complete**. The Room/background refresh work is foundation work, not counted as a feature batch. The v1.1.40 delivery requested by the user ships the current reviewed snapshot only; the broader implementation goal remains active.
- Requirements that need unsupported data remain Partial/Missing: do not fabricate reserved/available quantity, godown filtering, invoice balances, sales orders, unsupported reports, or routes/data not present in the app.

- F-06 shared success feedback: success messages across party/item operations, import/export, company/user/settings, company switching/deletion, party restore and sign-out use a 2.5-second Snackbar; the helper anchors above a visible primary pill. Loading/errors remain unchanged, and 2FA success remains in its recovery-code modal flow. F-06 remains Partial for unconverted/inline flows.
- Root-tab primary actions: each of the four actual root tabs now has a pill action. Dashboard and More expose Start a Sale in phone and tablet shells and hide it on pushed screens; Home and Stock retain their existing contextual pills. F-05 is classified Exists, pending Android build/runtime verification.

## Existing Shortcuts / Entry Points (Current Local Evidence)

- Root navigation in current `shell_nav.xml`: Home, Dashboard, Items (Stock), and Menu (More); root tabs retain visited fragment state. Books is a pushed report destination; pushed detail/report pages use back navigation and hide root navigation.
- Home: Transactions/Parties segmented switch with swipe; transaction quick links (Add Transaction, Sale Report, Transaction Settings, Show All); party quick links (Party Statement, Import Party, Party Settings, Show All); sale/party FAB; transaction Show All routes to supported sale, bank, book, settings and recycle-bin destinations; party Show All routes to party management/import, debtor and creditor breakdowns; transaction overflow and party details use existing routes.
- Dashboard: debtor, creditor, profit, stock, bank, expense, loan and sales graph entries open report-backed drilldowns where an existing report route exists.
- Items/Stock: Stock tools sheet, item/stock Show All report sheet, Products/Services/Categories/Units browsing, search and filters, add-item FAB, long-press multi-select actions, item detail, import/export/reconcile/adjust/scan, and Android launcher shortcuts for supported stock actions/reports.
- Reports/Books: searchable report catalogue, pin/unpin for supported reports, report-specific filters, and CSV/PDF preview/share actions where available.
- Menu: grouped business/cash-bank/utility entries, global menu search, searchable Settings rows, admin User Management and invoice format settings.
- Not all reference shortcuts are supported: unsupported network, online store, loyalty, SMS/reminders, additional fields, order reports, and unavailable accounting reports remain explicit gaps.

## Current Worktree / Delivery

- Work is on `feat/p6-secure-onboarding`, four local commits ahead of origin (`ea887e7`, `3cffeca`, `32ce134`, `44f49fd`), plus uncommitted Android/audit/progress changes. Keep the single push and stable-release gate until all three feature batches are complete; never push to `main`, `master`, or `production`.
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

### Godown Management files inspected/changed

- `worker/src/locations.js` and `worker/src/index.js` — confirmed the existing company-scoped list/create response and server permission routes; not changed.
- `android/app/src/main/java/com/example/pos/net/PosApi.kt` — added session-authenticated location list parsing and create request.
- `android/app/src/main/java/com/example/pos/ui/shell/MoreFragment.kt` — added Menu → Godown Management with refresh/retry, empty/error states, and an inventory-writer-only Add Godown action.
- `android/app/src/main/res/values/strings.xml` — added Godown Management labels and states.
- `docs/AI_IMPLEMENTATION_AUDIT.md`, `docs/ARCHITECTURE_MAP.md`, `PROGRESS.md` — updated F-50/F-97 evidence and implementation map.

### Earlier slices documented in progress

- Home and shell: `HomeFragment.kt`, `HomePartyBalanceCachePolicy.kt`, `HomePartyBalanceCachePolicyTest.kt`, `ShellActivity.kt`, `ShellDestination.kt`, `MoreFragment.kt`, related layouts and destination tests.
- Dashboard: `DashboardFragment.kt`, dashboard policies, existing report endpoints and tests.
- Items/stock: `StockFragment.kt`, `StockQuickAction.kt`, `StockQuickActionPolicyTest.kt`, catalogue and item-detail policies/tests.
- Reports/PDF: `BooksFragment.kt`, `BookReportPresentation.kt`, `ReportRenderer.kt`, `ReportPdfLayoutPolicy.kt` and related tests.
- Menu/settings: `MoreFragment.kt`, `SettingsSearchPolicy.kt`, Worker auth/settings routes and tests.

## Verification Boundary

Do not say Android tests/build passed until the exact Gradle command runs successfully. A SQLite simulation validates the ALTER statement but does not replace a Room migration test or Android compile. Record Worker check commands and results in `PROGRESS.md`.
