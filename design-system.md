# Hisab · Roadside Bold / Counter Rhythm Design System

**Status:** Phase 4 locked from the user-selected POS direction after approved Round 3 fixes. Applies to the POS/Home redesign prototypes.
**Font source:** Existing Android `res/font` assets; no new font dependency.

## Foundations

### Color roles

- **Ink (`#101B19`)** — primary text, shell/header, and checkout dock.
- **Paper (`#FFFDF5`)** — warm page background.
- **Surface (`#FFFFFF`)** — item rows and controls.
- **Signal yellow (`#FFD84D`)** — primary action and selected emphasis; always use dark ink text on it.
- **Terracotta (`#B74320`)** — secondary add/action accent.
- **Muted ink (`#59645E`)** — supporting text.
- **Line (`#DEDCCF`)** — quiet separators.
- **Success (`#145A3D` on `#E4F3E8`)**, **pending (`#6A4C00` on `#FFF1BE`)**, and **rejected (`#922B1D` on `#FFEBE7`)** — explicit outcome states.

### Typography

Use the existing font files:

- `@font/navi_headline_regular` for screen/page titles.
- `@font/navi_body_regular` for body text and supporting labels.
- `@font/navi_body_demibold` for actions, totals, selected values, and emphasis.

Keep information legible at larger Android font settings. Supporting text should not fall below 12sp in app implementation. Use sentence case except for short navigation labels and compact section labels.

### Spacing, shape, and elevation

- Spacing scale: 4, 8, 12, 16, 24, 32dp.
- Card radius: 14dp. Input/action radius: 10dp. Compact status radius: 8dp.
- Use a thin warm-neutral border for grouping. Reserve elevation for the persistent checkout surface and modal layers; avoid stacking cards.
- Minimum interactive target: 48 × 48dp for quantity, item-add, scan, and primary actions.

### Iconography

Use a consistent 24dp outline icon set with a 2dp stroke and rounded joins. Prefer the existing Android vector resources where they match. Avoid text glyphs as functional icons. Every icon-only control needs a meaningful accessibility description.

## Core components

- **Search field:** 52dp minimum height, dark outline, Navi Body text; search icon at start and a labeled scan action at end.
- **Category chip:** 36dp minimum height; ink fill and white text when selected, paper surface and ink outline otherwise.
- **Basket row:** 58dp minimum height; item name, 48dp quantity controls, and right-aligned amount.
- **Primary charge button:** 58dp minimum height, signal-yellow fill, dark text, Navi DemiBold; disabled state uses muted neutral fill and remains clearly disabled.
- **Checkout dock:** fixed to the screen bottom while the catalogue/basket body scrolls independently; amount and payment mode above Charge; queue/print/share actions remain secondary.
- **Outcome notice:** persistent inline notice with icon and text; success, pending, and rejected use the semantic color pairs above. Pending must explicitly say it is not yet recorded on the server.

## Interaction and responsive rules

- Keep item search, basket, and running total in one continuous sale screen.
- Keep Charge reachable while allowing item content to scroll on short screens and at larger text sizes.
- Keep current sale contents visible after item lookup failures and permanent server rejection.
- Explain stock limits at the affected basket item.
- Show distinct empty, no-match, stock-limit, loading, charging, posted, pending, and rejected states. Never label a queued sale as posted.
- Keep text search and scan equally understandable; category and favorite shortcuts support item discovery.

## Usage

These tokens describe approved design direction only. Android implementation must use the existing native Material 3 components, the bundled Navi font resources, and current app behavior. Do not add dependencies or change posting, tax, payment, API, or sync logic as part of the UI redesign.
