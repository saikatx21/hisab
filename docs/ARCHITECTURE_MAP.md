# Project Architecture and Feature Map

**Purpose:** Fast navigation from a product feature to its implementation, storage, and verification files. Read this map first, then inspect the listed files and their callers; it is a directory, not a replacement for code review or the functional specification.

**Current shape:** Android Kotlin/XML client + legacy browser client → Cloudflare Worker API → Cloudflare D1. R2 stores optional item images. Android has an offline Room catalogue and queued sales.

**Android path shorthand:** `android/.../<path>` expands to `android/app/src/main/java/com/example/pos/<path>`. Resource paths are written under their full `android/app/src/main/res/...` location.

## Request and data flow

```text
Android app ─┐
             ├─ HTTPS/JSON or CSV/XLS/XLSX → worker/src/index.js → domain modules → D1 / R2
Legacy web ──┘                                      │
                                                   └→ worker/src/ledger.js for financial postings
```

- `worker/src/index.js` owns HTTP routing, permission gates, request orchestration, and most endpoint handlers. Keep domain calculations in the focused modules below.
- `worker/src/auth.js` enforces server-side permissions. Client visibility checks are UX only.
- `worker/src/ledger.js` builds/posts journal entries. Financial features must preserve double-entry and use this service.
- `worker/migrations/` contains ordered D1 schema changes. Never edit applied migrations or `0006_user_rbac_audit.sql`; add a separately reviewed migration when approved.
- Android `PosApi.kt` is the API adapter. `PosDb.kt`/entities are the offline cache, not the source of truth for posted books.

## Feature → implementation → verification

| Feature | Worker/API and domain files | Android / browser files | Main tests and data |
|---|---|---|---|
| HTTP routing, health, compatibility and error recovery | `worker/src/index.js`, `worker/src/client-update.js`, `worker/src/auth.js` | `android/.../net/PosApi.kt`, `web/config.js` | `worker/test/api.test.js`, `worker/test/worker-load.test.js`, `worker/test/api-recovery.test.js`, `worker/test/client-update.test.js` |
| Sign-in, company creation/switching, roles, sessions, MFA, OTP, encrypted fields | `worker/src/userauth.js`, `worker/src/auth.js`, `worker/src/otp.js`, `worker/src/totp.js`, `worker/src/crypto.js`, `worker/src/email.js`, routes in `index.js` | `android/.../net/PosApi.kt` (API errors for authenticator enrollment), `android/.../ui/shell/MoreFragment.kt` (factor-specific email/TOTP prompts and setup errors), `android/.../auth/SessionCredentialStore.kt`, `android/.../auth/SessionAuthPolicy.kt`, `android/.../ui/shell/PartiesFragment.kt` (secure sign-in state), `android/.../res/values/strings.xml` (factor-specific copy) | `worker/test/userauth.test.js`, `multi-firm-http.test.js`, `auth-legacy.test.js`, `auth-session-http.test.js`, `auth-migration.test.js`, `signup-otp-http.test.js` (email OTP, password-confirmed TOTP setup, and enrollment), `security-http.test.js`, `field-encryption.test.js`; migrations `0018`, `0024`, `0037`–`0038`, `0046`, `0048` |
| Item catalogue, category, item create/edit, active/inactive status, item images, XLS/XLSX/CSV item import | `worker/src/items.js` validation, `worker/src/bulkimport.js` seven-column template mapping, generated Hisab IDs, exact rupee parsing, `worker/src/spreadsheet-import.js` first-sheet workbook conversion and routes in `worker/src/index.js`; existing items are skipped unless reconciliation is enabled, then stock moves through FIFO ledger adjustments and stock-value differences are reported without revaluation | `android/.../ui/shell/StockFragment.kt` (one import action with reconciliation option and touch quick actions), `ItemDetailsFragment.kt` (category and saved item-master edit; detail reports; stock adjustments stay ledger-backed), `CatalogAdapter.kt`, `android/.../net/PosApi.kt`, `android/.../res/layout/fragment_stock.xml`, `dialog_item_create.xml`, `ImportFileReader.kt`, `ImportFileTypePolicy.kt`, `ImportTemplatePolicy.kt`, `ImportReportPolicy.kt`, `android/.../item/ItemDetailsPolicy.kt`, `ItemCategoryPolicy.kt`; Room `Db.kt` caches category and milli-unit stock | `worker/test/items.test.js`, `bulkimport.test.js`, `bulk-import-http.test.js`, `reports.test.js`; Android tests `ItemCategoryPolicyTest`, `ImportFileTypePolicyTest`, `ImportReportPolicyTest`, `ImportTemplatePolicyTest`; migrations `0003`, `0025`, `0049` |
| Item-wise/category-wise/item-by-party sales, purchases, returns and stock movement reports | `worker/src/reports.js` (`reportItemActivity`, `reportItemPartyActivity`, `reportStockRegister`) and `worker/src/index.js` (`GET /reports/item-activity`, `/reports/item-party-activity`, `/reports/stock`, `reports.view`); uses saved document amounts, explicit company-scoped party links and dated stock events; `0052_item_party_attribution.sql` backfills credit-sale links only from `party_invoices` and does not guess historical suppliers from names | `android/.../ui/shell/BooksFragment.kt`, `ItemDetailsFragment.kt` (item-specific report shortcuts), `BookReportPresentation.kt` (item/category/party rollups, date filters and shared CSV/PDF report rendering); `ItemActivityReportPolicy.kt`, `ItemPartyReportPolicy.kt` and `ItemStockReportPolicy.kt` filter by Hisab item ID; item stock history also reads saved stock-out adjustments from `GET /stock-adjustments` and uses the stock API's current `qty` for closing quantity | `worker/test/report-recovery.test.js`, `worker/test/api-recovery.test.js`, `worker/test/party-ledger-http.test.js`; Android `BookReportPresentationTest`, `ItemActivityReportPolicyTest`, `ItemPartyReportPolicyTest`, `ItemStockReportPolicyTest`; migrations `0052` |
| Stock, FIFO valuation, opening stock, adjustments, bulk count reconciliation, locations and transfers | `worker/src/fifo.js`, `worker/src/quantity.js` (three-decimal fixed-point quantities), `worker/src/locations.js`, `worker/src/ledger.js`, `worker/src/bulkimport.js`, `worker/src/reports.js`, routes in `worker/src/index.js`; count reconciliation previews deltas, resolves by Product ID, Item Code, or an unambiguous Item Name, requires purchase price or total paise cost for increases, and posts changes through ledger-backed FIFO adjustments. The stock report includes item category, prices, active/minimum-stock status and FIFO movements, with server-grouped category quantities and values; `/reports/stock?filter=low_stock` returns active reorder alerts only; `/reports/stock-transfers` reads dated transfers with source/destination locations and carried FIFO value | `android/.../ui/shell/StockFragment.kt` (touch actions for create, adjust, import, reconcile, bulk-add, barcode scan, reports and seven-column item CSV export), `StockQuickAction.kt`, `AppShortcutAction.kt`, `LauncherShortcutRegistry.kt` (runtime launcher shortcuts for item creation, stock actions, stock reports, catalogue and bulk stock add), `ShellActivity.kt` (shortcut routing), `BooksFragment.kt` (stock summary, category summary, low-stock, stock-detail and stock-transfer entries), `BookReportPresentation.kt`, `ReportRenderer.kt` (shared CSV/PDF and stock item CSV), `StockAdjustPolicy.kt`, `StockQuantityPolicy.kt` (exact milli-unit API conversion, formatting and whole-unit sale availability), `StockItemExportPolicy.kt` (Hisab IDs, exact paise prices, FIFO quantity/value, import-compatible headings), `CatalogAdapter.kt`, `ImportTemplatePolicy.kt`; stock cache `android/.../data/Db.kt` (Room 5→6 preserves milli-units) | `worker/test/quantity.test.js`, `worker/test/fifo.test.js`, `worker/test/reports.test.js`, `stock-adjustments-http.test.js`, `stock-transfers-http.test.js`, `bulk-import.test.js`, `bulk-import-http.test.js`; Android `BookReportPresentationTest`, `StockQuickActionPolicyTest`, `StockItemExportPolicyTest`, `ImportTemplatePolicyTest` |
| Sales, invoices, payment splits, credit sales and receipts | `worker/src/index.js`, `worker/src/bill.js`, `worker/src/gst.js`, `worker/src/ledger.js`, `worker/src/upi.js` | `android/.../MainActivity.kt`, `android/.../payment/Payment.kt`, `PaymentDraft.kt`, `CreditSalePolicy.kt`, `UpiQrPolicy.kt`, `android/.../ui/BillPrinter.kt`, `web/app.js`, `web/bill.js` | `worker/test/bill.test.js`, `gst.test.js`, `web-charge.test.js`, `split-payment-live.test.js`, `upi.test.js`, `upi-http.test.js`; migration `0007` |
| Purchases, supplier returns, debit notes and inventory cost | `worker/src/index.js`, `worker/src/gst.js`, `worker/src/fifo.js`, `worker/src/ledger.js` | Browser sales/admin surfaces where present: `web/app.js`, `web/admin.js` | `worker/test/debit-note-http.test.js`, `vendor-tds-tcs-http.test.js`, `gst.test.js`, `fifo.test.js`; migrations `0008`, `0026`–`0027` |
| Refunds, sales returns and credit notes | `worker/src/refunds.js`, `worker/src/gst.js`, `worker/src/fifo.js`, `worker/src/ledger.js`, routes in `index.js` | `web/app.js`, `web/bill.js`; Android payment/sale surfaces | `worker/test/refunds.test.js`, `web-refund.test.js`, `credit-note-http.test.js`; migration `0004` and company scope `0027` |
| Parties, groups, statements, party opening balances, receipts/payments and party invoices | `worker/src/parties.js`, `worker/src/ledger.js`, `worker/src/bulkimport.js`, routes in `worker/src/index.js`; CSV/XLS/XLSX import requires a name, generates a missing code, defaults missing Dr/Cr and party type to customer, maps DR to sundry debtor/customer and CR to sundry creditor/supplier, and posts opening balances through an opening voucher | `android/.../ui/shell/PartiesFragment.kt` (edit and soft-delete from the party ledger, asks for a default opening-balance direction, clears stale filters after import, and offers a party CSV template), `PartyDetailsFragment.kt`, `ImportFileReader.kt`, `ImportFileTypePolicy.kt`, `ImportTemplatePolicy.kt`, `ImportReportPolicy.kt`, `android/.../party/PartyPolicy.kt`, `PartyDetailsPolicy.kt`, `PartyGroupPolicy.kt`, `PartyTransactionPolicy.kt`, `CustomerLookupPolicy.kt`, `CustomerCachePolicy.kt`, `android/app/src/main/res/values/strings_party.xml` | `worker/test/parties.test.js`, `parties-http.test.js`, `customers-http.test.js`, `party-ledger-http.test.js`, `bulkimport.test.js`, `bulk-import-http.test.js`; Android tests `ImportFileTypePolicyTest`, `ImportReportPolicyTest`, `ImportTemplatePolicyTest`; migrations `0019`–`0023`, `0049` |
| Services, rate cards, projects, timesheets, service invoices, WIP and revenue recognition | `worker/src/services.js`, `worker/src/projects.js`, `worker/src/ledger.js`, routes in `index.js` | `android/.../ui/shell/ServicesFragment.kt`, `ServiceWorkspacePolicy.kt`, `android/.../net/ServiceWorkspaceData.kt` | `worker/test/services.test.js`, `service-rate-cards-http.test.js`, `projects.test.js`, `projects-http.test.js`, `service-posting-foundation.test.js`, `service-billing-gating.test.js`, `service-billing-gating-migration.test.js`, `service-invoice-http.test.js`, `advance-receipt-ledger.test.js`, `service-receipt-http.test.js`, `service-tds-receipt-http.test.js`, `service-wip-ledger.test.js`, `service-wip-http.test.js`, `service-over-time-ledger.test.js`, `service-over-time-http.test.js`; migrations `0009`–`0017` |
| GST returns and tax reports | `worker/src/gst.js`, `worker/src/gstr.js`, `worker/src/reports.js`, `worker/src/ledger.js`, routes in `index.js` | `android/.../ui/shell/BooksFragment.kt`, `ReportRenderer.kt`, `BookReportPresentation.kt`, `web/reports.js`, `web/reports.html` | `worker/test/gst.test.js`, `gstr.test.js`, `reports.test.js`, `api-report-http.test.js`, `new-reports-http.test.js`, `report-recovery.test.js` |
| Trial balance, P&L, balance sheet, registers, server-aggregated daily sales trend and operational reports | `worker/src/reports.js`, `worker/src/ledger.js`, routes in `index.js` (`GET /reports/sales-trend`, `reports.view`) | `android/.../ui/shell/BooksFragment.kt`, `DashboardFragment.kt`, `SalesTrendChartView.kt`, `ReportRenderer.kt`, `web/reports.js`, `web/reports.html` | `worker/test/ledger.test.js`, `fy.test.js`, `reports.test.js`, `new-reports-http.test.js`, `api-report-http.test.js`, `report-recovery.test.js` |
| Banking, loans, expenses and fixed assets | `worker/src/loans.js`, `worker/src/reports.js`, `worker/src/ledger.js`, routes in `index.js` | `android/.../ui/shell/BooksFragment.kt`, `ReportRenderer.kt` | `worker/test/banking-http.test.js`, `loans-http.test.js`, `expenses-http.test.js`, `fixed-assets-http.test.js`, `reports.test.js`; migrations `0039`, `0041`–`0044` |
| Company backup export and private signed APK updates | `worker/src/company-export.js` exports JSON and XLS; `worker/src/client-update.js` serves APKs and accepts authenticated first-writer-wins CI uploads into `IMAGES` R2; routes in `worker/src/index.js`; GitHub Actions and Codemagic make signed branch builds, then both publish tagged releases through the same Worker endpoint | `android/.../net/PosApi.kt` downloads/checks APK and XLS; `MoreFragment.kt` saves JSON/XLS or renders a PDF backup; `data/CompanyBackupPdf.kt` paginates PDF records; `ShellActivity.kt` opens Android's user-confirmed APK installer; `data/CompanyExportPolicy.kt` protects export preconditions | `worker/test/company-export.test.js`, `worker/test/client-update.test.js`; Android `CompanyExportPolicyTest`, `UpdateNoticePolicyTest`; no migration |
| TDS/TCS, vendor tax and reconciliation | `worker/src/services.js`, `worker/src/ledger.js`, `worker/src/index.js` | `android/.../ui/shell/BooksFragment.kt`, `ReportRenderer.kt` | `worker/test/tds.test.js`, `tds-receipt-ledger.test.js`, `service-tds-receipt-http.test.js`, `vendor-tds-tcs-http.test.js`, `advance-receipt-ledger.test.js`; migration `0047` |
| Android navigation, Home/POS workbench, offline sync, search, settings, theme and device security | Worker API modules above; `worker/src/auth.js`, `client-update.js` | `android/.../MainActivity.kt` (POS catalogue filters and persistent sale feedback), `ShellActivity.kt`, `ShellDestination.kt`, `HomeFragment.kt` (sale-first Home and local queue status), `GlobalSearchFragment.kt`, `MoreFragment.kt`, `DisplayText.kt`, `ThemeManager.kt`, `ThemeDialog.kt`, `android/app/src/main/res/layout/activity_main.xml`, `fragment_home.xml`, `view_home_sell_action.xml`, `sync/SyncWorker.kt`, `QueueRecoveryPolicy.kt`, `security/InactivityLockController.kt`, `InactivityPolicy.kt`, `RootWarningDetector.kt`, `update/UpdateNoticePolicy.kt`, `UpdateNoticeStore.kt`, `data/Db.kt`, `CatalogScopePolicy.kt` | Android tests in `android/app/src/test/java/com/example/pos/`; Worker auth/recovery/client-update tests above |

## Worker source module index

`index.js` is the route/handler hub. Other files own focused logic:

| File | Responsibility |
|---|---|
| `auth.js`, `userauth.js`, `otp.js`, `totp.js`, `crypto.js`, `email.js` | API authorization; user/session lifecycle; one-time codes; MFA; field protection; transactional email |
| `bill.js`, `gst.js`, `ledger.js`, `refunds.js`, `fifo.js` | Bill rendering; tax math; journal construction/posting; reversal/refund rules; inventory costing |
| `items.js`, `parties.js`, `bulkimport.js`, `spreadsheet-import.js`, `images.js`, `locations.js` | Master validation; CSV/workbook row parsing; image storage; stock locations |
| `services.js`, `projects.js`, `upi.js`, `loans.js` | Service billing/tax rules; projects and timesheets; UPI helpers; loan calculations |
| `reports.js`, `gstr.js` | Ledger and operations reports; GST return data |
| `client-update.js`, `company-export.js` | Private APK release metadata/streaming and company-scoped JSON backup snapshots |

## Android source module index

All paths below start at `android/app/src/main/java/com/example/pos/`.

| Package / files | Responsibility |
|---|---|
| `MainActivity.kt`; `net/PosApi.kt`, `net/ServiceWorkspaceData.kt` | App entry and Worker API client/data adapters |
| `ui/shell/ShellActivity.kt`, `ShellDestination.kt`, `BindingFragment.kt`, `Sections.kt`, `DashboardFragment.kt`, `SalesTrendChartView.kt` | Navigation shell, Home · Stock · Dashboard · Books · More destinations, read-only dashboard, accessible sales graph, common cards/rows and user-confirmed signed APK update install flow |
| `ui/shell/HomeFragment.kt`, `GlobalSearchFragment.kt`, `MoreFragment.kt` | Sale-first Home workbench, search, settings/account/admin hub and company backup export |
| `ui/shell/StockFragment.kt`, `CatalogAdapter.kt`, `ItemDetailsFragment.kt`, `ImportFileReader.kt`, `ImportFileTypePolicy.kt`, `ImportTemplatePolicy.kt`, `ImportReportPolicy.kt`, `CatalogLoadPolicy.kt` | Catalogue, item create/edit, stock operations, reconciliation/addition templates and cache loading |
| `ui/shell/PartiesFragment.kt`, `PartyDetailsFragment.kt`, `ImportFileReader.kt`, `ImportFileTypePolicy.kt`, `ImportTemplatePolicy.kt`, `ImportReportPolicy.kt`; `res/values/strings_party.xml` | Party list, import template, ledger and transaction screens and text |
| `ui/shell/ServicesFragment.kt`, `ServiceWorkspacePolicy.kt` | Service, project and timesheet workspace |
| `ui/shell/BooksFragment.kt`, `ReportRenderer.kt`, `BookReportPresentation.kt` | Books, report requests and report display |
| `ui/Adapters.kt`, `DisplayText.kt`, `BillPrinter.kt`, `Totals.kt`, `ThemeManager.kt`, `ThemeDialog.kt` | Shared UI presentation, receipt printing, totals and theme |
| `auth/SessionCredentialStore.kt`, `auth/SessionAuthPolicy.kt` | Local secure session state and role-aware UI affordances |
| `data/Db.kt`, `data/CatalogScopePolicy.kt`, `data/CompanyExportPolicy.kt`, `data/CompanyBackupPdf.kt` | Room offline catalogue and tenant/company cache scope; guards and PDF rendering for company backup export |
| `sync/SyncWorker.kt`, `sync/QueueRecoveryPolicy.kt` | Background upload and offline queue recovery |
| `payment/Payment.kt`, `PaymentDraft.kt`, `CreditSalePolicy.kt`, `UpiQrPolicy.kt` | Payment models, draft validation and payment policy |
| `party/PartyPolicy.kt`, `PartyDetailsPolicy.kt`, `PartyGroupPolicy.kt`, `PartyTransactionPolicy.kt`, `CustomerLookupPolicy.kt`, `CustomerCachePolicy.kt` | Party validation, transaction, group, search and cache rules |
| `item/ItemDetailsPolicy.kt`, `stock/StockAdjustPolicy.kt`, `search/GlobalSearchPolicy.kt` | Item, inventory adjustment and search policies |
| `security/InactivityLockController.kt`, `InactivityPolicy.kt`, `RootWarningDetector.kt`; `update/UpdateNoticePolicy.kt`, `UpdateNoticeStore.kt` | Device security and client update notices |

## Persistence and migration index

Migrations apply in numeric order under `worker/migrations/`.

| Migration range | Main area |
|---|---|
| `0001`–`0005` | Initial books, ledger foundations, items/images, refunds, actor identity |
| `0006` | User RBAC/audit; protected path: never edit |
| `0007`–`0008` | Sale payment modes and supplier returns |
| `0009`–`0017` | Service pricing, projects, timesheets, invoices, receipts, WIP and over-time revenue |
| `0018`–`0024` | User sessions, parties, party transactions/invoices/groups, companies |
| `0025`–`0027` | Tenant scoping for catalogue and financial/credit-note records |
| `0036`–`0039` | Company settings, username/company links, ledger accounts |
| `0040`–`0049` | Locations, bank accounts, loans, expenses, fixed assets, stock transfers, security, vendor TDS/TCS, OTP/WebAuthn, and item/party import template fields |
| `0050`–`0051` | Three-decimal fixed-point inventory quantities for FIFO stock lots and stock adjustments |
| `0052` | Explicit party attribution on sales and purchases for item-by-party activity; backfills only credit invoices with an existing party-invoice link |

Tests mirror these features in `worker/test/`: auth/company/security (`auth-*`, `userauth`, `multi-firm`, `security-http`, `field-encryption`); inventory (`items`, `fifo`, `bulkimport`, `bulk-import-http`, `stock-adjustments`, `stock-transfers`); accounting/sales (`ledger`, `bill`, `gst`, `web-charge`, `web-refund`, `refunds`, `credit-note`, `debit-note`, `split-payment-live`, `upi`); parties (`parties`, `party-ledger`, `customers`); services/projects (`services`, `projects`, `service-*`, `advance-receipt-ledger`, `tds-receipt-ledger`); compliance/reports (`gstr`, `tds`, `vendor-tds-tcs`, `reports`, `new-reports`, `api-report`, `report-recovery`, `fy`); finance (`banking`, `loans`, `expenses`, `fixed-assets`); and API/client (`api`, `api-recovery`, `worker-load`, `client-update`). `worker/package.json` defines the unit and server-backed suites. Android policy/unit tests mirror domain decisions in `android/app/src/test/java/`.

## Build, deploy and operating files

- `worker/wrangler.jsonc`: Worker identity, compatibility date and D1/R2 bindings.
- `worker/package.json` / `package-lock.json`: Worker scripts and dependencies.
- `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/app/build.gradle.kts`: Android modules and build/signing configuration.
- `codemagic.yaml`: Android verification and signing; pushes to `feat/p6-secure-onboarding` trigger the stable `com.hisab.pos` APK with the permanent release key, while `v*` tags trigger release builds.
- `web/index.html`, `app.js`, `config.js`, `bill.js`: browser POS client; `admin.html`/`admin.js`: browser admin; `reports.html`/`reports.js`: browser reports.
- `Indian-BookKeeping-Software-Functional-Spec.md`: product behavior; `PROGRESS.md` and `RESUME-HERE.md`: current work/checkpoint context; `ROADMAP.md`: program roadmap.

## How to extend this map

For a feature change, update the relevant row with every changed entry point, domain module, UI surface, migration, and regression test. For a new feature, add a row and update the module/persistence indexes as needed. For a removed or moved feature, remove or correct its old paths. Keep paths repo-relative and verify them with `rg --files`; never list secret values or sample customer rows.
