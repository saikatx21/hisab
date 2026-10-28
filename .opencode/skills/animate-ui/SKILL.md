---
name: animate-ui
description: Use Animate UI to implement accessible animated React and Next.js interfaces with TypeScript, Tailwind CSS, Motion, and the shadcn CLI. Invoke when the user requests Animate UI, an @animate-ui registry component, animated React primitives, motion-enhanced shadcn components, or polished React micro-interactions. Do not use for Vue-only projects.
license: MIT
---

# Animate UI

Use the locally cloned upstream Animate UI repository as the source of truth:

- Repository: `~/.claude/skills/animate-ui`
- Documentation: `~/.claude/skills/animate-ui/apps/www/content/docs`
- Registry/source: `~/.claude/skills/animate-ui/apps/www/registry`
- Installation guide: `~/.claude/skills/animate-ui/apps/www/content/docs/installation.mdx`
- Accessibility guide: `~/.claude/skills/animate-ui/apps/www/content/docs/accessibility.mdx`

## Workflow

1. Confirm the target is a compatible React/Next.js TypeScript project and inspect its package manager, Tailwind, component aliases, shadcn configuration, and installed Motion version.
2. Search the local docs for the requested component. Read its MDX page, registry metadata, source, dependencies, and API references before modifying the target project.
3. If shadcn is not initialized, explain the needed setup and obtain approval before running the initialization command. Do not overwrite an existing `components.json` or theme configuration.
4. Add only the required registry item. The upstream pattern is `npx shadcn@latest add @animate-ui/<registry-name>` (or the target project's package-manager equivalent). Derive the exact registry name from the component docs/registry rather than guessing.
5. Treat installed registry code as project-owned source: adapt it to existing tokens, aliases, component conventions, and product styling instead of wrapping it in unnecessary abstractions.
6. Keep semantic controls, focus behavior, keyboard navigation, ARIA relationships, and escape/outside-click behavior intact for interactive primitives.
7. Respect reduced motion. Prefer an app-level `MotionConfig reducedMotion="user"`; avoid large transforms, parallax, autoplay, and loops when the user requests reduced motion, while retaining useful opacity/color feedback.
8. Verify hydration/client boundaries in Next.js, clean up timers/listeners, avoid unnecessary rerenders, and test both pointer and keyboard use.
9. Run the target project's lint, type-check, tests, and build; inspect the running UI at narrow and wide viewports.

## Guardrails

- Never use this skill as justification to convert Vue or plain HTML projects to React.
- Do not install the entire Animate UI monorepo into an application.
- Do not guess APIs from memory when the local docs and registry source are available.
- Preserve accessibility and content clarity over decorative motion.
- Prefer one purposeful animation over many competing effects.
