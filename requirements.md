# Hisab — Full App Redesign Requirements

**Status:** Requirements approved; the Round 1 C / Round 2 C POS design and Home/Dashboard B directions are approved. Current redesign rollout is in progress. The 2026-12-03 additions below extend that scope.

## User-approved POS and stock extensions — 2026-12-03

- Display product and party names in readable title-style casing while preserving the exact stored value and intentional mixed-case brands.
- Keep appearance controls in Settings/More; remove the theme shortcut from the sale header. Payment modes remain available only in the sale review/checkout step.
- Preserve tap-to-add-one. A right swipe on a product opens a quantity entry; a left swipe on its helper strip or the Back to items action returns to the item catalogue.
- Let an authorized inventory editor pick and upload an item photo using the existing company-scoped image endpoint. Show saved photos in Stock and POS item tiles; keep the existing text/icon fallback where no image exists.
- Present Stock tools once, grouped by stock movements, catalogue, and reports, instead of repeating the same actions in the page and menu.
- On Charge for a UPI payment, show the user-supplied SBI/NPCI poster with a newly generated QR. Use the configured company VPA, exact amount (UPI share for split payments), sale reference, and a Hisab transaction note. The poster template's sample QR and printed VPA must be covered so they cannot misdirect payment.
- Do not post the sale merely because the QR was shown or scanned. Post through the existing sale/queue path only after the operator confirms payment received. No payment-provider verification is added.
- Continue using Navi fonts, existing palettes, native Android UI, existing Worker APIs, and current storage. No database migration, public route, framework conversion, or new dependency is part of this extension.

## Summary

Hisab is an Indian bookkeeping and point-of-sale product used by mobile hawkers and business staff. This redesign covers the complete existing native Android app and the browser POS, Admin, and Reports clients. It aims to make the whole product coherent and readable—especially in light mode—while helping the mobile hawker complete a sale quickly. Preserve the Navi font and all current application logic, data, features, roles, permissions, and state semantics.

## Problem framing

### Problem statement

Mobile hawkers and business staff need consistent, legible, and fast layouts across Hisab because the current POS, Reports, Stock/Items, and Parties screens are difficult to scan and do not feel quick to use. Independent Android and browser styling makes this harder, particularly in light mode and across different devices.

### Primary user snapshot

A hawker or mobile vendor who owns or operates a small business and sells goods while moving between places. They use an Android phone with varying screen sizes and lighting, often one-handed and outdoors. They need to find items and complete a sale quickly, then manage stock, parties, and books as needed. Network access is usually reliable, but the existing queued-sale recovery must remain clear when connectivity drops.

### Key scenarios

1. During a customer interaction, the hawker finds items by search, barcode, category, or favorites, can specify a multi-unit quantity with the existing quantity-prefix entry, reviews the selected items on a separate next screen, then continues through the existing payment/charge flow.
2. Between sales, the owner or staff member adds or edits items, imports stock data, reconciles a count, and understands validation or recovery messages.
3. The user finds a customer or supplier, reviews their ledger, records the existing transaction types, or resolves a party-import problem.
4. An owner or bookkeeper reviews stock, sales, purchase, financial, or tax reports and exports information using current report functions.
5. A user signs in, verifies a second factor, creates or switches a company, updates settings, or restores access without changing current authentication or permission rules.
6. A user encounters an empty, loading, delayed, offline, rejected, or permission-limited state and can understand the current status and available recovery action.
7. An authorized user opens Dashboard to review Sales Register, P&L, Stock, Low Stock, queue status, Sundry Debtors, Sundry Creditors, and a sales trend, then jumps to the source report. Values are not recalculated in the UI, and existing report permissions apply. Debtor/creditor figures are Balance Sheet control-account totals, not aged party totals.
8. An authorized user shares a report as a paginated, branded PDF generated on-device from the same server-returned report model; CSV/PDF export preserves the report values and period.

### How might we

- Make the highest-frequency sale flow quick to scan and operate while the user is moving?
- Make Android and browser tools feel like parts of one product while adapting layout density to each job and device?
- Make every existing theme and palette feel coherent and readable, especially in light mode?
- Make stock, party, books, and report workflows easier to understand without changing their underlying rules?
- Keep success, pending, failure, and recovery states clear without suggesting that a transaction succeeded when it did not?

## Problem

The Android app, browser POS, Admin, and Reports pages use separate visual treatments. The Android client offers several palettes and light/dark/system modes, while the browser pages use their own color styles and system fonts. The user reports that light-theme colors clash, and that POS, Reports, Stock/Items, and Parties layouts do not feel clear or fast. The redesign should resolve visual inconsistency and improve scanability and task speed across all current screens without changing the business or security logic behind them.

## Goals and success metrics

- Reduce the taps and elapsed time from finding an item to charging a sale. Measure the current flow before setting a numeric target.
- Make light-mode colors and all retained theme/palette choices visually coherent and readable.
- Use the bundled Navi typeface consistently across Android and browser UI.
- Make layouts fit the purpose and device: touch-first sales, broader item/party work, and data-dense administration and reports.
- Preserve clarity for existing roles, permissions, financial states, and offline-sale recovery.
- Redesign all existing user-facing screens and states without changing the available application behavior.

## Users

### Primary user

Hawker or mobile vendor who owns or operates the business and sells while moving.

### Secondary users

The existing owner, manager, cashier/staff, bookkeeper, and other currently supported roles. Their permissions remain exactly as enforced today. Do not invent a new role or assume a role can access a screen it cannot access now.

### Roles and permissions

Preserve current role and permission behavior. Screen visibility and labels remain a usability aid; server authorization remains authoritative.

### Context of use

- Android phones of varied sizes and screen settings, frequently outdoors and while moving.
- Browser POS used for touch or keyboard-led counter operation.
- Browser Admin and Reports used for data entry and denser review tasks on supported browser/device sizes.
- Product lookup combines text, barcode scan, categories, and favorites.
- Connectivity is usually reliable; preserve the queued-sale recovery path when it is not.
- Keep the current language support; localization expansion is out of scope.

## Core jobs (ranked)

1. Find items, build a sale, and charge with fewer taps and less elapsed time.
2. Manage the current item and stock workflows, including edit, active/inactive, import, addition, reconciliation, and stock reporting.
3. Find and manage parties, review their ledgers, and use the existing party import and transaction flows.
4. Reach and understand the current Books, reports, exports, tax, and service surfaces by role.
5. Sign in, complete existing verification, create or switch companies, use settings, and recover from current system states.

## Scope

### Must have

- Redesign every existing native Android user-facing screen, including authentication and company setup screens, without changing authentication behavior.
- Redesign all existing browser clients: POS, Admin, and Reports.
- Retain the current Navi font assets, current language support, Light/Dark/System modes, and all existing palette choices.
- Improve color consistency and contrast across the retained palettes and across Android/web.
- Adapt layout density to the task and screen size while keeping touch controls usable.
- Preserve every existing feature, role, permission, data source, action outcome, and empty/loading/error/pending/rejected state meaning.
- Keep all current sale, stock, party, bookkeeping, report, settings, export, authentication, security, synchronization, and update behavior on its existing logic paths.

### Should have

- A unified visual system with platform-appropriate Android and browser components.
- Clear and persistent status, validation, and recovery presentation for existing flows.
- A measurable comparison of the current and redesigned sale flow before selecting a numeric speed target.

### Won't have (this version)

- Changes to authentication or authorization rules, Worker/API behavior, database schema, ledger posting, tax calculations, inventory valuation, payment semantics, company data, or offline queue semantics.
- Any new business feature beyond the approved item photo upload and manual-confirmation UPI QR prompt; new data sources or user roles.
- New language/localization work.
- Converting the native Android app or vanilla HTML/CSS/JavaScript browser clients to React or Vue.
- New UI dependencies without separate approval.

## Content and data

Use only current app content, company-scoped data, state, and available actions. Do not add new metrics, financial figures, or report data. Existing transaction and inventory values keep their current meanings. Text, labels, visual hierarchy, navigation, and presentation can be redesigned while preserving core action semantics.

## Platform and integrations

- Native Android Kotlin/XML with the existing Material 3 stack.
- Existing vanilla HTML/CSS/JavaScript browser clients: POS, Admin, and Reports.
- Existing Navi font files are the only required typography source for this redesign: Android font resources and the browser font assets already in the repository.
- Preserve current API, Room/offline queue, scanner, payment, printing/sharing, export, security, and update integrations.
- Adapt phone, tablet, and browser layouts to their use context; retain usable behavior with larger text and current accessibility support.

## Constraints

- Preserve core application logic, auth/security behavior, server-side permissions, ledger-first posting, tax calculations, prices, stock valuation, reports, and synchronization semantics.
- Do not add database migrations, public APIs, server features, or dependencies as part of this UI/UX work.
- Use existing native Android and vanilla web technologies; do not convert frameworks for component-library compatibility.
- Keep all current display modes and palette options.
- Preserve current language support.
- Respect standard keyboard/focus behavior, screen-reader labels already present, reduced-motion preferences where motion is used, and touch target sizing. Improve contrast and touch usability without removing existing accessibility behavior.

## Brand and tone

- Typeface: preserve the bundled Navi font family.
- Product name: Hisab remains the product name.
- Color system, visual personality, logo treatment, and visual references: open for Phase 3 design directions; no palette or layout is selected yet.
- Must never feel: visually conflicting in light mode, unreadable outdoors, cramped on mobile, or unclear about financial and sync status.
- Language: keep current language support.

## Lifecycle

Preserve current first-use and returning-user behavior: sign-in, OTP/MFA, company creation and switching, session restoration, app lock, queued sale recovery, data export, and signed update installation. Screens and navigation can be redesigned; these flows must retain their current security and business effects.

## Edge cases and states

- Empty catalogues, parties, reports, and queues.
- Loading, slow response, stale data, no-match, validation failure, permission denial, and server rejection.
- Pending sale, retry, and offline recovery; pending must never be presented as posted.
- Stock limits, import errors, reconciliation previews, and file-picker transitions.
- Larger text, narrow screens, tablets, long names, dense tables, and outdoor lighting.
- Light, dark, and system appearance across every retained palette.
- Company switching, expired sessions, OTP/MFA prompts, and role-limited actions.

## Assumptions (signed off)

- The redesign covers all current Android screens and browser POS/Admin/Reports clients.
- The mobile hawker remains the primary user; all current roles and permissions remain supported.
- Existing application/core logic and financial outcomes stay unchanged; presentation, user-facing navigation, a report-derived dashboard, and on-device report PDF rendering may be added as explicitly requested.
- Keep current language support, Navi fonts, all appearance modes, and all palette choices.
- Improve contrast and touch usability while maintaining current accessibility support; no new accessibility feature set is required.
- Measure the current primary sale flow before setting a numeric speed target.
- The project name stays Hisab; detailed visual identity and logo treatment remain undecided.

## Open questions

- Which visual directions best fit Hisab while retaining the Navi fonts and existing palette choices?
- Should the existing logo/mark remain as-is or receive a new presentation?
- What is the measured baseline for taps and elapsed time in the current sale flow?
- Which secondary-role workflows should be emphasized after the hawker sale path?

## Decision log

| Decision | Options considered | Chosen | Why |
|---|---|---|---|
| Product scope | POS/Home only; Android all screens; Android and browser clients | Full Android and all browser clients | User requested a complete redesign |
| Web density | Uniform density; adapt by device and task | Adapt by device and task | POS, Admin, and Reports have different work contexts |
| Theme support | Replace options; retain them | Retain Light/Dark/System and all current palettes | User selected preserving the choices |
| Roles and permissions | Owner-only; current roles | Keep all current roles and permissions | Existing access behavior must remain intact |
| Core logic | Redesign logic; redesign presentation | Keep core logic unchanged | User clarified “all and everything except core logic” |
| Language support | Add localization; preserve current set | Preserve current set | User selected current languages |
| Accessibility scope | Expand support; preserve current support | Preserve current support; focus on contrast and touch | User selected this scope |
| Sale success measure | Set a numeric target immediately; baseline first | Measure baseline first | Avoid guessing before current flow measurement |
| Typography | Replace; preserve font | Preserve bundled Navi family | User explicitly requested it |
| Android navigation | Keep Sale tab; make Home Sale primary | Home · Stock · Dashboard · Books · More; Sale launches from Home | User clarified the desired tab order |
| Dashboard/PDF | None; server-generated values | Home B and Dashboard B selected; report-backed dashboard and on-device Android `PdfDocument` layout | User requested an at-a-glance dashboard, debtor/creditor figures and a sales graph; the user authorized adding the company-scoped server-side sales-trend report. Debtor/creditor figures use Balance Sheet controls. No client-side report aggregation or new PDF dependency. |
