# Android Feature Prompt Audit

Source: `designs/final/AI_IMPLEMENTATION_PROMPT.md`. Scope: native Android app only, following the user's later instruction to focus on the app and preserve its existing core logic. `Exists` means the current app has a usable equivalent; later Hisab-specific choices (five root tabs and no item-share action) take precedence over the reference layout.

## A. Global Shell

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-01 | Top-level business app bar, logo, name, premium, bell, settings | Partial | `HomeFragment.kt`, `ShellActivity.kt`, Home header | Business identity/settings exist; premium, notification destination and full common app bar are absent. |
| F-02 | Business/profile, settings, plans, notifications destinations | Partial | `HomeFragment.kt`, `MoreFragment.kt`, `ShellActivity.kt` | Profile/settings routes exist; plans and notifications have no backed destination/data. |
| F-03 | Bottom navigation, state preservation, pushed pages hide nav | Exists | `ShellActivity.kt`, `ShellDestination.kt` | Current Hisab shell has four root tabs (Home, Dashboard, Items, Menu); tabs retain state and pushed report/detail pages hide root navigation. Books is a pushed report destination, not a root tab. |
| F-04 | Pushed-screen back/title/subtitle/trailing action | Exists | `ShellActivity.kt`, `fragment_page.xml`, `Sections.kt` | Shared pushed-page header is implemented. |
| F-05 | One pill FAB per top-level tab | Exists | `HomeFragment.kt`, `StockFragment.kt`, `activity_shell.xml`, `layout-sw600dp/activity_shell.xml`, `ShellActivity.kt` | Each of the four current root tabs has a contextual pill action; Dashboard and More open Start a Sale, and the shared action hides on pushed screens. |
| F-06 | Short success toast above FAB | Exists | `Sections.kt` (`success`), `MainActivity.kt`, `PartiesFragment.kt`, `StockFragment.kt`, `ItemDetailsFragment.kt`, `MoreFragment.kt` | Successful POS queue saves, party/item operations, import/export, company/settings changes, user creation, restore, sign-in and 2FA confirmation use a shared 2.5-second dark pill Snackbar; it anchors above a visible root-tab action or Charge button when available. Remaining Toasts are loading or error feedback. |
| F-07 | Loading, scrollbar, pull-to-refresh | Partial | `fragment_home.xml`, `fragment_stock.xml`, `fragment_page.xml`, `BindingFragment.kt`, `HomeFragment.kt`, `DashboardFragment.kt`, `StockFragment.kt`, `ItemDetailsFragment.kt`, `PartyDetailsFragment.kt`, `PartyBalanceBreakdownFragment.kt`, `BooksFragment.kt`, `MoreFragment.kt`, `PartiesFragment.kt` | Thin, fading scrollbars appear on Home, Items and pushed pages. Pull-to-refresh is wired for Home, Items, Dashboard, item details and their item report dialogs, Parties, the Party Statement picker and party balance drill-downs, Services, Global Search, Bank Accounts, open Books reports, company users, Recycle Bin parties and Party Groups using existing fetch paths. Other dynamic detail/report lists still need coverage. |

## B. Home — Transactions

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-10 | Transactions/Parties segmented switch with swipe | Exists | `HomeFragment.kt`, `HomeSwipeFrameLayout.kt` | Full-screen swipe and selected-segment indication are implemented. |
| F-11 | Add transaction, sale report, transaction settings, Show All | Exists | `HomeFragment.kt` transaction quick links | All four actions are present in the Transactions segment and open the existing sale, Sales Register, Transaction Settings and Show All destinations. “Add Transaction” is the app’s label for the prompt’s “Add Txn.” |
| F-12 | Transaction search and filter | Exists | `HomeFragment.kt` search/filter | Current transaction list supports search and filter. |
| F-13 | Transaction card details/status/amount/actions | Partial | `HomeFragment.kt`, `HomeTransactionActionPolicy.kt` | Party/invoice/date/type/total and print/share/menu actions exist; paid/unpaid status chip and invoice-level balance are not tracked/allocated, and several transaction kinds are unsupported. |
| F-14 | Paid/unpaid, payout/payin, sale-order status meanings | Partial | `HomeFragment.kt`, `HomeTransactionActionPolicy.kt`, Worker sale-register API | Home shows sale/document type and payment mode, but not the reference paid/unpaid status chips; payout/payin and sale orders are not fully modeled. |
| F-15 | Add New Sale FAB | Exists | `HomeFragment.kt`, `ShellActivity.kt` | Opens the current POS sale flow. |
| F-16 | Transaction Show All grid and listed destinations | Partial | `HomeFragment.kt` (`showHomeMoreOptions`), `BooksFragment.kt`, `BookReportPresentation.kt`, `ShellActivity.kt`, `BankAccountsFragment.kt`, `MoreFragment.kt` | Home and Books now expose All Transactions using the company-scoped Day Book endpoint, which returns all posted vouchers with their ledger lines. Bank Accounts, Sale Register, Day Book, Cash Book, P&L, Balance Sheet, transaction settings, print settings and Recycle Bin are also routed. Bill-wise P&L and transaction SMS settings remain unsupported; unposted orders are not included in the Day Book. |

## C. Home — Parties

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-20 | Network, statement, party settings, Show All links | Partial | `HomeFragment.kt`, `ShellActivity.kt`, `PartiesFragment.kt`, `PartyDetailsFragment.kt` | Party Settings opens the existing party-management screen directly. Home’s Party Statement quick link and Show All action now open a searchable party picker and then the existing statement/details screen; import is routed. Network-linked party service remains absent. |
| F-21 | Party search/filter/overflow | Exists | `HomeFragment.kt`, `PartiesFragment.kt` | Search, filters and row actions are available. |
| F-22 | Party last activity and Get/Give amount | Exists | `HomeFragment.kt` (`partyCard`), `HomePartyBalanceCachePolicy.kt`, server-backed party-balance reports | Amount is right-aligned and the row shows Get/Give, settled ₹0, and last transaction date; server-calculated values are cached as a paired company-scoped snapshot for offline display. |
| F-23 | Network-linked marker | Missing | No Android party-network model/API found | No network relationship field or endpoint exists. |
| F-24 | Party FAB on party segment | Exists | `HomeFragment.kt` | FAB switches to add-party action. |
| F-25 | Loyalty, invite, party P&L, parties report, reminders, import | Partial | `HomeFragment.kt`, `PartyBalanceBreakdownFragment.kt`, `PartiesFragment.kt`, `BooksFragment.kt` | Home Show All opens the read-only All Parties Report and the company-scoped Item by Party report. Party import/statement exist; loyalty, invite/network, reminders and party-wise P&L remain unavailable. |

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
| F-44 | Import/export, item P&L, extra fields, detail, low stock | Partial | `StockFragment.kt`, `StockReportShortcutPolicy.kt`, `ItemDetailsFragment.kt`, `BookReportPresentation.kt` | Import/export, Item Wise P&L (`ITEM_ACTIVITY`), item details and low-stock summary are routed; custom additional item fields are not modeled. Item sharing from the reference remains intentionally removed per the user's later direction. |
| F-45 | Full items screen, tabs, godown selector, search, FAB | Exists | `fragment_stock.xml`, `view_page_header.xml`, `StockFragment.kt`, `CatalogBrowsePolicy.kt`, `PosApi.fetchItemLocationStockSnapshot`, Worker `GET /items/location-stock`, `ShellActivity.kt` | The Items screen now has app-bar Settings, filter and Stock Actions overflow controls; the existing contextual Add Item action, Products/Services/Categories/Units tabs, All Godowns selector and catalogue search reuse existing routes/data. Location quantities remain company-scoped FIFO server values and the picker blocks while offline sales are pending. |
| F-46 | Item details, godown, prices/value, transactions | Partial | `ItemDetailsFragment.kt`, `PosApi.fetchItemLocationStockSnapshot`, Worker `GET /items/location-stock`, `/reports/stock` | Item details show server-reported quantity/FIFO value for a selected godown and an inline current-month movement report merged with posted stock-out adjustments. It is labeled This Month · All Godowns because the existing report endpoint does not return location per movement. Location-specific values remain unavailable while local sales are unsynced. |
| F-47 | Item report period, filters and total | Partial | `BooksFragment.kt`, `BookReportPresentation.kt` | Existing item reports have period/table presentation; the reference-specific “Items having…” filter is not universal. |

## F. Menu

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-50 | My Business entries | Partial | `MoreFragment.kt`, `PosApi.kt`, existing `/locations`, `/other-income`, and `/expense-categories` routes | Godown Management lists/adds company-scoped locations; admin users can browse read-only Other Income transactions and expense categories with per-category transaction history. Sale/purchase/expense summaries and reports exist. Online store, loyalty and some destinations remain missing in Android. |
| F-51 | Bank, cash, cheques, loans, fixed assets | Partial | `BankAccountsFragment.kt`, `MoreFragment.kt`, `PosApi.kt`, `BooksFragment.kt`, Worker `/bank-accounts`, `/loan-accounts`, `/fixed-assets`; migration `0054` | Bank accounts can be created; UPI/card can be linked to a company bank account and linked sale entries appear in that account's transactions/register. Loan disbursements and asset purchases can be recorded through the existing ledger-posting endpoints. Cheque data, screen and API are not implemented. |
| F-52 | Sync/share, company management, backup/restore, utilities | Partial | `MoreFragment.kt`, `SyncWorker.kt`, `CompanyBackupPdf.kt` | Company, export/backup and utilities exist; sync/share reference controls are incomplete. |
| F-53 | Plans, desktop, products, growth, settings, help, rating | Partial | `MoreFragment.kt` | Settings/help/app information exist; plans/desktop/other products/growth destinations are incomplete. |
| F-54 | Version/privacy/brand footer | Exists | `MoreFragment.kt` | App version and policy/brand footer are present. |
| F-55 | Cheques empty state and cheque transaction listing | Missing | No cheque screen or Worker cheque API found | Requires a cheque transaction data model; an empty placeholder alone would be misleading. |

## G. Business Profile

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-60 | Gold license badge and add-card icon | Missing | `MoreFragment.kt` profile/company settings | License/badge data and card action are absent. |
| F-61 | Visiting card preview and share | Partial | `MoreFragment.kt`, `BusinessCardImageShare.kt`, `PosApi.kt` (`fetchBusinessCardProfile`, `updateBusinessCardProfile`), `file_paths.xml` | Admins preview and share the rendered card as a PNG using Android's chooser and scoped FileProvider access. Existing name, phone, address and optional GSTIN are included; the card uses an initial placeholder, and the settings contract has no email or logo source. |
| F-62 | Tip and profile completion meter | Partial | `MoreFragment.kt` Business Card | Business-card setup guidance and a 0–100% meter use the saved business name, phone and address. It intentionally reports card-contact completeness only; it is not a whole-profile or compliance completion score. |
| F-63 | Basic/Business Details tabs | Exists | `MoreFragment.kt` (`showCompanyProfile`) | The company profile separates Basic Details (business card and contact readiness) from Business Details (company code and GSTIN); the edit action continues to save only the existing whitelisted basic contact fields. |
| F-64 | Basic company fields | Partial | `MoreFragment.kt`, `PosApi.CompanyProfile` | Legal name, phone and address can be edited using the existing admin-only tenant settings API; GSTIN/state/business-type and remaining requested fields/visibility controls are not present in this editor. |
| F-65 | State/type/category/books date fields | Partial | `MoreFragment.kt`, `PosApi.CompanyProfile` | Some business profile metadata exists; complete selectors/visibility/date controls are not verified. |
| F-66 | Create/upload signature | Missing | No signature model, upload route or UI found | Requires a supported signature storage/API flow. |
| F-67 | Sticky Cancel/Save and success message | Partial | `MoreFragment.kt` business-card editor | Edit dialog has Save/Cancel and reports successful saves; it is not a full sticky two-tab profile editor. |

## H. Reports

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-70 | Transaction report group | Partial | `BooksFragment.kt`, `BookReportPresentation.kt` | Sales/purchase/day book, All Transactions (posted Day Book vouchers), P&L and balance sheet exist; bill-wise P&L and cashflow are absent. |
| F-71 | Party reports | Partial | `PartyBalanceBreakdownFragment.kt`, `BooksFragment.kt`, `HomeFragment.kt`, `BookReportPresentation.kt`, Worker item-party report | Searchable Books and Party Show All now expose Item by Party, backed by the company-scoped report of item sales, purchases and returns by party. All Parties, debtor/creditor breakdowns and party statements also exist; party-wise P&L, party-specific item filtering and party/group sales reports remain unavailable. |
| F-72 | GST reports | Partial | `BooksFragment.kt`, Worker GST reports | GSTR-1 and GSTR-3B exist; other listed GST reports are absent. |
| F-73 | Item/stock reports | Partial | `BooksFragment.kt`, `ItemDetailsFragment.kt`, Worker stock/item reports | Stock summary/activity/category/low-stock/transfers exist; batch, serial, discount and some category reports are absent. |
| F-74 | Bank statement and discount reports | Partial | `BooksFragment.kt`, Worker bank register | Bank register exists; discount report is absent. |
| F-75 | Tax reports | Partial | `BooksFragment.kt`, Worker GST reports | Some GST reports exist; GSTR-2/9, rate, TDS/TCS reports are absent. |
| F-76 | Expense reports | Partial | `BooksFragment.kt`, Worker expense summary | Expense summary exists; transaction/category/item reports are incomplete. |
| F-77 | Sale/purchase order reports | Missing | No sales-order module/report routes found | Requires order domain and server API. |
| F-78 | Other income reports | Partial | `MoreFragment.kt`, `PosApi.kt`, existing company-scoped `GET /other-income` route | An admin-only transaction register exists with date, amount, mode and narration. The reference’s category and item reports, report filters/exports and an unbounded reporting endpoint are absent; the stored transaction contract has no category or item dimension. |
| F-79 | Loan statement | Partial | `BooksFragment.kt`, `PosApi.kt`, existing company-scoped `GET /loan-accounts/:id/payments` | Books now lets admins choose a company loan and browse its server-recorded payment statement, including date, mode, total, principal and interest with refresh/retry states. The route returns at most 500 newest payments and has no date-range filter or pagination. |
| F-80 | Pin/unpin reports | Exists | `BooksFragment.kt`, `ReportPinPolicy.kt` | Supported reports can be pinned and moved to the top. |

## I. Settings

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-90 | Searchable settings for all listed topics | Partial | `MoreFragment.kt`, `SettingsSearchPolicy.kt` | Search and several settings exist; transaction SMS, reminders, taxes and other listed screens are incomplete. |

## J. Cross-Cutting

| ID | Feature | Status | Where in app | Gap to close |
|---|---|---|---|---|
| F-95 | Title Case labels/chips/buttons/names | Partial | `DisplayText.kt`, `Sections.kt`, `HomeFragment.kt`, `Adapters.kt`, `CatalogAdapter.kt`, `ItemDetailsPolicy.kt`, `ItemDetailsFragment.kt`, `PartiesFragment.kt`, `StockFragment.kt`, `MoreFragment.kt`, `BookReportPresentation.kt` | Shared section headings, row titles and empty-state titles use the formatter. Shared normalization also covers Home payment modes, catalogue/report names and item, kind, category, location and unit labels, cached/live stock summaries, party statement/ledger types and modes, service billing/status labels, and item categories. Party, item, default-location, business, company, merchant UPI, company-user, party-group name/label and item-category inputs normalize on field blur or save/display. Formatter now preserves common domain acronyms (`FIFO`, `DR`, `CR`, `VPA`) and date-pattern tokens (`DD`, `MM`, `YY`, `YYYY`) when used on dynamic labels. Other dynamic text, chips, buttons and user-input forms still need a complete audit. Linked-company names and stock-movement labels use the formatter. Company codes, IDs, usernames, VPA addresses and stored unit/filter codes remain unchanged. |
| F-96 | Indian currency and `DD Mon, YY` dates | Exists | `IndianNumberPolicy.kt`, report/date presentation helpers | Shared currency/date formatting is used for supported displays. |
| F-97 | Empty/loading/error states on every list | Partial | `Sections.kt`, `HomeFragment.kt`, `GlobalSearchFragment.kt`, `PartyBalanceBreakdownFragment.kt`, `PartyDetailsFragment.kt`, `MoreFragment.kt` and individual screen loaders | Shared states exist. Home transaction/party failures now have distinct copy and visible Retry actions. Global Search distinguishes no matches from failed item/party refreshes and preserves same-session cached results; Party Groups, party statements, party-balance reports, item reports, linked companies, Godown Management, Other Income, Expense Categories and each category’s transaction history, and the loan/fixed-asset directories expose refresh/retry. These lists distinguish empty results from fetch failures. Other list and background-sync failure paths still need a complete audit. |

## Existing Shortcuts and Entry Points

- Root tabs: Home, Dashboard, Items and Menu; Books is a pushed report destination. Pushed details/reports hide root navigation. Home retains its Sale/Party action and Items its Add Item action; Dashboard and Menu show a Start a Sale pill in phone and tablet layouts, hidden on pushed screens.
- Home shortcuts: Transactions/Parties segmented switch and full-screen swipe; Transaction quick links (Add Transaction, Sale Report, Transaction Settings, Show All); Party quick links (Party Statement, Import Party, Party Settings, Show All); Home FAB changes from Add New Sale to Add New Party on the party segment; transaction print/share/overflow and party statement/details. Transaction Show All routes to sale, bank accounts (admin), all posted transactions (Day Book), day book, cash book, P&L, balance sheet, transaction settings, invoice print settings, Recycle Bin and Books; Party Show All routes to party management, import, Party Settings, All Parties Report, debtor/creditor breakdowns and Item by Party. Party Settings opens party management directly from both Home entry points.
- Dashboard: debtor/creditor breakdown, sales chart and report links, bank/cash, stock, expenses, loans and queue status open existing report-backed destinations.
- Items/Stock shortcuts: Products/Services/Categories/Units tabs, catalogue search/filter, add-item FAB, long-press multi-select (active/inactive/delete), refresh, inactive-items list, import, adjustment and reconcile controls. The grouped Stock Actions menu opens Create Item, Adjust Stock, Reconcile Stock, Search Items, Import Items, Scan Item, Export Items, Stock Movement, Stock Summary by Item, Item Activity and Stock Reports; item rows open details/edit/photo workflows. Android launcher shortcuts expose supported stock actions.
- Books/Reports: report search, pin/unpin, period filters, tables, PDF preview and CSV/PDF sharing; Party Reports includes All Parties, debtor and creditor destinations; Loan Statement is selectable from the Loans & Assets group and opens a chosen loan's recorded payment history.
- More: grouped utilities and searchable settings; company/profile, users, backup/export, device/security and connection settings, the admin-only Other Income and Expense Categories directories (each category opens transaction history), loan-account and fixed-asset directories, Godown Management, plus the Recycle Bin for deactivated parties.

## Snapshot Totals

This current-code audit classifies **26 Exists, 34 Partial, 6 Missing** (66 IDs). Some gaps depend on missing server/domain support; others are client presentation work. Do not create placeholder routes or inferred balances to make the totals look complete. The active objective remains open until supported partials are implemented and the final statuses are rechecked.
