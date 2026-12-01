# Hisab Android POS/Home — Design Brief

**Status:** Ready for Phase 3 visual design approval. No visual system or screen mockup has been selected yet.
**Platform:** Native Android Kotlin/XML using the existing Material 3 stack.

## Design objective

Redesign Home and POS for a hawker selling while moving. Help the user find items and charge a sale with fewer taps and less elapsed time, while keeping the current sale visible and recovery understandable.

## Approved direction

Use a **Home workbench + one-screen live sale** hybrid:

- Home supports several daily jobs and keeps Sell easy to reach.
- The live sale is the hero screen, with item discovery, basket, total, and charge in one continuous view.
- Payment/customer setup, clear, print, share, and sync recovery remain available as secondary actions.

## Audience and context

The primary user is a mobile hawker/vendor who owns or operates the business. Use happens on Android phones with varied sizes and lighting, often outdoors and while moving. Touch reach, glance clarity, readable contrast, and resilience to larger text settings are required. Product lookup combines text, scanning, categories, and favorites. Network is usually reliable, but the existing queued-sale recovery must remain clear.

## Design requirements

- Refresh the visual palette while retaining the Hisab name and identity.
- Support varied screen sizes and Android text scaling.
- Use clear, high-contrast, touch-friendly controls suited to outdoor use.
- Keep the primary item-to-charge path visually dominant without removing current sale capabilities.
- Show distinct empty, loading, no-match, stock-limited, ready, charging, posted, pending, rejected, and recovery states as applicable.
- Keep Home useful without inventing new business metrics or data.
- Follow the approved UX flow and screen inventory in [ux-brief.md](ux-brief.md).

## Guardrails

- Preserve ledger-first posting and all current tax, price, payment, permission, API, catalogue, and synchronization behavior.
- Preserve queued-sale recovery; a pending sale must not be represented as posted.
- Use native Android components and existing dependencies. Add no dependencies without separate approval.
- No backend, database, API, or new product-feature work is included.
- Do not redesign non-POS/Home areas in this first slice.

## Design-stage questions

- Select the refreshed palette, visual personality, and any references.
- Decide the Home content hierarchy while respecting that no single Home job was prioritized.
- Confirm language/localization needs and the desired treatment for staff/bookkeeper users.
- Set a numeric speed/tap target after measuring the existing flow.

## Approval gate

Phase 2 UX flows and inventory are approved. Begin Phase 3 visual design only after the user approves that next phase. Implementation and code changes require their own review against the selected design and the repository's phase/verification rules.
