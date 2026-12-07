# Current Goal — Hisab Android Prompt Implementation

**Status:** Active; implementation and release are not complete.
**Updated:** 2026-12-07
**Branch:** feat/p6-secure-onboarding (never push to main, master, or production).

## Objective and scope

Finish the 66 feature IDs in designs/final/AI_IMPLEMENTATION_PROMPT.md in the native Android app, including shortcut destinations. Use docs/AI_IMPLEMENTATION_AUDIT.md as the item-by-item tracker. The user authorized implementation and, in the latest instruction, asked to push the completed features/shortcuts and build a stable release. Do not publish a partial implementation as the completed objective. Preserve the existing ledger, posting, tax, permissions, offline sale recovery, app languages, theme modes/palettes, and Navi font. Android only; do not redesign the legacy web clients. Later user choices override reference details, including removal of the item-share action.

## Current audit

- 33 Exists, 28 Partial, 5 Missing of 66 IDs, according to the current audit table. This is a code inspection status, not a runtime verification count.
- Existing shortcut and entry-point inventory is at the end of docs/AI_IMPLEMENTATION_AUDIT.md. It covers root tabs/FABs, Home transaction/party shortcuts and sheets, Dashboard cards, Items/Stock actions, Books reports, and More/settings.
- Known gaps require domain/API support: open/unpaid sale status and open sales, network-linked parties, cheque records, license data, order reports, some tax/expense/other-income reports, and currently unsupported settings/destinations. Do not add placeholder routes or infer balances. Financial calculations/posting must remain server/ledger backed.

## Latest implementation in this worktree

- The current release fix checkpoint also contains UI compile fixes in `ThemeDialog.kt`, `BindingFragment.kt`, and `MoreFragment.kt`; `BookReportPresentationTest` expectations now match the existing Title Case output and stock-summary total row.
- The later lint failure for `LocalDate` on minSdk 24 was fixed in commit `b587694` using API-24-compatible `SimpleDateFormat` parsing/formatting. Branch CI run `47808628044` is still active; no stable APK or OTA publication is confirmed.
- Codemagic feature-branch builds intentionally skip OTA publishing. Only a `v*` tag sets `CM_TAG` and executes the R2 publish step. The next intended stable release is `v1.1.44`; `android/version.json` is set to 1.1.44 so the release tag matches.

## Latest release attempt

- Tag `v1.1.43` failed previously. Log `logs_128980376710.zip` exposed Kotlin errors; those were fixed in `ac71295`. CI then exposed stale report assertions, updated in `3f3be61` and `64c18d4`; the next run got past unit tests and release assembly but lint rejected three `java.time.LocalDate` calls on minSdk 24. Those were fixed in `b587694`.
- GitHub branch verification `47808628044` is the active check for `b587694`. Codemagic success on an untagged branch does not publish OTA. Stable release requires tag `v1.1.44`, GitHub release success, and successful Codemagic/Worker R2 publish; verify the release manifest before reporting an app popup can appear.

## Worktree and handoff cautions

- The worktree is heavily modified and includes unrelated/prior user work plus untracked design/log/sample files. Inspect git status --short --branch and every staged diff before committing. Never use git add -A; stage explicit, reviewed paths only. Never stage otpserver.env, logs, archives, user data, or secrets. Do not discard any existing changes.
- PROGRESS.md is the detailed chronological work log; docs/ARCHITECTURE_MAP.md maps feature implementation points. Read both before the next batch. Also read AGENTS.md and relevant parts of Indian-BookKeeping-Software-Functional-Spec.md.
- Active phase in the repository instructions is Phase 6. Do not add dependencies, edit applied migrations, change schema/public APIs/posting/tax/numbering behavior, deploy Worker, or alter protected files without the applicable approval. The broad feature request authorizes app implementation; follow explicit approval constraints in AGENTS.md for protected changes.
- Do not claim success from static checks alone. Build and run relevant tests when authorized/available; the user specifically requested a stable release after implementation. Validate package/signature with the registered permanent release key, then publish on the feature branch/tag workflow without pushing a protected branch.

## Release checkpoint requested

- Target signed stable tag: v1.1.44 (v1.1.43 already exists but failed). The 66-ID objective is still active at 33 Exists / 28 Partial / 5 Missing; this checkpoint must not be described as completing the full inventory.
- Push only reviewed source/docs/version files from the current feature branch. Exclude unrelated instructions/design assets/logs/samples/secrets and the untracked one-off production SQL fixup. Verify the signed build in CI before creating the release tag.

## Next action

Continue from Partial/Missing rows in docs/AI_IMPLEMENTATION_AUDIT.md. For each change: inspect the current API/domain and existing UI first, implement the next coherent slice in its intended Android section, update the audit and PROGRESS.md, and run the narrowest authorized verification. Do not change audit totals until corresponding full feature behavior has evidence. After all 66 IDs and shortcuts are implemented and re-audited, build/verify a signed stable APK, then push the completed changes and create the stable GitHub release as requested.
