# Hisab · Full-App Design System

**Status:** Phase 3 Round 4 · locked from the user-approved Compact Ledger POS screens. Applies to Android and browser POS, Admin, and Reports as screens are approved in Round 5.
**Reference screens:** `designs/round-1/full-app-variants/c-craft-compact-ledger.html` and `c-craft-order-preview.html`.
**Font:** bundled Navi family. No font dependency or framework change.

## Foundations

### Color roles

Use semantic roles, not hard-coded colors in new UI. The selected POS screen establishes a warm paper background, white surfaces, dark ink, muted supporting text, and a golden action accent. Reuse these roles across layouts while keeping each existing theme mode and palette selectable.

| Role | Light reference | Use |
|---|---|---|
| Canvas | `#F5F3E9` | Main page background |
| Surface | `#FFFFFF` | Fields, rows, cards, navigation |
| Surface raised | `#F7F5EA` | Quiet selected/secondary controls |
| Text primary | `#101B19` | Main text and high-priority actions |
| Text secondary | `#59645E` | Hints, metadata, supporting labels |
| Border | `#DEDCCF` | Fine separators and control outlines |
| Action | `#FFD84D` | Primary action and selected add affordance, with dark text |
| Action secondary | `#B74320` | Emphasis, focus indicator, secondary links |
| Success | `#145A3D` on `#E4F3E8` | Confirmed/saved state |
| Pending | `#6A4C00` on `#FFF1BE` | Queued or waiting state; never implies posted |
| Error | `#922B1D` on `#FFEBE7` | Rejected, invalid, or failed state |

The table defines the Hisab light reference. Existing dark mode and all six palettes remain supported; map their existing theme values to the same semantic roles rather than forcing the light values into them. Check contrast in each retained combination during implementation.

### Typography

- Screen titles: Navi Headline Regular.
- Body and controls: Navi Body Regular.
- Actions, totals, and selected values: Navi Body DemiBold.
- Use sentence case. Keep helper text readable at the platform's supported text scaling; avoid shrinking labels to fit.
- Use tabular numerals for money, quantities, balances, and counts.

### Spacing, shape, and elevation

- Base spacing: 4px; scale: 4, 8, 12, 16, 24, 32.
- Control radius: 8–11px; card radius: 12–16px; pill shape only for status and category chips.
- Prefer thin borders and spacing to nested cards. Use elevation only for floating/docked actions and modal layers.
- Touch targets: at least 48dp Android and 44px web for dense controls; prefer 48dp for primary actions and item selection.

### Iconography

Use the existing native vector icons where suitable. Icons use a consistent outlined 2px visual weight with rounded joins. Do not use text glyphs as functional icons. Icon-only controls need an accessible name and visible focus/pressed state.

## Core components

- **Primary action:** dark ink or palette action fill with readable contrast; one dominant action per screen. Keep the label explicit and include amount where relevant.
- **Secondary action:** surface or transparent background with a fine border; do not compete with the primary action.
- **Search/input:** white or theme surface, fine border, visible focus ring, persistent label or accessible name. Scan is secondary to text search in the hawker flow.
- **Item row:** name and unit first, price aligned consistently, one clear add target, selected quantity visible where relevant.
- **Selected-item preview:** distinct review step before charging, with item name, quantity controls, line amount, total, and a clear return to item selection.
- **Navigation:** retain existing Android navigation behavior and web security gates. Use a clear selected state and keep labels short; POS destination is “Sale.”
- **Status notice:** semantic icon/color plus plain text. Distinguish loading, empty, no-match, saved, queued/pending, rejected, and stale states. Color alone never conveys the result.
- **Dialog/bottom sheet:** use for a consequential decision or compact task only. Prefer an inline recovery path when it preserves context.

## Interaction and responsive rules

- POS Screen 1 focuses on item discovery; Screen 2 reviews the selected draft; the existing payment/charge flow follows. Web POS retains its approved one-page cart flow.
- The `Qty N×` shortcut applies to the next item through existing behavior and returns to `1×` afterward; treat this reset as the approved prototype assumption, not new posting logic.
- Keep draft sale and queued-sale recovery truthful. A pending sale is never shown as posted.
- Preserve current features, data, roles, permissions, auth, APIs, accounting/tax/stock/payment outcomes, and offline behavior.
- Android adapts for narrow/wide devices, larger text, one-handed reach, and outdoor contrast. Web POS stays touch/keyboard friendly; Admin and Reports may use denser layouts on wide screens and reflow on narrow screens.
- Respect keyboard focus, screen-reader names, reduced motion, and system text scaling. Recheck contrast for all retained themes and palettes as screens are implemented.

## Usage

`design-tokens.css` is the web prototype/reference token sheet for the selected light direction. Android implementation uses native Material 3 and existing bundled resources. This system sets presentation roles only; it does not change domain behavior. Round 5 screen designs must follow this system and the approved UX handoff.
