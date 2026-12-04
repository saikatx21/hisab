# Hisab — Full-App UI Design Handoff

**Status:** Full-app UX handoff approved. Follow the supplied theme.md for its five palettes and financial color roles, with Navi type and original Hisab layouts; no third-party screen layout is copied.

## POS and Stock extensions approved — 2026-12-03

- Keep the two-step Compact Ledger sale flow. A tap adds one item; a right swipe opens quantity entry; a left swipe on the helper strip or the Back to items button returns to item selection.
- Keep theme selection under Settings/More, and payment modes inside the sale review/checkout section only.
- Group Stock tools under Stock movements, Item catalogue, and Stock reports. Keep a direct Create item action and show each other action once.
- Use the existing item-image R2 route to upload photos from item management, and display them in Stock and POS tiles. Retain the current fallback where no photo exists.
- On UPI Charge, show the provided poster with its sample QR and sample VPA covered by the configured merchant VPA and amount-bound QR. Encode the sale reference and a short Hisab note, including only the UPI share in a split payment.
- Showing or scanning the request does not post a sale. The cashier confirms receipt; the existing sale/queue flow then handles the transaction. There is no provider-side payment verification.
- These approved additions use existing APIs, storage, fonts, and dependencies. They do not change ledger, tax, inventory, or authorization logic.

## Product and problem

Hisab is an Indian bookkeeping and point-of-sale product with a native Android app and browser POS, Admin, and Reports clients. Its current screens use separate visual treatments and the user reports that light-mode colors clash; POS, Reports, Stock/Items, and Parties also do not feel clear or fast. The redesign should make existing tasks easier to scan and complete while leaving core application logic untouched.

## Primary user and context

The primary user is a hawker/mobile vendor who sells while moving between places, often using an Android phone one-handed outdoors on varied devices. Existing owner, manager, cashier/staff, bookkeeper, and other roles remain supported with unchanged permissions. The browser POS serves touch or keyboard-led operation; Admin and Reports support denser review on larger displays.

## Chosen concept: A+B+C hybrid

Combine:

- **A · Role-aware workbench:** concise Home orientation, current permitted status, and direct starts for common tasks.
- **B · Focused task workspaces:** dedicated Sell/POS, Stock/Items, Parties, Books/Reports, and More/Administration work.
- **C · Global search and quick actions:** a supporting route to existing items, parties, reports, and permitted actions.

Home does not duplicate every workspace. Search does not replace browsing or local search, grant permission, or bypass existing server checks. Focused workspaces own task details and results.

## Condensed core flows

- **Sell (Android):** Home/shortcut → search, scan, category/favourite browse → optionally set a one-shot quantity shortcut using the existing quantity-prefix entry → tap an item once to add that quantity → review selected items on a dedicated second screen → choose an existing customer/payment/bill option → charge → show confirmed posted result or clearly pending/rejected result → use existing print/share/recovery path. Sale is launched from Home and is not a bottom-navigation tab. The browser till keeps its current one-page cart review.
- **Stock/items:** open Stock or Admin → search/filter/browse → view or add/edit item, or choose adjustment/import/bulk-add/reconciliation → inspect existing validation/preview → confirm where current flow requires → show confirmed result. Item-master edits do not implicitly change ledger-backed quantities.
- **Parties:** open Parties/search → find or create party → review profile/ledger → use existing edit/receipt/payment/import actions → show confirmed result or actionable error. Import row DR/CR takes precedence over the selected default.
- **Books/reports:** open Books/Reports or item-specific report shortcut → choose an existing report → set supported date range → inspect company/period/status and data → use existing CSV/PDF/JSON export where available.
- **Account/company/settings:** use existing sign-in, OTP/MFA, setup, company switch, security, export, and update flows; clarify current step and outcome without changing security or business effects.
- **Recovery:** distinguish empty, loading, stale, network, permission, validation, server rejection, pending queue, and posted success. Preserve current retry, correction, and recovery paths; never present a pending sale as posted.

## Navigation model

- Android: retain the five-slot phone bottom bar/tablet rail with Home · Stock · Dashboard · Books · More. The former Sale slot becomes Stock and the former Stock slot becomes Dashboard; Sale remains an easy Home action opening the existing full-screen till. Parties, search, service, and record details remain contextual workspaces with a clear return route.
- Web: use a shared product navigation/context across POS, Admin, and Reports while retaining each page’s current token gate, permissions, and security behavior. The till stays touch/keyboard-first; Admin and Reports may be denser on wide screens and adapt on narrow screens.
- Global search/quick actions supplement local search, filters, tabs, and reports navigation. Keep role and company scope exactly as enforced today.

## Screen inventory in journey order

Every screen has one dominant action; secondary controls remain available as today. Key screens contain a core job or consequential decision.

| Screen / state | Primary action | Priority content and secondary actions | Must be obvious | Type |
|---|---|---|---|---|
| Sign-in, OTP/MFA, signup, company setup | Continue current step | Challenge/company fields; current retry/back routes | Current step, verification result, rejection/expiry; no behavior change | Key |
| Home workbench | Start sale | Active company; concise permitted status; shortcuts to existing workspaces/search | Pending/rejected queue is not posted; loading is not zero | Key |
| Business dashboard | Open a report or inspect overview | Sales Register, Profit & Loss, Stock, Low Stock, queue, Sundry Debtors, Sundry Creditors, and sales trend | Date range, source report, loading/error, stale state, and access limits are explicit; debtor/creditor are ledger control totals; client must not calculate report values | Key |
| Global search | Open result | Query and grouped item/party/report/action results; clear; existing browse routes | Scope, access, no-match and loading state | Key |
| Android POS · item selection (screen 1) | Review items | Compact lookup and small secondary scan control; categories; `Qty N×` one-shot shortcut (existing `N*term` behavior); selected-item count | Selection count and chosen quantity; item list remains the focus; no line-item preview on this step | Key |
| Android POS · selected-item preview (screen 2) | Charge sale | Selected item names, quantities, amounts, total; current cart edit/remove controls; back to item selection; existing payment/bill/print/share path remains available after charge | Verify exactly what is in the sale; selected-item preview is not a posted sale; clear pending vs rejected outcomes | Key |
| Web POS till | Charge sale | Existing search/scan/category entry; cart; customer/payment/bill/print/share actions remain in the current page flow | Total and current draft; success vs pending/rejected | Key |
| Stock/Items list | Open or create item | Catalogue, local search/filter, active/inactive, refresh, selection, import, reconcile, add/adjust, export/report actions | Cache vs server state; empty vs no match; permission and selection state | Key |
| Item detail | Edit item if permitted | Master fields, identifiers, current item/stock reports, active state | Item identity/status; stock detail remains ledger-backed | Key |
| Add/edit item | Save item | Existing supported master fields; cancel | Validation and save result; no implicit quantity change | Key |
| Stock task chooser / file picker | Choose or confirm selected task | Existing adjustment, import, bulk-add, reconciliation, scan/export/report actions; templates and file selection | Name the task and whether a preview is final or not | Supporting |
| Stock import / reconciliation preview | Confirm valid import/reconciliation | Row-level result, proposed count changes, issues, cancel/reselect | Preview is not a posted stock change; identify invalid/ambiguous rows | Key |
| Item bulk selection | Apply existing action | Selected count; activate/inactivate/delete confirmation; cancel | Exact affected items and confirmation | Supporting |
| Parties list | Open party | Search/type filter; add/import/template; refresh as currently supported | Customer/supplier type, loading/no match/empty, access | Key |
| Party detail / ledger | Open ledger/statement | Identity, ledger, edit, receipt/payment, available restore route | Current balance/history meaning; no false zero on failure | Key |
| Party create/edit / transaction | Save or post current action | Existing party/transaction fields and modes; cancel | Validation, saving, confirmed success/rejection | Key |
| Party import / preview | Confirm valid import | File, template/default direction, row-level DR/CR/issues | Row direction precedence, counts, and whether anything was imported | Key |
| Books / Reports index | Open report | Financial, document, stock, tax groups; company access context | Available reports and current role gate | Key |
| Report detail / item report | Refresh chosen period | Data/status, preset/custom period, current CSV/PDF sharing | Selected company/period; empty vs zero vs error | Key |
| Services workspace | Open permitted service task | Existing service/rate-card/project/timesheet content | Cached vs remote, access, loading/failure | Supporting |
| More / settings hub | Open setting or management task | Existing company, security, theme, numbering, export, connection, update, sign-out actions | Current company/session and access | Supporting |
| Company profile/switch | Select/confirm existing company action | Current profile and linked companies; existing link route | Active company changes only after success | Key |
| Export flow | Save chosen export | Current JSON/XLS/PDF options, scope, file destination | Preparing/success/failure/cancel | Supporting |
| Theme settings | Save appearance | Existing Light/Dark/System and all palettes | Current selection readable in each mode | Supporting |
| Update notice/download/install | Download/install at current step | Release notes, progress, later if optional, retry | Verified signed APK flow; honest download/install state | Supporting |
| Browser Admin gate/catalogue | Unlock or save current catalogue task | In-memory token gate; current item/refund/settings sections | Authorization status and current task/result | Key |
| Browser Reports gate/dashboard | Unlock or refresh report | Existing balance, P&L, GSTR, registers, cash, stock tabs; period and supported export | Gate, tab, date period, load/empty/error status | Key |

## Hero screen

**Android POS till.** It carries Hisab’s most frequent time-sensitive task and must support one-handed use while moving. It establishes task priority and truthful transaction/sync status. Home and the browser till should reinforce its action order, adapted to their device context.

## UX principles and voice

1. Put the next useful action first.
2. Give each job a clear home: Home orients, workspaces complete tasks, search jumps between them.
3. Make records and statuses easy to scan without changing their meanings.
4. Make results truthful and recoverable; pending is never posted.
5. Keep one product language while adapting density to device and task.

Use plain, brief, specific language. State what happened, what did not, and the next supported step. Do not celebrate unconfirmed financial actions.

## Brand, platform, and accessibility constraints

- Keep the bundled Navi font family, all current languages, product name Hisab, all Android Light/Dark/System modes, and every existing palette.
- The selected light visual palette, Navi typography, spacing, and core component style are recorded in `design-system.md`; keep every existing Android theme mode and palette available.
- Native Android Kotlin/XML/Material 3 and existing vanilla HTML/CSS/JavaScript remain. Animate UI is React/Next-only and Inspira UI is Vue/Nuxt-only; do not convert frameworks. Lenis is not needed for native scrolling. No new dependency.
- Preserve current accessibility behavior; improve contrast and touch usability; support current larger text, keyboard/focus, screen-reader labels, reduced-motion preferences, and responsive phone/tablet/browser widths.
- Preserve all current features, role/permission behavior, auth/security, APIs, data, ledger/tax/stock/payment outcomes, offline queue recovery, export, and update flows. The only user-approved feature additions are the item photo upload and the manual-confirmation UPI QR checkout described above; no other new feature or business logic is included.

## Must-haves and won't-haves

**Must:** full current Android and browser POS/Admin/Reports coverage; clearer, faster POS, Reports, Stock/Items, and Parties layouts; coherent retained themes; adaptive density; accurate loading/empty/error/pending states; familiar Navi typography; no change to core logic.

**Won’t:** new ledger/accounting behavior, new role, language, tax change, dependency, framework migration, or altered sign-in/company/security logic. Dashboard balances reuse existing Balance Sheet/P&L/Stock report data and remain role-controlled. After the user approved the sales graph, `GET /reports/sales-trend` was added as a company-scoped report that groups persisted sales and credit notes by India business day; calculations remain on the Worker and never in the client.

## Design questions to resolve in Phase 3

- Which of three visual directions best unifies Hisab while fitting the existing palettes and Navi typeface?
- Which logo/mark presentation should remain?
- What are the current sale-flow tap and elapsed-time baselines?
- After the POS hero, which secondary-role workflow should receive the next detailed UI pass?


## Theme and interaction direction — 2026-12-04

- Light mode uses a clear neutral canvas, white working surfaces, deep readable text, a strong palette action color, and a bright accent reserved for emphasis. Dark mode retains its separate dark surfaces and tonal accents. All six palette choices and Light/Dark/System modes remain available.
- Controls, labels, card surfaces, navigation states, and feedback respond to the selected palette, not only the Home header. Use Navi across Android and web.
- Place each action beside its related task and make the main next step obvious; preserve current routes, roles, data, and transaction behavior.
