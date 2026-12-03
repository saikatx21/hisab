# Hisab Full-App UX Brief

**Status:** Phase 2 concept selected; detailed flows and screen inventory submitted for review. No UI direction or visual styling is selected.

## Confirmed problem and user

Hisab’s Android and browser screens feel inconsistent and slow to navigate. The POS, Reports, Stock/Items, and Parties layouts in particular do not feel clear or fast, and the user reports that light-mode colors clash. The redesign should make the existing work easier to scan and complete without changing core application logic.

The primary user is a hawker or mobile vendor who owns or operates a small business and sells while moving between places. They use varied Android phones, often one-handed and outdoors, and need to find items and finish a sale quickly. Existing owner, manager, cashier/staff, bookkeeper, and other supported roles remain in scope with their current permissions.

## Concepts explored

### A. Role-based workbench

- **Idea / mental model:** Home summarizes the most relevant current work and lets the user begin a common task quickly: “Show me what needs attention, then let me do it.”
- **Primary journey:** Open Home → start sale → search/scan/browse → review basket → charge → see posted or pending status.
- **Optimizes for:** Orientation, quick entry to frequent work, and visible sync state.
- **Sacrifices:** Detailed item, party, or report tasks may need a second destination; Home can become crowded.
- **Risks / question:** Which workbench summary is useful for each existing role without surfacing data the role cannot access?

### B. Dedicated task workspaces

- **Idea / mental model:** Each existing task has a focused workspace: “I’m in the place for this job.”
- **Primary journey:** Open POS → find/scan items → review basket → charge → see posted or pending status. Stock, Parties, and Reports each have similarly focused workspaces.
- **Optimizes for:** Clear work sequences, scanning dense lists, and task-specific controls.
- **Sacrifices:** Switching between jobs can take more navigation than a single dashboard.
- **Risks / question:** How much global navigation should remain visible while a task is underway?

### C. Search and quick-action first

- **Idea / mental model:** A shared search and quick-action layer jumps to existing items, parties, reports, or actions: “Tell me what I need, and take me there.”
- **Primary journey:** Open POS → search or scan item → add it → review basket → charge → see posted or pending status.
- **Optimizes for:** Direct access, repeat tasks, and large catalogues.
- **Sacrifices:** Browsing and action discovery for people who do not know the exact term.
- **Risks / question:** Search cannot hide the existing browsing paths or role-limited actions.

### Comparison

| Criterion | A. Workbench | B. Task workspaces | C. Search / quick actions |
|---|---|---|---|
| Time to value | Fast overview and common entry points | Fast after entering the right task | Fast for known targets |
| Effort for main job | Low for common actions | Low within a focused task | Lowest for direct lookup |
| Must-have coverage | Good, but risks crowding Home | Strong for each work area | Good as a cross-cutting entry layer |
| Hawker/mobile context | Strong orientation | Strong focused work | Strong repeat lookup |
| Build complexity | Medium | Medium | Medium-high because results span domains and access rules |
| Day one / day 100 | Clear initially; Home can become crowded | Clear and extensible | Fast for practiced users; discovery can be weak |
| Differentiation | Familiar business dashboard | Familiar, predictable task spaces | More action-oriented but dependent on search quality |

### Decision

**Chosen: A+B+C hybrid.** Combine a concise role-aware Home workbench, focused workspaces for real tasks, and supporting global search/quick actions. Search supplements navigation; it does not replace lists, category browsing, reports navigation, or role-based access. Home summarizes current work and routes into tasks; it does not become a duplicate of every screen.

Rejected as standalone directions:

- **A alone:** likely to overload Home as the full feature set grows and makes detailed task work less focused.
- **B alone:** provides clarity inside each task but leaves the user without a useful cross-workspace starting point or direct access layer.
- **C alone:** makes known actions quick but weakens discoverability, browsing, and orientation for occasional tasks.

## User journey map

| Stage | User goal | Actions | Thoughts / feelings | Current pain | Opportunity |
|---|---|---|---|---|---|
| Start / return | Get ready to work in the right company | Open app or browser; restore existing session; complete current lock or sign-in flow if requested; confirm company context | “Am I in the right shop and ready?” | Company and session status can compete with the task | Make current company, access, and required next step clear without changing authentication |
| Orient | Know what matters now | Scan Home workbench; inspect available queue status; choose sale or another workspace | “What should I do next?” | Home and section layouts do not feel quick or consistent | Keep Home concise and role-aware; make direct workspace entry obvious |
| Find | Locate the right item or party | Use existing text search, barcode, category, favourites, catalogue filters, or party filters | “Is this the right record?” | Search and list patterns vary by area | Support global jump search plus focused local search and browsing |
| Act | Complete the selected task | Add items and charge; edit catalogue data; manage party; choose a report and period | “What is the next safe step?” | Important actions/statuses can be difficult to scan | Put the task’s next action and essential context first |
| Confirm | Understand the result | Review success, validation, rejection, or report state | “Did that actually save/post?” | Feedback may be easy to miss | Use persistent, accurate confirmation; never imply a pending sale is posted |
| Recover | Resume after an interruption | Retry, inspect queue, refresh, correct input, or return to task | “Can I safely continue?” | Offline, stale, permission, and import errors are hard to distinguish | Explain status and offer only currently supported recovery actions |
| Repeat | Return to routine work | Start next sale or revisit a workspace | “Can I do this again quickly?” | Repeated navigation costs taps and time | Keep common entry points and current context predictable |

## User flows

Flows below describe presentation and navigation around existing behavior. They do not add actions, change server authorization, or alter accounting outcomes.

### 1. Find items and complete a sale (primary)

**Happy path:** 1) Enter POS from Home or a supported shortcut; the web till remains in its current page flow. 2) Find items by existing search, scanner/barcode, category, or catalogue browsing. 3) Optionally set a one-shot quantity using the existing quantity-prefix entry, then tap an item once to add that quantity; reset the shortcut to 1× after the add. 4) On Android, continue to a dedicated second screen to review selected item names, quantities, and amounts; the web till continues to review its cart in its current flow. 5) Select the existing payment mode and any currently supported customer/discount/bill option. 6) Charge. 7) Show the authoritative result and the existing receipt/print/share options.

**Alternatives:** Search by code or name; scan; browse categories/favourites; change quantities/remove lines; select another currently supported payment type; use an existing credit-sale/customer path; print/share a completed bill; clear a draft only after the existing confirmation.

**Failure / recovery:** No match → retain search and offer clear/reset plus existing browse routes. Catalogue unavailable → use only the existing cached catalogue when policy permits and identify its status. Validation/stock rejection → retain the draft where current code does and show the rejected condition. Network loss after charge → retain the queued-sale recovery flow; clearly mark pending/rejected separately from server-posted; offer the existing queue/retry route. Never encourage a duplicate charge while the first request’s outcome is unresolved.

### 2. Find, add, edit, and manage an item or stock

**Happy path:** 1) Enter Stock/Items from Home, global search/quick action, or browser Admin as permitted. 2) Search or filter the active catalogue. 3) Open an item for details or use the existing add/edit action. 4) For stock tasks, choose the existing adjustment, bulk-add, or reconciliation action. 5) Review the current validation/preview and confirm where the existing flow asks. 6) See the saved item or stock result and refresh state.

**Alternatives:** Create a new item; view inactive items; use barcode; select multiple items for existing activate/deactivate actions; import CSV/XLS/XLSX; export the current supported item/report data; open stock reports. Item master edits do not silently change ledger-backed quantities.

**Failure / recovery:** No match → show empty/no-match state with current create or reset-filter actions where allowed. Local data/load failure → distinguish it from an empty catalogue and offer existing refresh. Invalid import → show a readable row/field report and retain the selected workflow for correction. Reconciliation preview or post rejection → keep the difference and error explicit; do not claim stock changed before the ledger-backed result succeeds. Permission denied → explain the current restriction and leave the data unchanged.

### 3. Find and manage a party

**Happy path:** 1) Open Parties through its existing entry point or global search. 2) Search/filter customer or supplier list. 3) Open party profile/ledger. 4) Choose an existing action: edit, record receipt/payment as applicable, or review statement. 5) Confirm the action through its existing validation and result state.

**Alternatives:** Create a party; import CSV/XLS/XLSX and review its current preview; choose the required default opening-balance direction when prompted, while row-level DR/CR retains precedence; open a party from global search; use existing inactive/recycle-bin restore path where available to the role.

**Failure / recovery:** No match → retain the query and make create/clear-filter affordances visible when permitted. Import preview reports row issues → keep them visible and allow correction/cancel; import failure → distinguish network, permission, and row validation results. Receipt/payment validation or server rejection → preserve the entered context as current behavior permits and clearly state that it was not posted. Permission-limited access → show current restriction without exposing extra party data.

### 4. Review books and reports

**Happy path:** 1) Open Books/Reports from Home or global search/quick action. 2) Choose a currently available report from its financial, document, stock, or tax group. 3) Select a supported preset or custom period. 4) Review report status and values. 5) Use existing CSV/PDF share/export action if available.

**Alternatives:** Open a stock report from Stock; open item activity or stock detail from an item; use a web report tab; change the period and refresh; export the currently supported format.

**Failure / recovery:** Report loading → show progress and selected period. Empty report → explain no rows for the chosen period and retain period controls. Server/load failure → show failure separately from zero values and offer the existing retry/refresh action. Access denied → identify the restricted report without presenting empty financial data as a valid result.

### 5. Sign in, company setup, settings, and recovery

**Happy path:** Use the current entry flow for sign-in, OTP/MFA, company creation or switching, and existing settings. The redesign clarifies the current step, company context, and completion state; security and server behavior remain unchanged.

**Alternatives:** Continue an existing session; use the current second-factor method; link/switch among currently available companies; review settings, exports, security, theme, or supported app-update information.

**Failure / recovery:** Invalid/expired challenge, rejected profile/company creation, unavailable network, or permission issue must keep its distinct existing result and current recovery route. Never suggest that company/account creation or export completed unless the current operation confirms it.

## Information architecture and navigation

### Global structure

- **Home / Workbench:** concise status and role-permitted quick starts; primary prominent entry is Sell. Contextual summaries route to their owning workspace.
- **Sell / POS:** dedicated full-screen till on Android; till page on web. Search/browse, sale draft, cart, charge, and saved/pending result remain together.
- **Stock / Items:** catalogue, item detail/edit, add item, active/inactive selection, import, stock adjustment, bulk addition, reconciliation, and item/stock reports.
- **Parties:** party list/search, profile/ledger, edit, receipt/payment where applicable, import, and existing recovery/restore paths.
- **Books / Reports:** grouped financial, document, stock, and tax reports; each report owns its period, status, content, and available export.
- **More / Administration:** existing company, sign-in, security, theme, numbering, backup/export, connection, and update settings, shown only as currently permitted.
- **Global search / quick actions:** reachable from current shell/home or a platform-appropriate persistent entry. Results route to existing items, parties, reports, and actions; it supplements local search and browsing.
- **Contextual detail:** item, party, report, and service detail/workspaces retain a clear return path to the originating area.

### Navigation behavior

- Android retains the existing platform navigation shell unless a later approved IA change is needed; phone bottom navigation and tablet rail remain responsive. Sell remains a focused till destination.
- Browser POS, Admin, and Reports share recognizable product-level navigation and page context while preserving their separate existing access gates and security model.
- Search results inherit existing company scope and role permissions. Search does not grant access or bypass a server check.
- Contextual actions stay next to the record/task they affect. Destructive, bulk, and posting actions retain current confirmations and permission gates.
- Back returns to the previous workspace/context; it does not silently discard a sale or pending task.

## Screen inventory

“Primary action” names the single dominant next step for the screen/state. Existing secondary actions remain available. Any destructive or posting confirmation continues to use current validation and server behavior.

| Screen / major state | Purpose and job | Primary action | Secondary actions / content order | States and at-a-glance requirement | Kind |
|---|---|---|---|---|---|
| Android Home workbench | Orient and start the next permitted task | Start sale | Company context; concise catalogue/queue status; role-permitted shortcuts to Stock, Books, More, Parties/search | Loading/error must differ from zero; pending/rejected queue status is unmistakable; signed-out/company-loading context is explicit | Key |
| Global search | Jump to existing item, party, report, or action | Open selected result | Query; grouped matches; clear query; existing local browse routes | Empty query, loading, no match, partial/inaccessible results, and read failure are distinct; results respect role/company scope | Key |
| Android POS · item selection | Find items and build a sale | Review items | Compact lookup, small scan control, category browsing, Qty N× shortcut, selected-item count; no order-line preview yet | No items, no match, stale/unavailable catalogue, permission denial; selected count reflects current cart | Key |
| Android POS · selected-item preview (screen 2) | Verify the selected items before charge | Charge sale | Selected item names, quantities, line amounts and total; edit quantities/remove via existing cart controls; back to item selection | Empty or changed cart, stale data, and charge failure/pending remain distinct; never show a preview as posted | Key |
| Web POS till | Find items, build/review cart, charge | Charge sale | Existing search/scan/category entry; cart; customer/payment/bill/print/share controls | Empty cart, no items, stale/unavailable catalogue, invalid entry, charge in progress, success, pending/rejected sync; never conflate pending with posted | Key |
| Web POS till | Complete touch/keyboard-led sale in browser | Charge sale | Entry field and hints; catalogue; cart; payment/bill settings; print/share/autoprint; status | Connection, validation, empty catalogue/cart, success and pending/failure status are visible without losing the draft | Key |
| Stock / Items list | Find and manage catalogue and stock entry points | Open or create item | Search, category/type/availability filters, refresh, inactive items, bulk selection, import/reconcile/add/adjust, export/report actions as permitted | Loading/cache, offline, no items, no matches, inactive list, selection mode, refresh failure, permission restriction | Key |
| Item details | Inspect one item and reach existing item tasks | Edit item (when permitted); otherwise return to catalogue | Current item facts and identifiers; item activity/party/stock reports; activate/deactivate | Cached/stale detail is identified; unavailable report differs from empty report; active status and stock meaning are clear | Key |
| Add/edit item | Create or maintain item master | Save item | Current supported fields; cancel/close; stock operations remain separate | Validation, saving, success, network/rejection; existing item ID remains stable; no implicit stock posting | Key |
| Stock action chooser | Reach an existing stock task | Choose requested stock action | Adjustment, unified item import, reconciliation, bulk add, scan, export, stock reports as supported | Inaccessible actions remain disabled/explained; choosing an action clearly names its consequence | Supporting |
| Stock file selection/import preview | Select file and understand rows before an import | Confirm valid import when allowed | File type/template guidance; row summary/issues; cancel or reselect | Reading, invalid/unsupported file, preview errors, zero valid rows, permission and network errors are distinct | Key |
| Reconciliation preview/confirmation | Review count differences before ledger-backed stock change | Confirm reconciliation | Per-row match and proposed delta/cost details; cancel/correct file | Preview is clearly not a posted update; ambiguous or invalid rows remain visible; success only after server result | Key |
| Item multi-select actions | Manage selected items in existing bulk mode | Apply selected active/inactive action | Select more items; delete/deactivate confirmation; cancel selection | Selection count and affected records are clear; confirmation precedes destructive action; failure identifies unchanged state | Supporting |
| Parties list | Find a customer/supplier and manage existing party tasks | Open party | Local search/filter; add; import/template; type/customer/supplier filters; refresh as supported | Loading, empty, no match, stale/offline, permission and import status distinct | Key |
| Party details / ledger | Review party identity and transactions | Open ledger / statement view | Edit; receipt/payment when applicable; current group/contact facts; restore route where available | Ledger loading, empty history, read failure, inactive/restricted state clear; balances retain existing meaning | Key |
| Party create/edit | Create or maintain party details | Save party | Existing fields and type; opening balance/import remain in their current flows | Required fields and validation shown; saving/success/rejection/network state clear | Key |
| Party import file/preview | Import and inspect party rows | Confirm import when valid | Template, file selection, default DR/CR choice when needed; row-level direction takes precedence; cancel | Preview counts/issues and default semantics are explicit; no-change/failure does not appear successful | Key |
| Party receipt/payment | Enter an existing party transaction | Post transaction | Amount/date/mode/narration; cancel | Validation, posting, success and rejected/network/not-signed-in state; never show posted until confirmed | Key |
| Books / Reports index | Choose a permitted report by job | Open selected report | Grouped financial, document, stock and tax reports; company access/status | Role gate is clear; loading company context differs from unavailable report | Key |
| Report detail | Review server-backed report for a period | Refresh selected report/period | Presets/custom period; report content/status; CSV/PDF share where supported | Loading, empty, error, access denial and success distinguish; selected period and company are obvious | Key |
| Item-specific report | Review item activity/party/stock detail | Load selected report | Period and currently supported export actions | Report is filtered to the selected Hisab item; empty/error/loading do not look like zero activity | Supporting |
| Services workspace | Access existing service, rate-card, project, and timesheet views | Open a permitted service task | Current cached/remote views and read-only records; no new service actions invented | Local cached data, remote loading, denied/failed and empty states stay distinct | Supporting |
| More / settings hub | Reach existing company and app management | Open chosen setting/task | Company profile/switch/link; UPI and numbering; theme; security/MFA; exports; recycle/restore; connection; update; sign-out where permitted | Session/company, loading and access status; current security gates remain intact | Supporting |
| Sign-in / MFA / signup / company setup | Complete current account and company lifecycle | Continue current step | Existing OTP/MFA choice, retry/back, terms/help text currently present | Challenge, verification, profile/company rejection, expiry/network and success states clearly indicate current step; core auth behavior unchanged | Key |
| Company switch/profile | Confirm active business context and use existing switch/create/link options | Select/confirm company | Existing profile fields, link route, back | Loading, no linked company, switch in progress/failure; never imply a company changed before confirmation | Key |
| Export flow | Select and save current supported backup/report format | Save chosen export | JSON/XLS/PDF when currently supported; cancel | Preparing, permission/storage cancellation, save success/failure; clarify scope and file outcome | Supporting |
| Theme/accessibility settings | Select retained appearance and palette | Save selected appearance | Light/Dark/System; all current palettes; text and display behavior currently supported | Selected mode/palette is visible and legible; preview avoids theme clash | Supporting |
| Update notice/download/install | Review and use existing signed update flow | Download or install at existing step | Release notes; later/dismiss if optional; progress and retry status | Verified download, progress, checksum/validation failure, ready-to-install, cancellation; do not imply bypassing Play Protect | Supporting |
| Web Admin access gate | Enter the existing admin token for the gated page | Unlock | Security/context note | Empty/invalid token, loading, permission denial and accessible page are distinct; token remains in memory only as today | Key |
| Web Admin catalogue | Manage current item master and view catalog | Save item or selected catalogue action | Search/filter/list; add/edit; item import/export and stock actions currently present | Empty/loading/validation/server failure, active state and selection are clear | Key |
| Web Admin refund | Load and review an existing commercial refund before confirm | Confirm commercial refund | Original sale lookup; return quantities; settlement/reason controls | Not-found, loading, ineligible rows, validation, confirmation and result; wording preserves current commercial refund semantics | Key |
| Web Admin settings | Maintain existing shop configuration | Save settings | Company/GST/pricing/bill/invoice series and contact fields already supported | Loaded/saved/error states; no new tax/business behavior | Supporting |
| Web Reports access gate | Enter existing report token | Unlock | Security context | Empty/invalid token, denied, loading and success are separate | Key |
| Web Reports dashboard | Review current report sections and export | Refresh selected period/report | Trial balance, P&L, balance sheet, GSTR-1/3B, sales/purchase registers, cash book, stock report; current JSON exports | Selected tab/date range/company/status; loading, empty, failure and zero values distinct; tables usable at narrow widths | Key |

### First-time vs returning use

- First-time or signed-out users see only the current sign-in/setup path and public/available actions; the redesign does not skip verification or create a company implicitly.
- Returning users see the restored current company and session status, then can continue to Home or an existing pending-sale recovery path.
- Empty catalogue, parties, or reports guide the user to currently supported create/import/period actions only when permission allows.

## Hero screen

**Android POS till** is the hero screen. The most frequent, time-sensitive job—find item to charge—happens here, in motion and often with one hand. It should establish the product’s task hierarchy and status clarity. The Android Home workbench and web till should reinforce the same task order while adapting to platform and device.

## UX principles

1. **Put the next useful action first.** Keep common sale entry immediate; keep secondary tasks easy to reach without crowding the main job.
2. **Give each job a clear home.** Home orients, workspaces complete tasks, and global search jumps between them.
3. **Make records easy to scan.** Put names, identifiers, balances/quantities, and status in a predictable hierarchy without changing their meaning.
4. **Make state truthful and recoverable.** Loading, saved, pending, rejected, empty, stale, and offline states must not look interchangeable.
5. **Use the same product language across clients.** Navi typography, current supported languages and palette choices remain; density and controls adapt to native Android, touch POS, and desktop reports.

## Voice and tone

Plain, brief, respectful, and specific. Tell users what happened, what did not happen, and the next available action. Use familiar bookkeeping terms and preserve existing localized strings/terms where they carry domain meaning. Avoid celebratory language for pending or unconfirmed operations.

## Constraints carried into UI phase

- Keep current Navi fonts, languages, Light/Dark/System modes, and all palette selections.
- Preserve current roles/permissions, auth and security behavior, core logic, existing features, API/data paths, offline queued-sale recovery, financial outcomes and update behavior.
- No new business features, schema/API/server logic, dependency, or framework conversion.
- Improve consistency, scanability, speed, light-theme coherence, contrast, touch use, and responsive density.
- Keep browser token gates and Android sign-in/company setup behavior intact.

## Open for Phase 3

- Choose visual direction and detailed layout treatment.
- Decide how the existing Hisab logo/mark is presented.
- Measure current sale baseline (taps and elapsed time) before setting a numeric target.
- Decide which secondary-role workspace deserves design attention immediately after the hero POS screen.
