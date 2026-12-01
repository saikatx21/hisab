# Hisab Android — Requirements

## Summary

Hisab is a native Android bookkeeping and POS app used by hawkers who sell while moving between locations. This redesign starts with POS and Home. Its main job is to help a hawker find products and charge a sale with fewer steps, while keeping supporting sale actions and existing accounting behavior available.

## Problem framing

### Problem statement

Mobile hawkers need to find products and charge sales quickly on Android because extra steps and unclear recovery can cost sales while serving customers.

### Primary user snapshot

The primary user is a hawker who owns or operates the business and sells goods while moving. They use Android devices with varied screen sizes and lighting, interact by touch, and find products through a mix of search, barcode scanning, categories, and favorites. Network access is usually reliable, though the existing queued-sale recovery must remain clear when it is not.

Secondary roles and their specific needs are not defined in this slice. Existing server-side permissions remain authoritative.

### Key scenarios

1. A customer asks for goods; the hawker finds the items, adds them to the sale, and charges with minimal delay.
2. The hawker needs a supporting payment or customer action without losing the sale in progress.
3. An item cannot be found or is out of stock; the app explains the issue and offers a clear recovery path.
4. Payment or synchronization fails; the sale remains recoverable and the pending state is clear.
5. From Home, the hawker starts a sale or reaches another daily tool. Home supports several jobs, with no single summary given priority by the user.

### How might we

- Reduce taps and elapsed time from finding an item to charging?
- Keep controls legible and reachable across different phone sizes and outdoor lighting?
- Keep supporting actions available without distracting from the item-to-charge path?
- Make item, payment, and sync failures understandable and recoverable?

## Problem

The user wants a simpler and faster mobile selling experience while operating away from a fixed counter. The current need is a UI/UX redesign, not a change to bookkeeping rules or sale posting.

## Goals and success metrics

- Reduce the number of taps and time needed to complete a sale. Establish a baseline before setting a numeric target.
- Make item search, scanning, categories, and favorites work together as clear ways to find products.
- Keep the primary flow usable with one hand and across varied screen sizes, lighting, and larger text settings.
- Preserve recoverability for item, payment, and synchronization failures.
- Keep secondary sale actions available without competing visually with the main item-to-charge flow.
- Do not change the sale’s accounting, tax, payment, or synchronization behavior as part of this redesign.

## Users

### Primary user

Hawker or mobile vendor who owns or operates the business and sells while moving between places.

### Secondary users

Other existing Hisab users may include staff and bookkeepers, but their redesigned workflows are outside the first POS/Home slice and need follow-up discovery.

### Roles and permissions

Preserve current role and permission behavior. Client UI visibility remains a usability aid; server authorization remains authoritative.

### Context of use

- Mobile Android use while selling from changing locations.
- Phone sizes and lighting conditions vary; outdoor legibility and touch reach matter.
- Product lookup currently uses a mix of text search, barcode scan, categories, and favorites.
- Network is usually reliable, but the existing queued-sale recovery must continue to work when connectivity drops.

## Core jobs (ranked)

1. Find items, add them to a sale, and charge with fewer taps and less time.
2. Use supporting sale actions, such as customer and payment options, without losing the current sale.
3. Recover from missing/out-of-stock items, payment failures, or synchronization failures.
4. Use Home to reach sales and other daily tools; the user did not identify one single Home priority.

## Scope

### Must have

- Redesign the Android POS and Home screens first.
- Make item-to-charge the primary POS flow.
- Keep existing supporting sale actions available as secondary actions.
- Refresh the visual palette while retaining the Hisab identity.
- Support varied screen sizes, larger text, and high-contrast, touch-friendly controls.
- Preserve current queued-sale recovery and make pending/sync state clear.
- Preserve all ledger, tax, pricing, payment, permission, API, and data behavior.

### Should have

- Clear recovery for item-not-found/out-of-stock, payment failure, and sync failure states.
- Keep existing product discovery methods (search, scanning, categories, and favorites) accessible.
- Follow up with redesign of other areas after POS and Home.

### Won't have (this version)

- Backend, database, API, ledger, tax, pricing, numbering, or payment-posting changes.
- New product features or data sources.
- Removal of existing secondary sale actions.
- Redesign of all non-POS/Home screens in this first slice.

## Content and data

Use the existing app data and actions for the catalogue, current sale, payment/customer choices, and synchronization state. Do not invent business figures or add new report data to Home. The exact Home information hierarchy is still open.

## Platform and integrations

- Native Android Kotlin/XML with the existing Material 3 stack.
- Keep existing API, Room/offline queue, barcode scanning, payment, and receipt/share integrations unchanged.
- Adapt layouts to the app’s supported screen sizes and Android text scaling.

## Constraints

- Use native Android components; do not add React/Vue web UI libraries or a web smooth-scroll dependency.
- Do not add dependencies without approval.
- Do not alter ledger-first posting, tax calculations, balances, or payment semantics.
- Keep the existing app identity and all current sale capabilities.

## Brand and tone

- The palette should be refreshed.
- Retain the Hisab name and identity.
- Exact colors, personality, and visual references remain open for the UX/UI design phase. A clear, trustworthy, outdoor-readable direction is a working suggestion, not a selected design.

## Lifecycle

Preserve current launch, sign-in, company selection, and sale restoration behavior. First-use onboarding changes are outside the initial POS/Home scope until specified.

## Edge cases and states

- Item not found or out of stock.
- Payment or charge failure.
- Sync failure, slow response, or temporary network loss with the existing queued-sale recovery.
- Varied phone sizes, outdoor lighting, and larger text.
- Role-based access restrictions must remain clear and must not imply that a blocked action succeeded.

## Assumptions (signed off)

- POS and Home are the first redesign slice; other areas follow later.
- Item lookup through charge is the primary flow; secondary sale actions remain available.
- All existing financial and synchronization behavior stays unchanged.
- The palette may change, while the Hisab name/identity remains.
- No new dependencies, APIs, or backend features are part of this design slice.

## Open questions

- Which palette, visual personality, and references should define the refreshed look?
- Which language/localization needs should be considered for hawkers?
- What information should Home prioritize among its several jobs?
- What are the needs of staff/bookkeepers and other secondary roles?
- What numeric target should be set after measuring the current sale-flow baseline?

## Decision log

| Decision | Options considered | Chosen | Why |
|---|---|---|---|
| Primary user and context | Fixed shop counter; back office; mobile vendor | Mobile hawker selling while moving | This is where the app is most used |
| First job | Sales; stock; parties; reports | Find items and charge with fewer steps | Highest-priority use while selling |
| First scope | All screens; POS/Home; POS only | POS and Home first | Other areas can follow after this slice |
| Supporting sale actions | Remove; keep secondary | Keep secondary | Main flow should be clear without removing current capabilities |
| Network failure | Block; preserve queue | Preserve queued-sale recovery and show pending state | Avoid losing a sale on temporary connectivity loss |
| Success signal | Speed; errors; readability | Fewer taps and less time per sale | Directly measures the primary job |
| Palette | Keep current; refresh | Refresh palette, retain Hisab identity | Requested while keeping recognition |
| Accessibility | One screen size; adapt | Varied screens, larger text, high contrast | Device conditions vary |
