# Hisab · Full-App Design System

**Status:** Full-app implementation direction aligned to the supplied theme.md. Fresh Finance is the default; four named alternatives preserve the same semantic roles. Applies across Android and browser POS, Admin, and Reports.
**Reference:** Existing Hisab tasks, Navi typefaces, approved Home/POS flows, and the supplied theme definition; no third-party screen layout is copied.
**Font:** bundled Navi family. No font dependency or framework change.

## Foundations

### Color roles

Use the exact light-mode palettes and roles from designs/theme-round-7/theme.md. The first theme, Fresh Finance, is the default. Settings exposes Fresh Finance, Teal / Sky / Coral, Navy / Gold / Emerald, Indigo / Sky / Yellow, and Charcoal / Blue / Yellow.

| Role | Use |
|---|---|
| Primary / on-primary | Main actions, selected navigation, and readable text on primary controls. |
| Secondary | Supporting links and secondary controls; not the primary charge action. |
| Accent / pending | Amber and yellow are reserved for pending, due, and warning states. |
| Credit | Credit, received amounts, and profit only. |
| Debit | Debit, paid-out amounts, and loss only; never use red for buttons. |
| Page / surface / border | Canvas, working surfaces, and visible control boundaries. |
| Text / muted text | Main data and supporting labels at accessible contrast. |

Generic success and error messages use neutral text with explicit labels/icons; do not reuse financial colors for decorative buttons or generic feedback. Dark mode uses separate dark surfaces and contrast-adjusted semantic tones while preserving each palette's hue.

### Typography

- Screen titles: Navi Headline Regular.
- Body and controls: Navi Body Regular.
- Actions, totals, and selected values: Navi Body DemiBold.
- Use sentence case. Keep helper text readable at the platform's supported text scaling; avoid shrinking labels to fit.
- Use tabular numerals for money, quantities, balances, and counts.

### Spacing, shape, and elevation

- Base spacing: 4px; scale: 4, 8, 12, 16, 24, 32.
- Control radius: 12–14px; card radius: 16–18px; pill shape only for status and category chips.
- Prefer thin borders and spacing to nested cards. Use elevation only for floating/docked actions and modal layers.
- Touch targets: at least 48dp Android and 44px web for dense controls; prefer 48dp for primary actions and item selection.

### Iconography

Use the existing native vector icons where suitable. Icons use a consistent outlined 2px visual weight with rounded joins. Do not use text glyphs as functional icons. Icon-only controls need an accessible name and visible focus/pressed state.

## Core components

- **Primary action:** saturated palette fill with readable contrast; one dominant action per screen and close to the data or task it affects. Keep the label explicit and include amount where relevant.
- **Secondary action:** surface or transparent background with a fine border; do not compete with the primary action.
- **Search/input:** white or theme surface, fine border, visible focus ring, persistent label or accessible name. Scan is secondary to text search in the hawker flow.
- **Item row:** name and unit first, price aligned consistently, one clear add target, selected quantity visible where relevant.
- **Selected-item preview:** distinct review step before charging, with item name, quantity controls, line amount, total, and a clear return to item selection.
- **Navigation:** retain Home · Stock · Dashboard · Books · More on Android, and existing web security gates. Start sale is launched from Home. Use clear selected states and label every action.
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
