# Android Feature Prompt Audit

Source: `designs/final/AI_IMPLEMENTATION_PROMPT.md`. Scope: native Android app only, following the user's later instruction to focus on the app and preserve its existing core logic. `Exists` means the current app has a usable equivalent; later Hisab-specific choices (five root tabs and no item-share action) take precedence over the reference layout.

## A. Global Shell

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-01 | Top-level business app bar, logo, name, premium, bell, settings | Partial | `HomeFragment.kt`, `ShellActivity.kt`, Home header | Business identity/settings exist; premium, notification destination and full common app bar are absent. |
| F-02 | Business/profile, settings, plans, notifications destinations | Partial | `HomeFragment.kt`, `MoreFragment.kt`, `ShellActivity.kt` | Profile/settings routes exist; plans and notifications have no backed destination/data. |
| F-03 | Bottom navigation, state preservation, pushed pages hide nav | Exists | `ShellActivity.kt`, `ShellDestination.kt` | Current Hisab shell has five tabs (Home, Stock, Dashboard, Books, More) per later user direction; tabs retain state and pushed pages hide root navigation. |
| F-04 | Pushed-screen back/title/subtitle/trailing action | Exists | `ShellActivity.kt`, `fragment_page.xml`, `Sections.kt` | Shared pushed-page header is implemented. |
| F-05 | One pill FAB per top-level tab | Partial | `HomeFragment.kt`, `StockFragment.kt`, shell pages | Contextual Home/Stock FABs exist; not every tab has one. |
| F-06 | Short success toast above FAB | Partial | `Sections.kt` (`success`), `PartiesFragment.kt`, `StockFragment.kt`, `ItemDetailsFragment.kt` | Party/item create/edit/group/deactivate/transaction and stock adjustment confirmations use a shared 2.5-second in-app Snackbar. Other actions and FAB anchoring still need consistent treatment. |
| F-07 | Loading, scrollbar, pull-to-refresh | Partial | `HomeFragment.kt`, `DashboardFragment.kt`, `BooksFragment.kt`, `StockFragment.kt` | Loading and refresh paths exist; consistent pull-to-refresh and thin scrollbar are not universal. |

## B. Home — Transactions

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-10 | Transactions/Parties segmented switch with swipe | Exists | `HomeFragment.kt`, `HomeSwipeFrameLayout.kt` | Full-screen swipe and selected-segment indication are implemented. |
| F-11 | Add transaction, sale report, transaction settings, Show All | Partial | `HomeFragment.kt` quick links | Add sale/report/settings and Show All exist; exact reference action set differs. |
| F-12 | Transaction search and filter | Exists | `HomeFragment.kt` search/filter | Current transaction list supports search and filter. |
| F-13 | Transaction card details/status/amount/actions | Partial | `HomeFragment.kt`, `HomeTransactionActionPolicy.kt` | Party/invoice/date/type/total and print/share/menu actions exist; paid/unpaid status chip and invoice-level balance are not tracked/allocated, and several transaction kinds are unsupported. |
| F-14 | Paid/unpaid, payout/payin, sale-order status meanings | Partial | `HomeFragment.kt`, `HomeTransactionActionPolicy.kt`, Worker sale-register API | Home shows sale/document type and payment mode, but not the reference paid/unpaid status chips; payout/payin and sale orders are not fully modeled. |
| F-15 | Add New Sale FAB | Exists | `HomeFragment.kt`, `ShellActivity.kt` | Opens the current POS sale flow. |
| F-16 | Transaction Show All grid and listed destinations | Partial | `HomeFragment.kt` (`showHomeMoreOptions`), `ShellActivity.kt`, `BankAccountsFragment.kt`, `MoreFragment.kt` | Home grid now routes Bank Accounts, Sale Register, Day Book, Cash Book, P&L, Balance Sheet, transaction settings, print settings and Recycle Bin. An All Transactions report, Bill-wise P&L and transaction SMS settings have no supported destination. |

## C. Home — Parties

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-20 | Network, statement, party settings, Show All links | Partial | `HomeFragment.kt`, `ShellActivity.kt`, `PartiesFragment.kt`, `PartyDetailsFragment.kt` | Party Settings now opens the existing party-management screen directly from both Home entry points; statement/import routes exist, but network-linked party service is absent. |
| F-21 | Party search/filter/overflow | Exists | `HomeFragment.kt`, `PartiesFragment.kt` | Search, filters and row actions are available. |
| F-22 | Party last activity and Get/Give amount | Exists | `HomeFragment.kt` (`partyCard`), `HomePartyBalanceCachePolicy.kt`, server-backed party-balance reports | Amount is right-aligned and the row shows Get/Give, settled ₹0, and last transaction date; server-calculated values are cached as a paired company-scoped snapshot for offline display. |
| F-23 | Network-linked marker | Missing | No Android party-network model/API found | No network relationship field or endpoint exists. |
| F-24 | Party FAB on party segment | Exists | `HomeFragment.kt` | FAB switches to add-party action. |
| F-25 | Loyalty, invite, party P&L, parties report, reminders, import | Partial | `HomeFragment.kt`, `PartiesFragment.kt`, `BooksFragment.kt` | Party import/statement exist; loyalty, invite/network, reminders and several reports are unavailable. |

## D. Dashboard

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-30 | Debtor/creditor tiles | Exists | `DashboardFragment.kt`, party balance report routes | Report-backed and interactive. |
| F-31 | Sales total, change chip and line graph | Exists | `DashboardFragment.kt`, `DashboardSalesTrendPolicy.kt`, `SalesTrendChartView.kt` | Report-backed current/previous trend is displayed. |
| F-32 | Monthly purchase and expense tiles | Exists | `DashboardFragment.kt` | Uses existing report endpoints. |
| F-33 | Common reports and See All | Exists | `DashboardFragment.kt`, `BooksFragment.kt` | Report shortcuts and Books route exist. |
| F-34 | Cash, bank and account balances | Exists | `DashboardFragment.kt` | Server-backed cash and bank figures/list. |
| F-35 | Stock value and item count | Exists | `DashboardFragment.kt` | Server-backed stock summary. |
| F-36 | Expense category list | Exists | `DashboardFragment.kt`, `DashboardExpensePolicy.kt` | Server-backed list. |
| F-37 | Loan accounts | Exists | `DashboardFragment.kt`, `DashboardLoanPolicy.kt` | Server-backed active loan list. |
| F-38 | Open sale transactions card | Missing | No dashboard open-sales card found | Needs an authoritative definition/API for open transactions; invoice-level receipt allocation is not currently tracked. |

## E. Items

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-40 | Online Store, Stock Summary, settings, Show All | Partial | `StockFragment.kt`, `StockQuickAction.kt` | Stock summary/settings/Show All exist; online store destination is absent. |
| F-41 | Item/code search, filter, overflow | Exists | `StockFragment.kt`, `CatalogBrowsePolicy.kt` | Search, tabs/filters and item actions exist. |
| F-42 | Item tile with unit, prices, stock, sharing/reserved | Partial | `CatalogAdapter.kt`, `Db.kt`, `PosApi.kt` | Name/unit/sale and purchase prices/stock exist. Item sharing was later explicitly removed by the user; reserved/available stock has no source. |
| F-43 | Add item FAB | Exists | `StockFragment.kt` | Opens item creation. |
| F-44 | Import/export, item P&L, extra fields, detail, low stock | Partial | `StockFragment.kt`, `StockReportShortcutPolicy.kt`, `ItemDetailsFragment.kt` | Import/export/details/stock reports exist; additional fields and some reference report destinations do not. |
| F-45 | Full items screen, tabs, godown selector, search, FAB | Partial | `StockFragment.kt`, `CatalogBrowsePolicy.kt` | Products/services/categories/units, search and add exist; godown filter is absent. |
| F-46 | Item details, godown, prices/value, transactions | Partial | `ItemDetailsFragment.kt` | Price, value and activity are present; godown filter is absent. |
| F-47 | Item report period, filters and total | Partial | `BooksFragment.kt`, `BookReportPresentation.kt` | Existing item reports have period/table presentation; the reference-specific “Items having…” filter is not universal. |

## F. Menu

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-50 | My Business entries | Partial | `MoreFragment.kt` | Sale/purchase/expenses/reports are present; godown, online store, loyalty and some income destinations are missing. |
| F-51 | Bank, cash, cheques, loans, fixed assets | Partial | `MoreFragment.kt`, `BankAccountsFragment.kt`, `BooksFragment.kt` | Bank account directory and register, cash, loan and fixed-asset entries exist; cheque feature/API is not implemented. |
| F-52 | Sync/share, company management, backup/restore, utilities | Partial | `MoreFragment.kt`, `SyncWorker.kt`, `CompanyBackupPdf.kt` | Company, export/backup and utilities exist; sync/share reference controls are incomplete. |
| F-53 | Plans, desktop, products, growth, settings, help, rating | Partial | `MoreFragment.kt` | Settings/help/app information exist; plans/desktop/other products/growth destinations are incomplete. |
| F-54 | Version/privacy/brand footer | Exists | `MoreFragment.kt` | App version and policy/brand footer are present. |
| F-55 | Cheques empty state and cheque transaction listing | Missing | No cheque screen or Worker cheque API found | Requires a cheque transaction data model; an empty placeholder alone would be misleading. |

## G. Business Profile

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-60 | Gold license badge and add-card icon | Missing | `MoreFragment.kt` profile/company settings | License/badge data and card action are absent. |
| F-61 | Visiting card preview and share | Missing | No profile-card screen found | A shareable card needs a dedicated preview and profile-field presentation. |
| F-62 | Tip and profile completion meter | Missing | No completion policy/UI found | No completion model exists. |
| F-63 | Basic/Business Details tabs | Partial | `MoreFragment.kt` company profile/settings | Some profile editing exists; the two-tab profile experience is absent. |
| F-64 | Basic company fields | Partial | `MoreFragment.kt`, `PosApi.CompanyProfile` | Company name/GST/contact/address fields overlap; full requested field and visibility controls are not present. |
| F-65 | State/type/category/books date fields | Partial | `MoreFragment.kt`, `PosApi.CompanyProfile` | Some business profile metadata exists; complete selectors/visibility/date controls are not verified. |
| F-66 | Create/upload signature | Missing | No signature model, upload route or UI found | Requires a supported signature storage/API flow. |
| F-67 | Sticky Cancel/Save and success message | Partial | `MoreFragment.kt` company profile editor | Save exists, but requested card/profile editor behavior and confirmation flow are not uniform. |

## H. Reports

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-70 | Transaction report group | Partial | `BooksFragment.kt`, `BookReportPresentation.kt` | Sales/purchase/day book/P&L/balance sheet exist; all transactions, bill-wise P&L and cashflow are absent. |
| F-71 | Party reports | Partial | `BooksFragment.kt`, `PartyDetailsFragment.kt`, Worker party reports | Party statement and balances exist; several party/item/group reports are absent. |
| F-72 | GST reports | Partial | `BooksFragment.kt`, Worker GST reports | GSTR-1 and GSTR-3B exist; other listed GST reports are absent. |
| F-73 | Item/stock reports | Partial | `BooksFragment.kt`, `ItemDetailsFragment.kt`, Worker stock/item reports | Stock summary/activity/category/low-stock/transfers exist; batch, serial, discount and some category reports are absent. |
| F-74 | Bank statement and discount reports | Partial | `BooksFragment.kt`, Worker bank register | Bank register exists; discount report is absent. |
| F-75 | Tax reports | Partial | `BooksFragment.kt`, Worker GST reports | Some GST reports exist; GSTR-2/9, rate, TDS/TCS reports are absent. |
| F-76 | Expense reports | Partial | `BooksFragment.kt`, Worker expense summary | Expense summary exists; transaction/category/item reports are incomplete. |
| F-77 | Sale/purchase order reports | Missing | No sales-order module/report routes found | Requires order domain and server API. |
| F-78 | Other income reports | Missing | No other-income reporting module/routes found | Requires other-income records and reports. |
| F-79 | Loan statement | Partial | `DashboardFragment.kt`, `MoreFragment.kt`, Worker loan summary | Loan summary exists; statement report is absent. |
| F-80 | Pin/unpin reports | Exists | `BooksFragment.kt`, `ReportPinPolicy.kt` | Supported reports can be pinned and moved to the top. |

## I. Settings

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-90 | Searchable settings for all listed topics | Partial | `MoreFragment.kt`, `SettingsSearchPolicy.kt` | Search and several settings exist; transaction SMS, reminders, taxes and other listed screens are incomplete. |

## J. Cross-Cutting

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-95 | Title Case labels/chips/buttons/names | Partial | `DisplayText.kt`, `HomeFragment.kt`, `CatalogAdapter.kt` | Shared normalization covers common names; not every text source/input is normalized. |
| F-96 | Indian currency and `DD Mon, YY` dates | Exists | `IndianNumberPolicy.kt`, report/date presentation helpers | Shared currency/date formatting is used for supported displays. |
| F-97 | Empty/loading/error states on every list | Partial | `Sections.kt` and individual screen loaders | Shared states exist, but not all list and background-sync failure paths use them consistently. |

## Existing Shortcuts and Entry Points

- Root tabs: Home, Stock, Dashboard, Books and More; pushed details/reports hide root navigation, and visited root tabs preserve state.
- Home shortcuts: Transactions/Parties segmented switch and full-screen swipe; Transaction quick links (Add Transaction, Sale Report, Transaction Settings, Show All); Party quick links (Party Statement, Import Party, Party Settings, Show All); Home FAB changes from Add New Sale to Add New Party on the party segment; transaction print/share/overflow and party statement/details. Transaction Show All routes to sale, bank accounts (admin), day book, cash book, P&L, balance sheet, transaction settings, invoice print settings, Recycle Bin and Books; Party Show All routes to party management, import, Party Settings, All Parties and debtor/creditor breakdowns. Party Settings now opens party management directly from both Home entry points.
- Dashboard: debtor/creditor breakdown, sales chart and report links, bank/cash, stock, expenses, loans and queue status open existing report-backed destinations.
- Items/Stock shortcuts: Products/Services/Categories/Units tabs, catalogue search/filter, add-item FAB, long-press multi-select (active/inactive/delete), refresh, inactive-items list, import, adjustment and reconcile controls. The grouped Stock Actions menu opens Create Item, Adjust Stock, Reconcile Stock, Search Items, Import Items, Scan Item, Export Items, Stock Movement, Stock Summary by Item, Item Activity and Stock Reports; item rows open details/edit/photo workflows. Android launcher shortcuts expose supported stock actions.
- Books/Reports: report search, pin/unpin, period filters, tables, PDF preview and CSV/PDF sharing.
- More: grouped utilities and searchable settings; company/profile, users, backup/export, device/security and connection settings, plus the Recycle Bin for deactivated parties.

## Snapshot Totals

This current-code audit classifies **21 Exists, 36 Partial, 9 Missing** (66 IDs). Some gaps depend on missing server/domain support; others are client presentation work. Do not create placeholder routes or inferred balances to make the totals look complete. The active objective remains open until supported partials are implemented and the final statuses are rechecked.
