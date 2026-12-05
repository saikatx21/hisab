# Hisab UI Structure · Full Map Translation

**Purpose:** Rework Hisab's screen hierarchy using all 17 sections in designs/theme-round-6/UI_UX_ARCHITECTURE_MAP-1.md as the coverage checklist. The map specifies Home transactions/parties, a detailed dashboard, item cards, grouped navigation, profile, reports, settings, overlays, tokens, gestures, flows, states, data fields, and accessibility. This translation keeps those jobs and placements visible while using Hisab's approved five destinations, workflows, Navi font, and theme tokens. It does not copy the reference app's brand or alter business behavior.

**Status:** Structure and interactive wireframe updated; Android/browser screen rollout not yet performed.

## Decisions inherited from Hisab

- Android destinations stay **Home · Stock · Dashboard · Books · More**. Stock replaces the old sale nav slot; Dashboard uses the former stock slot. Sale starts from Home.
- The Home sale action stays prominent but sits in the content/FAB area near the middle or lower part of Home, not in the bottom navigation.
- POS keeps the approved two-step Android path: item selection, then selected-item review; the existing checkout/payment/queue flow remains after review. Web POS keeps its current one-page till.
- Navi is the typeface. Keep Light/Dark/System and the existing five palette choices.
- Company, role/permission, accounting, inventory, tax, auth, API, and offline outcomes remain exactly as currently implemented.
- UI_UX map items that Hisab does not currently support are marked as an existing-route check below. The redesign does not invent a route, metric, permission, or claim.

## 1. Global shell

### Top-level shell

- **App bar (56dp target):** business mark/switcher at left; business name as the main context; trailing reminders/notifications and settings entry only when those destinations exist for the current user. Tapping company name opens the existing company/profile destination.
- **Content:** scrolls below the app bar; page background and working surfaces use semantic theme roles.
- **Floating action:** one contextual pill action per workspace, above the bottom bar; it belongs to the task (Start New Sale, Add New Party, or Add New Item) and never duplicates a bottom-nav destination.
- **Bottom navigation:** Home, Stock, Dashboard, Books, More. Active icon/label use the selected primary role; inactive items remain labelled. Hide on pushed details, forms, report detail, checkout, and profile where current navigation permits.
- Switching top-level destinations preserves each tab's last position/query/filter. Tapping the selected destination returns it to top. System Back returns to the prior destination; from Home it follows the current app exit behavior.

### Pushed screens

Use a consistent app bar: **Back · Title · optional status/subtitle · contextual action**. Keep it visually quiet, with no heavy black border. Detail/form actions stay at the record they affect.

## 2. Navigation graph

```text
Home
├─ Activity: Transactions | Parties
│  ├─ Transaction row/card → existing transaction detail and actions
│  ├─ Party row → party detail/ledger
│  ├─ Quick links → existing sale report, transaction settings, party statement/import
│  └─ contextual FAB → Start Sale | Add Party
├─ Start Sale → POS item search/list → selected-item review → existing checkout/result
Stock
├─ Item catalogue → item detail
├─ Quick links → stock summary, item settings, import/reconcile/stock actions (existing routes only)
└─ contextual FAB → Add Item
Dashboard
├─ Sales overview/chart → Sales report
├─ Debtors/Creditors → filtered party breakdown
├─ Stock/low stock → Stock or stock report
└─ other visible metrics → their existing source reports
Books
├─ Parties / transactions
└─ Reports → grouped report index → report detail → existing exports
More
├─ Business profile/company management
├─ Settings
├─ Cash/bank/assets and utilities where implemented
└─ device/API/sync/export/update/help destinations already in Hisab
```

## 3. Home · activity pager and sale entry

Home is the launch point plus the recent activity view. It is not a duplicate dashboard.

### 3.1 Segmented activity control

- Two full-width segments: **Transactions** | **Parties**.
- Use a lightly filled selected segment with clear selected outline/text, and a white bordered inactive segment. Animate only the short horizontal transition; preserve each segment's list/search state.
- A horizontal swipe may switch segments, but tapping the visible segment is the accessible primary control.
- Each segment has its own Quick Links, local search/filter, list, empty state, and contextual action.

### 3.2 Transactions segment

**Quick Links** (4 equal destinations in one compact surface):

1. **Add Transaction** → existing transaction type picker/form.
2. **Sales Report** → existing sales report.
3. **Transaction Settings** → existing setting if available to the role.
4. **More** → transaction actions sheet; list only actions/routes that exist.

Below links: local search (“Search transactions”), filter control, then recent transactions. Each transaction card is one scan unit:

- Row 1: party/business label left; invoice number and date right.
- Row 2: readable type/status chip (e.g. “Sale · Paid”, “Purchase · Due”), not all-caps; date stays visible at narrow widths.
- Row 3: Total and Balance/Unused captions with aligned amounts.
- Trailing actions: print/share/overflow where current action exists; tapping them must not also open the card.
- Card tap opens existing transaction detail. Overflow exposes only current edit/duplicate/delete/recycle actions and permissions.
- Status colors use credit/debit/pending semantics only; status text/icon remains visible.

Keep a **Start a Sale** pill FAB/action in the lower content zone above navigation, matching the user's requested Home placement. It never appears in bottom navigation.

### 3.3 Parties segment

**Quick Links**: Party Statement, Import Parties, Party actions/settings (only if currently available), More. Then local search, filters, and a flat readable row list with dividers (avoid wrapping every party in a heavy card).

Each row: party name (display-cased), optional existing group/type marker, last transaction date, amount aligned right, and explicit **You'll Get / You'll Give / Settled** caption. Tap opens the current party details/ledger. The contextual FAB is **Add Party**. Customer/supplier treatment stays governed by the existing party model and server behavior.

### 3.4 Home More sheet

Open from a clearly labelled More quick link or overflow. Use a rounded, scrollable bottom sheet with title and close action, grouped into transaction or party actions according to the active segment. Scrim tap, close, system Back, and swipe down dismiss it. No item that lacks an existing route is presented as working.

## 4. Dashboard · eight business-glance groups

A single scrollable dashboard, no add FAB. Cards/sections follow this hierarchy and only show values Hisab can currently load for the user's role:

1. **Sundry Debtors / Sundry Creditors:** two tappable half-width tiles; amount plus text label/icon. Tap opens the existing party-wise breakdown/source report.
2. **Sales Overview:** prominent total, selected period, comparison only when supplied by an existing report, line graph, readable period labels and accessible text summary. Tap graph/See Report opens Sales Report. No client-generated financial calculation.
3. **Purchases / Expenses:** paired period totals if their existing source data is available; each links to its report.
4. **Most-used Reports:** existing Sales, Purchases, Balance Sheet, and Profit & Loss routes, with “See All” to Books → Reports.
5. **Cash & Bank:** cash and bank figures/list only where the app currently fetches them; each entry opens its source.
6. **Inventory:** stock value and item count from the existing stock/report source; tap enters Stock/Stock Summary.
7. **Expenses:** category rows only when source data is available; each opens the relevant report.
8. **Loans:** lender rows only if the current app exposes these records; each opens its existing detail/report.

**Availability rule:** the map lists eight groups; do not show fabricated, hard-coded, or calculated-in-client figures. If a group has no current route/data source, leave it out of the released UI until implemented separately. Partial card failure stays local to that card. Pull-to-refresh reflects server-returned report state and loading/error, never a fake zero.

## 5. Stock · item catalogue

Use the same scan pattern as Home, but dedicated to items:

1. **Quick Links**: Stock Summary, Item Settings, Item Import, More stock tools (only existing routes). Do not duplicate the same import/adjust/reconcile action in multiple places.
2. **Search row**: “Search items or Hisab ID”, filter, overflow. Text search is primary; scanning is secondary.
3. **Catalogue**: row/card layout with item name first; Hisab-issued ID; optional unit/category; sale and purchase prices; current stock quantity right-aligned. Low-stock state may use pending semantic color but must say “Low stock”. Item image appears only for that item's own stored image; otherwise show the normal fallback.
4. **Item tap** → existing item detail. **Create Item** contextual FAB.
5. **Selection mode**: existing long-press then tap selection; show selected count and current bulk actions in a persistent action bar with a clear cancel. Never trigger deletion from a row tap.

### Item detail structure

- Identity header: photo/fallback, title-cased display name, stable Hisab ID, category/unit, active/inactive badge.
- Stock snapshot: current quantity/value from existing data, with loading/offline/stale state stated.
- Sale/purchase pricing and existing item fields.
- Existing item actions: edit, stock action/import/reconcile where currently supported, activate/deactivate, delete with existing confirmation/permission.
- Item-specific reports/shortcuts: show only the item report routes already present; pass the current item ID/filter when supported. Candidate group labels from the map are **Sales by Item**, **Purchases by Item**, **Stock Summary**, **Stock Movement**, and **Category Summary**. A missing route must not be represented as a live shortcut.

## 6. More · grouped utilities

More replaces the reference's generic Menu while preserving its findability and section grouping. Use section cards with a small section label and rows that have an icon, text, optional explanatory subline/status badge, and a chevron/expand affordance.

- **Business:** sales/purchases entry points where not already contextual, expenses, reports, company/profile, other existing business modules.
- **Cash, Bank & Assets:** current cash/bank accounts, cheques, loans, assets only where implemented.
- **Data & connection:** sync state, API configuration, device snapshot, import/export, backup/restore, update, only where available.
- **Settings & help:** settings sections, help/support, policies, version footer.

The selected UI_UX map's “Sync & Share ON” style applies only if Hisab exposes that same state. Device snapshot belongs here (or API diagnostics context), not as another stock/party item and not as a repeated Home KPI. Parties live in Home/Books, never Settings.

## 7. Business Profile

Open from the company name/switcher. Preserve the current company API and fields; the structure is:

1. Back/title and existing company action.
2. Business identity/profile preview using the actual saved company data and uploaded logo, if present.
3. Existing profile completion only if computed by current app logic; no marketing statistic copied from the source recording.
4. Existing profile tabs/sections, if supported by current data.
5. Form fields with persistent labels, inline validation, visibility toggles where supported, cancel/back and save.
6. Save progress disables duplicate submit; show a persistent success/error message with truthful result.

No invented license tier, plan badge, marketing quote, or extra company field.

## 8. Books → Reports

Reports are grouped in a searchable library, one row per report. Keep the categories visible and put any report pinning/star control only if the current report library supports saved favorites; otherwise use recent reports/shortcuts already available.

| Group | Report families from the map; show only current routes |
|---|---|
| Transactions | Sale, Purchase, Day Book, All Transactions, Bill-wise Profit, P&L, Cashflow, Balance Sheet |
| Parties | Party Statement, Party-wise P&L, All Parties, Party by Item, Sale/Purchase by Party or Group |
| GST | GSTR-1, GSTR-2, GSTR-3B and existing GST reports |
| Items & Stock | Sale/Purchase by item/category, Stock Summary by category, item discount, stock movement/transfer, batch/serial when supported |
| Business status | Bank statement, discounts and existing status reports |
| Taxes | GST/GST rate, TDS/TCS reports that exist |
| Expenses | Expense transaction/category/item reports |
| Orders | Sales/purchase order reports only if currently implemented |

**Report detail:** pushed app bar with Back/title/search where supported → period/filter control → report summary → table/list tailored to the report → existing PDF/XLS/CSV/print/share actions. Keep each report's own hierarchy and professional export style; do not force every report into one identical template.

## 9. Settings

Searchable list grouped into the existing settings routes. Use the map's nine labels only where matching screens exist:

- General (language, date/currency, app lock)
- Transaction (numbering, discounts, extra fields)
- Invoice & print
- Taxes/GST
- User/role management
- Transaction message templates
- Reminders
- Party settings
- Item settings

Each row has an accessible icon, clear label and chevron. Do not show a dead or speculative setting. Theme mode and palette remain available; text/action contrast must work on every palette and dark/light/system surface.

## 10. Overlays and transient feedback

- **Toasts/snackbars:** short confirmation for routine saved actions; persistent/expandable result for import counts/errors, company deletion, and other outcomes the user must inspect. Never rely on a 2-second popup for critical failure details.
- **Progress:** centered/local non-blocking progress for short operations; skeleton/reserved space for longer data fetches. Preserve scrolling context.
- **Sheets/dialogs:** use for filters, More options, and consequential confirmation. Clear title, close/cancel path, and focused content; keep within available screen height.
- **Touch feedback:** subtle native ripple/pressed state without layout shifts.

## 11. Design system

Use the current Hisab design-system.md and designs/theme-round-7/theme.md, not the old map's unscoped Roboto and color examples:

- Preserve five choices: Fresh Finance (default), Teal/Sky/Coral, Navy/Gold/Emerald, Indigo/Sky/Yellow, Charcoal/Blue/Yellow.
- Preserve Light/Dark/System. Map all screen surfaces, cards, borders, inputs, overlays, selection and status states to semantic tokens.
- Green only credit/received/profit; red only debit/paid-out/loss; amber/yellow only pending/due/warning. Accent is for emphasis, not financial direction.
- Navi Headline for titles; Navi Body for text/actions; Navi DemiBold for key numbers. Use consistent tabular numerals for money/quantity.
- Keep the approved 4/8dp spacing scale, 16–18dp card radius, thin boundaries, and no thick black search borders. Avoid nested-card repetition.
- Apply the project's display title-casing rule to names and labels (e.g. “Saikat Das”, “Sale · Paid”), while preserving IDs, acronyms, GSTIN, email, URLs, and intentionally mixed-case names.
- Use existing native vectors; do not use emoji as functional icons.

## 12. Interaction rules

- Row/card body opens detail; trailing print/share/overflow runs only its own action.
- Home segment switches by tap and optional horizontal gesture; critical navigation has a visible button.
- Pull-to-refresh preserves the current query/filter and reports the actual result.
- Quick Links scroll with content; contextual FAB stays reachable above bottom navigation.
- Report star/pin reorders only if that capability already exists; otherwise don't add fake interaction.
- Bottom sheets close by button, scrim, system Back, and supported swipe gesture.
- Back on pushed screen pops one level; top-level behavior follows Hisab shell.

## 13. Main flows

1. **Sale:** Home → Start a Sale → find/browse items → selected-item review → existing customer/payment/charge → posted or pending/rejected result.
2. **Other transaction:** Home transaction Quick Link → current transaction picker → current form → existing save result.
3. **Party:** Home Parties segment or Books → search/filter → party detail/ledger → existing action.
4. **Stock check:** Stock → search by name/Hisab ID → item row/detail → item report/stock action where supported.
5. **Dashboard drilldown:** tap a KPI/chart or report shortcut → current source report/party breakdown with supported filter.
6. **Report:** Books → Reports group/search → period → report rows/table → current export action.
7. **Company/settings:** company context or More → existing profile/settings flow → save/error feedback.

## 14. State matrix

| Surface | Empty | Loading | Error/offline |
|---|---|---|---|
| Home transactions | First-sale action | Row skeleton | Retry and keep query/context |
| Home parties | Add-party action if permitted | Row skeleton | Inline retry/status |
| Dashboard group | Explain unavailable/no data; never imply fabricated zero | Local skeleton per group | Per-card retry; keep good groups visible |
| Stock catalogue | Add/import if permitted | Item-row skeleton | Cached/stale label or actionable retry |
| Search | “No results for …” with clear/filter recovery | Preserve query while loading | Explain network/permission issue |
| Reports | “No data for selected period” distinct from error | Report-shaped placeholder | Inline retry and period retained |
| Profile/forms | Inline required-field feedback | Disable duplicate save and show progress | Preserve current input and explain next step |
| More/Settings | No fabricated destinations | Local progress only when needed | Connection state explicit |

## 15. Data shown by entity

- Transaction: type, status, party, invoice number, date, total, balance/unused; actions only when allowed.
- Party: name, group/type, last transaction date, balance/direction, existing linked flag.
- Item: name, stable Hisab ID, optional unit/category/image, sale/purchase price, current stock quantity/status.
- Business: existing company profile fields only.
- Bank/expense/loan: fields from existing API/model only.
- Dashboard: report-backed debtor/creditor, sales trend, and any other currently available server report groups.

## 16. Accessibility and responsive behavior

- Android hit targets at least 48×48dp; at least 8dp between nearby actions. Web retains keyboard access and visible focus.
- Text contrast at least 4.5:1 for normal text; control boundaries/icons at least 3:1. Check every theme and palette, both light and dark.
- Never communicate money direction or status by color alone; pair it with text/icon.
- Support system text scale (at least the currently supported larger-text range); let card values wrap rather than clip.
- Keep focus order aligned with visual order and don't cover the active field with sticky controls/keyboard.
- Portrait phone first; tablet can use capped content width or list/detail split. Browser POS remains touch/keyboard-first, Admin/Reports can be denser on wide screens.
- Respect reduced motion; avoid horizontal swipe dependence and edge-gesture conflicts.
- Display Indian currency grouping and current localized date format from existing formatters.

## 17. Build and rollout checklist

- [x] Read the entire supplied UI architecture map, sections 1–17.
- [x] Map its Home, Dashboard, Item, Menu, Profile, Reports, Settings, overlays, interactions, states, fields, and accessibility requirements to Hisab.
- [x] Keep Hisab's approved five-tab navigation, Navi font, palettes, themes, and business behavior.
- [ ] Implement Stock/item catalogue + item detail + currently available item report shortcuts.
- [ ] Implement Home transactions/parties segmented structure without losing the sale workbench placement.
- [ ] Align dashboard sections to existing report data and add truthful per-card states.
- [ ] Group Books reports and More/Settings destinations; omit routes that do not exist.
- [ ] Verify theme modes/palettes, large text, permissions, loading/error/offline states, touch targets, and responsive layouts.
- [ ] Run the Android/Worker/browser verification commands available in the current checkout before claiming implementation complete.
