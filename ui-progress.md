# Hisab Full-App UI Workflow

**Canvas:** No Design canvas tool was available; HTML artboards are the live design record. Open `designs/round-1/pos-directions-index.html` (serve from the repository root with a local static server if needed).
**Design system:** Locked in `design-system.md`; prototype tokens in `design-tokens.css`.
**Current round:** Round 13 · variations of A · Quiet Ledger; selection pending. Existing Navi type, Hisab theme choices, and authentication behavior remain fixed.
**UX handoff:** `design-brief.md` and `ux-brief.md` (approved).

## Round 1 · Directions

Hero screen: Android POS item-to-charge flow. Three concepts use the existing Hisab light palette and bundled Navi fonts; data is illustrative.

- A · Tap Shelf — two-column, large touch targets and docked basket.
- B · Counter Rhythm — compact list-first catalogue and persistent charge band.
- C · Scan First — prominent lookup, quick picks, visible current order and charge.

**Pick:** C · Scan First.
**Rationale:** User selected the quick-lookup concept, then specified barcode scanning is rarely relevant and asked to reduce the search/scan section. The selected concept remains the source for Round 2, with scan kept secondary.

## Round 2 · Variations

Comparison: `designs/round-1/full-app-variants/index.html`.

- A · Charge at hand — hierarchy push; more catalogue visible while total and Charge stay anchored.
- B · Add Shelf — signature push; horizontal item shelf with larger add targets.
- C · Compact Ledger — craft push; compact, polished item rows with basket lines visible.

**Pick:** C · Compact Ledger.
**Rationale:** User selected Option C and asked for a thinner black outline plus a quantity shortcut to avoid repeated item taps.

## Round 3 · Critique and fix

Applied on the selected Option C artboard (`designs/round-1/full-app-variants/c-craft-compact-ledger.html`):

- Removed the heavy black search block and replaced it with a compact surface field and light outline.
- Added a `Qty 1×` control beside the item lookup. The selection indicates the quantity to add on the next item tap; this is designed to expose the existing `N*item` entry behavior, not change pricing or posting logic. Reset to 1× after adding to avoid applying an old quantity accidentally.
- Kept barcode scan as a small secondary control and made one-tap item rows explicit with an add mark.
- Added a two-screen Android sale flow: Screen 1 selects items and shows only the selected count; Screen 2 previews selected item names, quantities, and amounts before the existing payment/charge action. The web till stays in its existing one-page flow.

The hero artboard shows its default state. Empty, loading, no-match, and failed-charge states must be covered using only existing behavior as the screen inventory is rolled out.

The user approved the revised two-screen hero and requested the back arrow and Sale label be corrected; both are applied. Round 3 is closed.

### Round 3 critique checklist

- **Primary action — pass:** the total and Charge action remain anchored at the bottom.
- **Content order — revised:** compact lookup, categories, item list, then a separate selected-item preview screen before charge.
- **Journey fit — revised:** Screen 1 leads to review; Screen 2 leads into the existing payment/bill step. Confirmed/pending/rejected meanings stay unchanged.
- **Visual weight — fixed:** the black search panel became a white field with a thin neutral outline; barcode stays secondary.
- **Repeated quantity — fixed in the design:** `Qty N×` applies to the next tapped item using the existing quantity-prefix path, then returns to `1×`. This one-shot reset is an assumption for review.
- **Accessibility — pass for the mock:** lookup row is 50px tall; quantity and scan targets are 44px; item rows are at least 47px; preview quantity controls are 44px; focus outline remains visible. Recheck contrast under every retained palette/theme during system rollout.
- **Responsive behavior — partial:** narrow widths and short heights have CSS rules, but Chrome preview verification is pending because browser access is unavailable in this session.
- **States — pending rollout:** the current artboard is the normal populated state. Add empty, loading, no-match, and failed/pending states when rolling out the POS screen, using current app behavior.

## Round 4 · Design system

Locked `design-system.md` and `design-tokens.css` from the approved Compact Ledger hero. The system defines semantic color roles, Navi typography, spacing, shape, icon, component, responsive, and accessibility rules. Current themes and palettes remain; map each palette to semantic roles during screen implementation.

## Round 5 · Screen rollout

### 2026-12-05 · Visible rollout correction

The first release contained only a small visual pass and did not satisfy the approved screen redesign. The follow-up applies a clearer shared identity-card header to Stock, Parties, Dashboard, Books, More, and detail screens; section-group markers and spacing to shared report/dashboard/party lists; and updated Home identity, Stock action hierarchy, and POS tile scale. These changes preserve Navi, theme palettes, routing, and business behavior. This is the first clear Android rollout pass, not a claim that every dialog/form detail has been fully redesigned.

Stock follow-up: replaced the generic toolbar with the preview's Quick Links, compact search/filter, Item Catalogue, stock report links and Add New Item hierarchy. Each catalogue card gives the item photo or initial, stable Hisab item ID, kind/category, sale price and cached quantity separate visual roles. Tapping and long-press selection behavior remain the existing implementation.

### 2026-12-05 · Match the approved structure preview

Use `designs/full-app/hisab-structure-preview.html` as the screen-composition reference. Android Home now has the Transactions/Parties switch, quick links, search/filter, server-backed recent sales and party balances, plus the context-aware sale/add-party action. Stock exposes catalogue tools and item/stock report shortcuts. Dashboard retains server-derived metrics, sales graph and debtor/creditor drilldowns, adding direct most-used report shortcuts. Books groups and searches existing report routes by Transactions, Parties, Items & Stock, and GST/Tax. More groups existing controls under My Business, Cash/Bank, Data/Connection, and Settings. All sample-only balances are omitted; existing roles and accounting behavior are preserved. Android CI is the compile/signing check for this rollout.

Android Home B and Dashboard B are selected. Tabs are Home · Stock · Dashboard · Books · More; Sale remains on Home, positioned mid-screen or near the bottom. The Android navigation now uses the former Sell slot for Stock and the former Stock slot for Dashboard. Dashboard reads company-scoped sales trend, Balance Sheet, P&L, stock, low-stock and local queue state. `GET /reports/sales-trend` groups saved sales and credit notes by India business day in integer paise; Android only renders the server series. Debtor/creditor values are Balance Sheet control-account totals, behind existing `reports.view` authorization. Targeted Worker report and API tests pass 53/53. Android compilation remains pending because the checkout has no Java, Gradle, or Gradle wrapper. See `PROGRESS.md` for the full-suite and local D1 verification limits.

PDF export uses Android's existing `android.graphics.pdf.PdfDocument`. `ReportRenderer.sharePdf` now draws a branded report header, period, Navi typography, metric cards, section/row structure, pagination, and page numbers using server-returned report values. The company name comes from the existing company profile. No PDF dependency or financial calculation was added. Build verification is pending because this checkout has neither a Gradle wrapper nor a system Gradle executable.

### 2026-12-03 · POS and Stock implementation additions

- The POS header no longer exposes a theme shortcut; appearance remains in Settings/More. The review back control now uses a clear vector arrow and palette-semantic tint. Payment instruments stay inside the checkout card on the sale review screen.
- Product taps retain one-item addition. Swiping right opens a whole-quantity prompt; swiping left on its helper strip or using Back to items returns to the catalogue.
- Stock actions are now grouped under Stock movements, Item catalogue, and Stock reports. Repeated on-page action rows are hidden; Create item remains a direct action.
- Item management now opens the system photo picker, downsizes images locally, and uploads JPEGs through the existing inventory-authorized R2 route. The Stock catalogue now displays saved photos; POS tiles already support them.
- UPI Charge asks the Worker for the exact payment URI, builds a QR over the supplied poster while covering its example QR and VPA, and includes the sale reference plus a Hisab note. In split payments, the QR amount is only the UPI allocation. Sale posting requires an explicit cashier confirmation and continues through the existing sale/queue path; no provider verification is claimed.
- Android build/visual verification is pending. This checkout previously lacked Java, Gradle, and `android/gradlew`; run the signed branch workflow before distributing an APK. No Worker deployment was needed because its existing image and UPI routes cover these UI additions.


## Earlier POS/Home-only artifacts

Existing files under `designs/final/`, `designs/round-5/`, `design-system.md`, and `design-tokens.css` are historical for the narrower POS/Home redesign and are not the locked system for this full-app redesign.


## Round 6 · Theme refresh directions

The user reported that Light mode feels weak because theme changes mostly affect the app gradient. Reopened the color direction while preserving Navi, Light/Dark/System, current palette selection support, and core behavior. Created three standalone previews in designs/theme-round-6/: A · Deep Teal Ledger, B · Field Sage, C · Market Clay. Each includes the same Home workbench and a Light/Dark toggle for comparison.

**Outcome:** Rejected by the user. These previews were too generic and did not fit the requested visual quality. No app tokens were changed in that round.


## Round 7 · Premium and bold variations

The user rejected all Round 6 directions as missing on palette, layout, and overall feel, then selected both Premium/Polished and Bright/Bold. Created three new Home workbench variations in designs/theme-round-7/: Premium with a pop (premium-led), Polished energy (balanced), and Bright counter (bold-led). Each uses the bundled Navi fonts, distinctive layout styling, and light/dark comparison.

**Outcome:** Rejected by the user. The user clarified that they want an original, coordinated, interactive Hisab design, not copied app layouts or another palette-only mockup.


## Round 8 · Build the real theme system

The user clarified: create an original design that looks polished, feels interactive, and places controls with the features they serve. Do not copy another app. Updated the six Android light palettes with high-contrast semantic roles, applied global Navi typography and Material button/card styles, made Home sale/search actions clearer and interactive, and added matching shared styles to browser POS/Admin/Reports. Existing modes, palettes, routes and business behavior are preserved. XML resources parse and light/dark text/action contrasts exceed 4.5:1. Worker unit suite: 689/690; its sole failure is the unrelated pre-existing uncommitted bank-account field-encryption assertion. Android unit tests/build and on-device visual verification remain pending because Java/Gradle are unavailable in this checkout.


## Round 9 · Apply the supplied theme definition

Aligned the active Android and browser palettes with designs/theme-round-7/theme.md: Fresh Finance is the default, with Teal / Sky / Coral, Navy / Gold / Emerald, Indigo / Sky / Yellow, and Charcoal / Blue / Yellow as alternatives. Added palette-specific Android role attributes for accent, pending, and readable credit/debit/pending text; status bar backgrounds now track the selected surface. Updated the interactive Home/Stock preview and web token sheet to use the exact light palette values, semantic status chips, and named palette choices. Navi font and the existing business flows remain unchanged. Android behavior, APIs, data, and accounting logic are untouched. XML parsing, preview JavaScript syntax, and git diff --check pass. Android Gradle build remains unavailable on this machine.


## Round 10 · Hisab screen structure

The initial handoff was too generic and did not reflect the source map's detailed screen patterns. It has been replaced after reading all sections 1–17: Home now specifies the Transactions/Parties pager, quick links, transaction cards, party rows, contextual FAB and More sheet; Dashboard covers all eight reference groups with truthful data availability; Stock specifies item search, filter, catalogue fields, detail actions and item-report shortcuts; Books/Reports, More, Business Profile, Settings, overlays, interactions, title casing, state matrix, entity fields and accessibility are also mapped. The accompanying [`designs/full-app/hisab-structure-preview.html`](designs/full-app/hisab-structure-preview.html) uses Hisab's Fresh Finance values and bundled Navi webfonts to preview the five-tab structure. Unsupported reference routes/data are explicitly excluded until Hisab has an existing source. This remains a design handoff, not an Android screen implementation or APK build.


## Round 11 · First live full-app rollout

- Implemented the approved Navi/Fresh Finance language in the real Android and browser clients: theme-adaptive primary actions and icon surfaces, quieter section cards, sentence-case section headings, larger shared list rows, clearer page headers and navigation, a compact Home company header, and denser POS item cards.
- Added `web/hisab-design.css` and loaded it from POS, Admin, and Reports. It brings the bundled Navi fonts, responsive page spacing, consistent forms/buttons, tables, report metrics, focus states, and mobile item tiles into the real browser pages.
- No API, data, role, accounting, stock, payment, or offline behavior changed. XML parsing and `git diff --check` passed. Android build is queued for GitHub CI; the local machine has no Java/Gradle. Next: inspect the CI result, then publish a versioned production release if it passes.


## Round 12 · Login and 2FA directions (approval pending)

Preview: [`designs/login-auth-preview/index.html`](designs/login-auth-preview/index.html). Three directions are shown, each with sign-in, OTP verification, and authenticator setup screens:

- A · Quiet Ledger — calm, focused form hierarchy.
- B · Secure Workspace — navy brand frame around the form.
- C · Guided Steps — explicit progress through sign-in and verification.

After the user requested segmented OTP inputs and motion, all verification/setup artboards now use six visible code boxes with a focused-cell state. Screen content enters with short staggered fades/translations; the active cell has a brief focus pulse. `prefers-reduced-motion` disables the animation. These are preview-only visuals; preserve one paste/autofill-compatible code input in the eventual native screen. The user later selected A; the three in-direction variations are recorded in Round 13. No authentication screen code has changed.


## Round 13 · A1 · Clear Focus (approved)

The user selected A1 · Clear Focus and approved implementation. The live preview is designs/login-auth-preview/a-variations.html. Its successful OTP path fuses the six digits into a capsule, lands on Verify, stamps the button, then routes directly to Home; there is no verification-success screen. Invalid digits stay inside their boxes, the boxes tilt left-to-right, and the inline error remains visible. The login artboard has a light, quiet form with one restrained liquid sweep; no heavy banner, orbs, or decorative tile animation. Dark mode and reduced-motion support remain.

Native Android now mirrors the key behavior: six visible code cells backed by one paste-compatible input, a recovery-code switch, inline invalid-code feedback with a domino shake, a short verified button stamp, and Home navigation after successful challenge or password-only login. Existing Worker auth APIs, challenge factors, company-scoped cache switching, and session rules are unchanged. The full-app Home/Stock corrections recorded in the current PROGRESS.md resume card are included in the same pending release scope. Remote CI/release verification remains pending because this workstation has no Java or Gradle installation.


## Round 13 follow-up · A1 auth and full-window report presentation (2026-12-13)

The approved A1 login, 2FA verification, authenticator setup, and recovery-code sequence is implemented as full-page screens with the A1 brand header, typography, spacing, verification step indicator, and actions, using theme-aware colors rather than compact security tiles. Login remains under More → Account → Sign in; successful verification still routes to Home after company scope is ready. Report detail dialogs are expanded to full-window scrollable views so entries and amounts have room to display. Stock catalogue search has additional breathing room after Quick Links, and Show All now uses a centered outlined control. Implementation is currently unbuilt/uncommitted; verify in Android CI before release.

## Round 15 · Transaction Settings directions (C selected)

Preview: [`designs/round-15/transaction-settings-directions.html`](designs/round-15/transaction-settings-directions.html). This is a fresh direction for the Transaction Settings surface, separate from the prior Journal and login rounds.

- A · Calm sections — dedicated full-screen page, grouped setting cards, concise helper text, and an always-visible Done action.
- B · Guided settings — dedicated full-screen page, category navigation, focused group explanations, and direct links to the other groups.
- C · Control desk — dedicated full-screen page, quick controls, compact grouped rows, and visible save state.
- All three use the existing Hisab semantic tokens/Navi font and interactive animated switch previews with reduced-motion support. They preserve the existing setting categories and current behavior as design-only concepts; no Android/API behavior changed.
- User asked for Transaction Settings in a new window. The concepts represent this as a dedicated page with its own back navigation, not a More-screen overlay. Await the user's direction choice before implementation.

### Round 15 follow-up · C · Control desk implemented (2026-12-28)

The user selected C. The native Transaction Settings full-screen window now uses a control-desk hierarchy: overview, three quick controls, and the existing complete category list. Boolean settings use theme-aware Material switches; the existing setting actions and save routes remain in place. Window sizing is applied after show, and system-bar insets are applied to the root so the top and bottom controls stay inside the visible area. Android build/runtime verification is still pending; local Gradle is prohibited in this checkout.
