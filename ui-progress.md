# Hisab Full-App UI Workflow

**Canvas:** No Design canvas tool was available; HTML artboards are the live design record. Open `designs/round-1/pos-directions-index.html` (serve from the repository root with a local static server if needed).
**Design system:** Locked in `design-system.md`; prototype tokens in `design-tokens.css`.
**Current round:** Round 5 · Home B and Dashboard B selected; dashboard implementation is in place, with Android build verification pending.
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
