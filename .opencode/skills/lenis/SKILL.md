---
name: lenis
description: Integrate or troubleshoot Lenis smooth scrolling in JavaScript, React, Vue, Nuxt, GSAP, WebGL, and parallax projects. Invoke when the user asks for Lenis, smooth scrolling, lenis/react, lenis/vue, lenis/nuxt, ScrollTrigger synchronization, scroll snapping, or Lenis performance/accessibility fixes.
license: MIT
---

# Lenis

Use the locally cloned upstream Lenis repository as the source of truth:

- Repository and core docs: `~/.claude/skills/lenis/README.md`
- Core source: `~/.claude/skills/lenis/packages/core`
- React guide: `~/.claude/skills/lenis/packages/react/README.md`
- Vue/Nuxt guide: `~/.claude/skills/lenis/packages/vue/README.md`
- Snap plugin: `~/.claude/skills/lenis/packages/snap`
- Recommended CSS: `~/.claude/skills/lenis/packages/core/lenis.css`

## Workflow

1. Inspect the target framework, router, scroll container, animation loop, package manager, and existing smooth-scroll/GSAP code. Do not create a second competing scroll controller.
2. Read the relevant local upstream guide before implementation. Use the current `lenis` package/imports; do not revive obsolete `@studio-freight/lenis` examples.
3. Install only `lenis` unless a documented adapter/plugin is actually required. Follow the target project's package manager.
4. Choose one animation-frame owner:
   - Vanilla: `new Lenis({ autoRaf: true })`, or one custom `requestAnimationFrame` loop.
   - GSAP: call `lenis.raf(time * 1000)` from `gsap.ticker`, subscribe `ScrollTrigger.update`, and disable ticker lag smoothing as documented. Do not also enable `autoRaf`.
   - React: use `ReactLenis`/`useLenis` from `lenis/react` and import `lenis/dist/lenis.css`.
   - Vue: use `VueLenis`/`useLenis` from `lenis/vue`; for Nuxt use the documented `lenis/nuxt` module; import the recommended CSS.
5. Preserve native semantics: keyboard scrolling, anchor links, focus movement, `position: sticky`, touch behavior, modals, and route scroll restoration. Configure anchors and nested scrolling intentionally, not globally by habit.
6. Respect `prefers-reduced-motion`. Disable or substantially reduce smoothing for users requesting reduced motion, and avoid motion that blocks content access.
7. Stop/destroy instances and remove listeners/ticker callbacks during unmount, hot reload, route teardown, or reinitialization as appropriate.
8. Test wheel, trackpad, touch, keyboard, anchor links, back/forward navigation, modals, nested scrollers, and mobile viewport changes. Profile for duplicate RAF loops and scroll jank.

## Guardrails

- Do not add Lenis when native scrolling already satisfies the request.
- Never use CSS `scroll-behavior: smooth` as a competing global smooth-scroll system alongside Lenis without a deliberate reason.
- Avoid `allowNestedScroll: true` globally when targeted `data-lenis-prevent` handling is sufficient.
- Do not break browser accessibility or route behavior to achieve a visual effect.
- Prefer the minimum documented configuration; add options only to solve observed behavior.
