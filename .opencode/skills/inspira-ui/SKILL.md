---
name: inspira-ui
description: Use Inspira UI to design or implement animated Vue 3 and Nuxt interfaces. Invoke when the user asks for Inspira UI, Vue/Nuxt animated components, decorative backgrounds, text effects, 3D/WebGL UI, or wants a component from unovue/inspira-ui. Do not use for React-only projects.
license: MIT
---

# Inspira UI

Use the locally cloned upstream Inspira UI repository as the source of truth:

- Repository: `~/.claude/skills/inspira-ui`
- English docs: `~/.claude/skills/inspira-ui/content/en`
- Components: `~/.claude/skills/inspira-ui/components/content/inspira/ui`
- Installation guide: `~/.claude/skills/inspira-ui/content/en/1.getting-started/2.installation.md`

## Workflow

1. Inspect the target project's framework and versions before proposing a component. Inspira UI targets Vue 3/Nuxt and its current docs assume Tailwind CSS v4. For Tailwind v3, use the upstream v1 guidance instead of blindly applying v2 code.
2. Search the local English docs for a component matching the requested effect. Read that component's documentation, API table, instructions, and referenced source files before editing the project.
3. Reuse an existing project component or dependency if it already provides the effect. Add only the selected Inspira component and its actual dependencies; never copy the entire repository.
4. Follow the project's package manager and existing aliases/style conventions. The upstream baseline dependencies are `@vueuse/core`, `motion-v`, `tw-animate-css`, and `@inspira-ui/plugins`, but install only what the chosen component and project need.
5. Preserve SSR safety in Nuxt. Browser-only APIs, canvas, WebGL, Three.js, and OGL must run client-side and be cleaned up on unmount.
6. Keep decorative layers non-interactive unless required (`pointer-events: none`, appropriate stacking, and no accidental focus targets). Maintain readable contrast and do not hide semantic content behind effects.
7. Respect `prefers-reduced-motion`; provide a static/subtle fallback for looping, parallax, particle, canvas, and 3D effects.
8. Verify the result in the running app at mobile and desktop widths and run the project's lint/type/build checks.

## Retrieval hints

- Component docs are grouped below `content/en/2.components/` by category such as backgrounds, text animations, visualization, cards, and special effects.
- Docs commonly name the component source through `ComponentViewer` metadata. Locate that source in the repository rather than reconstructing it from memory.
- Component-specific CSS variables, keyframes, plugins, and asset requirements in the docs are mandatory unless the target project already provides equivalents.

## Guardrails

- Never use this skill as justification to convert a non-Vue project to Vue.
- Do not add visual effects that hurt performance, accessibility, content clarity, or touch interaction.
- Do not expose secrets or fetch private assets from client code.
- Prefer the smallest component/effect that satisfies the request.
