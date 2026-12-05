# AI Implementation Prompt: Feature Audit, Then Build Only What Is Missing

You are working on my existing app. I recorded two screen recordings of a reference accounting app. The feature inventory below (IDs `F-01` onward) is everything shown in them. Colours already work through my theme tokens in `theme.md`, so do not change colours or the theme.

## STEP 1: Audit first (do not write feature code yet)

Read my codebase and compare it with the inventory. For **every** `F-xx` item output one row:

| ID | Feature | Status | Where in my code (file / function) | Gap to close |
|---|---|---|---|---|

Status must be exactly one of:
- **Exists**: works the same way as described
- **Partial**: exists but is missing part of the behaviour (say what is missing)
- **Missing**: not in the app

Also list **shortcuts and entry points** (Quick Links, FABs, "Show All" sheets, overflow menus, app bar icons) that already exist, so nothing is duplicated. If a feature exists under a different name or location, mark it Exists and note the name.

Then **stop and show me the table.** Wait for my "go" before Step 2.

## STEP 2: Implement only Partial and Missing items

Rules:
1. **Do not rebuild or rewrite anything marked Exists.** Reuse existing components, routes, storage and helpers.
2. **Patch-only output.** Give precise diffs / changed functions per file, not full-file rewrites.
3. **Deployment-ready.** Working, immediately usable code with no placeholders, TODOs or explanatory documentation.
4. Use the theme tokens from `theme.md` only (`--primary`, `--credit`, `--debit`, `--pending`, etc.). No hard-coded colours. Red is never used for buttons; green only for received money; amber only for pending.
5. **Title Case for all text** (labels, chips, buttons, names): `Saikat das` → `Saikat Das`, `SALE : PAID` → `Sale : Paid`. Keep acronyms (`GST`, `GSTIN`, `KGP`, `VST`, `PnL`) and words with digits (`R1`, `CSF-64`) as they are. Apply on input and on display.
6. Match the existing code style, stack, folder structure and data layer. Do not add new dependencies unless unavoidable (then say why).
7. Work through the items in the order below, grouped by section, and report after each group which IDs you completed.

## STEP 3: Final check
Re-run the audit table. Every ID must be Exists. List anything still Partial or Missing and why.

---

# FEATURE INVENTORY

## A. Global shell
| ID | Feature |
|---|---|
| F-01 | App bar on top-level tabs: business logo (left), business name, premium badge, bell, gear |
| F-02 | Business name opens Business Profile; gear opens Settings; premium badge opens Plans & Pricing; bell opens notifications |
| F-03 | Bottom nav with 4 tabs: Home, Dashboard, Items, Menu; active state; tab state preserved; hidden on pushed screens |
| F-04 | Pushed-screen app bar: back arrow, title, optional subtitle, trailing icon |
| F-05 | One pill FAB per tab, floating above nav |
| F-06 | Toast (dark pill above FAB, 2 to 3 s) for success messages |
| F-07 | Loading spinner, thin scrollbar, pull-to-refresh |

## B. Home: Transaction Details
| ID | Feature |
|---|---|
| F-10 | Segmented control: Transaction Details / Party Details, swipe or tap to switch |
| F-11 | Quick Links card: Add Txn, Sale Report, Txn Settings, Show All |
| F-12 | Search "Search for a transaction" plus filter (funnel) |
| F-13 | Transaction card: party name, `#invoice no`, date, status chip, Total, Balance (or Unused), print, share, ⋮ |
| F-14 | Status chips and meanings: `Sale : Paid` (received), `Sale : Unpaid` (pending), `Purchase : Paid` (paid out), `Payout : Used`, `Payin : Unused` (pending), `SO : Open` (sale order open, pending) |
| F-15 | FAB "Add New Sale" |
| F-16 | Show All opens More Options bottom sheet (3-column grid, ✕, scrim, swipe down): Bank Accounts, Day Book, All Txns Report, Profit & Loss, Balance Sheet, Billwise PnL, Print Settings, Txn SMS Settings, Recycle Bin |

## C. Home: Party Details
| ID | Feature |
|---|---|
| F-20 | Quick Links: Network, Party Statement, Party Settings, Show All |
| F-21 | Search "Search any party", filter, vertical ⋮ overflow |
| F-22 | Party rows: name, last txn date, amount right-aligned with caption `You'll Get` (credit) / `You'll Give` (debit); settled = plain ₹0 |
| F-23 | Network-linked marker beside the party name |
| F-24 | FAB changes to "Add New Party" (person icon) on this segment |
| F-25 | Show All sheet (party set): Loyalty Points, Invite Party, Partywise PnL, All Parties Report, Reminder Settings, Import Party |

## D. Dashboard
| ID | Feature |
|---|---|
| F-30 | You'll Get / You'll Give tiles |
| F-31 | Sale Overview: month total, % change chip (↓ debit / ↑ credit), line chart with month axis |
| F-32 | Purchases (month) and Expenses (month) tiles |
| F-33 | Most Used Reports: Sales, Purchases, Bal. Sheet, Profit & Loss, plus **See All** to Reports |
| F-34 | Cash & Bank: Bank Balance, Cash In-Hand, List of Banks (name and amount) |
| F-35 | Inventory: Stock Value, No. of Items |
| F-36 | Expenses list (category and amount) |
| F-37 | Loan Accounts list (lender and amount) |
| F-38 | Open Sale Transactions card (below Inventory block, in the new recording) |

## E. Items
| ID | Feature |
|---|---|
| F-40 | Items tab with Quick Links: Online Store, Stock Summary, Item Settings, Show All |
| F-41 | Search "Search for an item or code", filter, vertical ⋮ |
| F-42 | Item card: name, unit tag (e.g. ULM), share, Sale Price, Purchase Price, In Stock; some cards show Reserved Qty and Available Qty |
| F-43 | FAB "Add New Item" |
| F-44 | Show All sheet (items): Import Items, Export Items, Item Wise PnL, Additional Fields, Item Details, Low Stock Summary |
| F-45 | Full Items screen: gear / filter / ⋮ in app bar; tabs **Products · Services · Categories · Units**; Godown dropdown ("All Godowns"); search "Search Items by Name or Code"; FAB "Add Product" |
| F-46 | Item Details screen: godown filter, sale price, stock value, Stock Transactions list |
| F-47 | Item report screen: period ("This Month"), "Items having…" checkbox filter, item-name list, Total row |

## F. Menu
| ID | Feature |
|---|---|
| F-50 | **My Business**: Sale (expand), Purchase (expand), Expenses, Godown Management (expand), Other Income, My Online Store, Reports, Loyalty Points |
| F-51 | **Cash, Bank & Assets**: Bank Accounts, Cash In-Hand, Cheques, Loan Accounts, Fixed Assets (FA) |
| F-52 | **Important Utilities**: Sync & Share (phone number sub-line, ON badge), Manage Companies, Backup/Restore (expand), Utilities (expand) |
| F-53 | **Others**: Plans & Pricing, Get Desktop Billing Software, Other Products, Grow Your Business (expand), Settings, Help & Support (expand), Rate This App |
| F-54 | Footer: App Version, Privacy Policy link, brand footer |
| F-55 | Cheques screen with empty state: illustration plus "no cheques added yet; any payment involving cheque appears here" |

## G. Business Profile
| ID | Feature |
|---|---|
| F-60 | Header with "Gold License" badge and add-card icon |
| F-61 | Visiting-card preview (name, phone, email, address, logo placeholder) and **Share Card** button |
| F-62 | Tip banner plus "Profile N% complete" progress bar |
| F-63 | Tabs **Basic Details / Business Details** |
| F-64 | Basic fields: Business Name, GSTIN (with "Show on card" switch), Phone Number 1, Phone Number 2, Email ID, Business Address, Pincode, Business Description |
| F-65 | Business Details fields: State (dropdown), Business Type (dropdown, "Show on card"), Business Category (dropdown, "Show on card"), Books Beginning Date (date field) |
| F-66 | Signature block: dashed box "Create your signature here" with **Create** and **Upload** buttons |
| F-67 | Sticky footer Cancel / Save; Save shows toast "Firm Updated Successfully" and returns |

## H. Reports (searchable, ☆ pin to top, hint banner)
| ID | Group | Reports |
|---|---|---|
| F-70 | Transaction | Sale Report, Purchase Report, Day Book, All Transactions, Bill Wise Profit, Profit & Loss, Cashflow, Balance Sheet |
| F-71 | Party reports | Party Statement, Party Wise Profit & Loss, All Parties Report, Party Report by Items, Sale/Purchase by Party, Sale/Purchase by Party Groups |
| F-72 | GST reports | GSTR-1, GSTR-2, GSTR-3B, GST Transaction Report, GSTR-9, Sale Summary by HSN, SAC Report |
| F-73 | Item / Stock reports | Stock Summary Report, Item Report by Party, Item Wise Profit & Loss, Low Stock Summary Report, Item Detail Report, Stock Detail Report, Sale/Purchase by Item Category, Stock Summary by Item Category, Item Batch Report, Item Serial Report, Item Wise Discount, Stock Transfer Report |
| F-74 | Business status | Bank Statement, Discount Report |
| F-75 | Taxes | GST Report, GST Rate Report, Form No. 27EQ, TCS Receivable, TDS Payable, TDS Receivable |
| F-76 | Expense reports | Expense Transaction Report, Expense Category Report, Expense Item Report |
| F-77 | Sale/Purchase Order reports | Order Transaction Report, Order Item Report |
| F-78 | Other Income reports | Other Income Transaction Report, Other Income Category Report, Other Income Item Report |
| F-79 | Loan reports | Loan Statement |
| F-80 | Pin / unpin a report (☆ to ★) moves it to the top of the screen |

## I. Settings (flat list with search; each row opens its own screen)
| ID | Feature |
|---|---|
| F-90 | General, Transaction, Invoice Print, Taxes & GST, User Management, Transaction SMS, Reminders, Party, Item |

## J. Cross-cutting
| ID | Feature |
|---|---|
| F-95 | All text in Title Case (see rule 5 above) |
| F-96 | Indian number format (₹ 1,23,456.00) and `DD Mon, YY` dates |
| F-97 | Empty, loading and error states on every list |

---

# OUTPUT FORMAT REMINDER
1. Audit table (all IDs) then **wait for my "go"**.
2. After "go": patches only, grouped by section A to J, with a one-line completed-IDs list after each group.
3. Final re-audit table.
