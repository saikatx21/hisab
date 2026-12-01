# Hisab Android UI Workflow

**Canvas:** Not available in this session; using the workflow's standalone HTML fallback.
**Approved screens:** `designs/final/index.html`
**Design system:** `design-system.md`; tokens in `design-tokens.css`.
**Current round:** Phase 3 complete. Approved screens are assembled in journey order with clickable Home → POS → queue links.

## Rounds and decisions

| Round | Options | Selection | Reason |
|---|---|---|---|
| 1 · Directions | A · Pocket Counter; B · Roadside Bold; C · Market Tray | B · Roadside Bold | User chose B and requested use of the existing font library. |
| 2 · Variations | A · Charge First; B · Scan Stripe; C · Counter Rhythm | C · Counter Rhythm | User chose C. |
| 3 · Critique | C · Counter Rhythm | Approved fixes applied | User approved all proposed fixes. |
| 4 · Lock system | C · Counter Rhythm | Locked | System and token file derived from selected screen. |
| 5 · Home workbench | A · Sale Launch; B · Work Status; C · Toolboard | B · Work Status | User selected B. |

## Artboards

- A · Pocket Counter: `designs/round-1/a-pocket-counter.html`
- B · Roadside Bold: `designs/round-1/b-roadside-bold.html`
- C · Market Tray: `designs/round-1/c-market-tray.html`

## Round 2 · Roadside Bold variations

- A · Charge First: `designs/round-2/a-charge-first.html`
- B · Scan Stripe: `designs/round-2/b-scan-stripe.html`
- C · Counter Rhythm: `designs/round-2/c-counter-rhythm.html`
- Shared CSS references the existing Android font assets: Navi Headline Regular, Navi Body Regular, and Navi Body DemiBold.

## Round 3 · Critique and approved fixes

Selected screen: C · Counter Rhythm. User approved all proposed fixes; applied in `designs/final/pos-counter-rhythm.html`:

- The item area scrolls independently while the checkout dock stays reachable on short screens.
- Quantity, scan, and product-add controls use 48px-equivalent targets; the screen includes keyboard focus outlines.
- Search, scan, add, and quantity controls use consistent outline SVG icons.
- Supporting labels are at least 12px, with wrapping and smaller-screen rules.
- A preview state picker shows empty, no-match, stock-limit, loading, charging, posted, pending, and rejected states with recovery cues.

## Round 4 · Locked system

- Guide: `design-system.md`
- Reference tokens: `design-tokens.css`
- Tokens and component rules use the selected Roadside Bold palette and bundled Navi typography. No new dependency is introduced.

## Round 5 · Home and supporting queue

- Home comparison: `designs/round-5/index.html`
- A · Sale Launch: `designs/round-5/home-a-sale-launch.html`
- B · Work Status: `designs/round-5/home-b-work-status.html`
- C · Toolboard: `designs/round-5/home-c-toolboard.html`
- Supporting sales queue modal: `designs/final/sales-queue.html`
- Approved screens in journey order and clickable flow: `designs/final/index.html`
