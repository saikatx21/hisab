# Local-First Work Handoff

Updated: 2026-12-19
Branch: `feat/p5-local-ledger-foundation` (baseline before current Slice 2 follow-ups: `c4306e3b`; stable tag `v1.1.58`)
Goal and acceptance plan: [`plan.md`](plan.md)
Detailed engineering handoff: [`docs/LOCAL_FIRST_NEXT_AI_HANDOFF.md`](docs/LOCAL_FIRST_NEXT_AI_HANDOFF.md)

## Current ownership

- **Active owner: main agent, Slice 2 local sale gate.** Android checkout calculates and posts through Room when bootstrap and the approved single writer are ready; invoice history/reprint and immutable same-device retries are implemented. Slice 1 opening vouchers and date-effective GST history are verified. Offline Activity flow passed 1/1 and checks saved item/footer content; a Home Robolectric run confirmed cached sales remain visible with no API endpoint; `BillPrinterRobolectricTest` passed 1/1 for saved HTML rendering, disabled JavaScript, and blocked external navigation; the focused sale-domain audit passed 56/56. A disposable Robolectric-to-real-Worker integration passed Android signature/company/writer checks, GST/FIFO/journal replay, 16:00 and midnight checkpoint persistence with prefix retention, mismatch recording without checkpoint advancement, and read-only transaction/stock checks. **Slice 2 is 93% implemented**; production Android Keystore/device behavior and OS print-service handoff remain open. Robolectric WebView returns a null print document adapter, so the OS handoff is not testable in this setup. Full local-ledger report calculations belong to a later slice. No emulator or release APK was used. Admin device-enrollment UI and other unrelated worktree changes were not included.
- **No parallel agent is active.** The Slice 4 stock-screen agent has finished its bounded edit. The Room-first stock-list change was reviewed and its focused Android test passed 2/2 on the current worktree. Device UI and other report surfaces remain unverified.
- **Overall: 1/8 end-to-end slices complete.** Existing code and passing unit tests are partial foundations; they do not satisfy a slice's full end-to-end gate.

## Latest stable release

- Hisab **1.1.58** is published to the OTA endpoint and GitHub Releases from tag `v1.1.58` at commit `c4306e3b`. The OTA publisher confirmed `latest_version_code=2001058`.
- The tagged release workflow (run `50386257112`) passed Android tests, release APK build and signature verification, OTA publication, and GitHub Release upload. APK SHA-256: `f352a09329ea307a869aaff83898e095e544176be500877b8cd976db55dc048c`.
- [GitHub release and APK](https://github.com/saikatx21/hisab/releases/tag/v1.1.58). The phone was disconnected afterward; no install was completed or needed.

## All eight slices

| Slice | Scope | Status | Being worked on now? |
|---|---|---|---|
| 1 | Company bootstrap, Room schema/cache, initial company data and opening state | **100% implementation; complete** — Room 18→19 GST-rate migration, invoice-date lookup, Worker rate parity, and bootstrap integration verified | No — complete |
| 2 | Sale checkout, local ledger posting, collision-safe numbering, bill and history | **77% implementation; partial** — >100-sale manifests supported within signed byte cap; offline UI/runtime recovery gate remains | **Yes — main agent** |
| 3 | Remaining Phase 1/2 transactions through the local ledger | Not complete | No |
| 4 | Local-first reports, registers and catalog reads | **20% implementation; partial** — Room-first stock/catalog reads exist; most reports/registers remain server-backed or unverified | No |
| 5 | Durable twice-daily 16:00 and 00:00 IST scheduling | **65% implementation; partial** — durable checkpoint scheduling exists; device-level recovery remains unverified | No; shares files with Slice 6 |
| 6 | Worker replay, whole-day completeness, device fence and verification status | **75% implementation; partial** — signed manifests, sequence checks, writer fence, replay, and evidence exist; runtime recovery remains | No |
| 7 | Match-gated encrypted full-company `.vyb` backup, latest archive replacement | Not implemented; depends on verified complete snapshot and key/storage design | No |
| 8 | App-controlled restore, validation, device roles and staged local-primary rollout | Not implemented; depends on archive and device identity/fence | No |

Do not count a slice complete until its `plan.md` acceptance gate passes end to end. In particular, archive creation must not proceed from a partial day or a verifier result without device/completeness controls.

### Slice 6 design findings

- Existing Worker auth sessions bind user and company but do not identify a posting device. Add an admin-managed, company-scoped registry keyed by a digest of the device's public signing key; enforce at most one active writer per company in D1.
- Generate the signing key in Android Keystore. Give locally posted transactions a monotonic per-device sequence in the same Room transaction as the voucher. Sign a canonical manifest with company/device, IST business date/cutoff, entry count, contiguous sequence range, and digest of the ordered entries.
- The Worker must check the authenticated company/user, active device and assigned role, signature, manifest digest, and sequence continuity before returning a complete-day match. If batching across requests is needed, retain only bounded FIFO replay state and a rolling digest; never retain raw transactions.
- A valid app signature attests the app key's submission; it cannot prove completeness if the device/app itself is compromised. Never create an archive from an incomplete or unverified manifest.
- Current implementation includes migrations `0086`–`0087`, company-scoped admin device assignment, Android Keystore P-256 signing, local sequence manifests/outbox scheduling, Worker replay and signed request verification. The admin enrollment/assignment UI and client call path are present in the current uncommitted worktree (`MoreFragment.kt`, `PosApi.kt`); validate them in a successful Android run before treating them as shipped. Reboot/offline recovery and end-to-end complete-day proof remain open.

### Percentage basis

The 20% / 65% / 75% values for Slices 4–6 are implementation estimates recorded on 2026-12-19 after searching the existing notes; no earlier explicit percentages were found. They measure implemented scope, not end-to-end completion. The acceptance gates remain the source of truth.

## Graphify

Graphify is the codebase relationship map. Use it to find connected files, callers, dependencies and tests before editing across modules. It can speed up tracing a flow and show where a change may have impact. Refresh the root graph after code edits as the user requested; it is under `graphify-out/`.

Graphify CLI is available at `/home/Saikat2521/.local/bin/graphify`. The current root report was refreshed on 2026-12-19 and contains 5,001 nodes, 13,908 edges, and 251 communities. Use it to trace relationships, then verify behavior from source and runnable checks; it does not prove accounting correctness, test coverage or slice completion. SQL extraction remains unavailable because `tree_sitter_sql` is missing.

## Ponytail

Ponytail is the coding approach for this work, currently at its default **full** level. First understand the real flow, then prefer existing helpers and patterns, standard library or Android platform features, and the smallest correct change. Avoid speculative abstractions and new dependencies. Keep input validation, ledger safety, error handling and user-requested behavior intact; minimal code is not permission to skip those safeguards. Ponytail helps keep implementation focused; it does not replace code review or tests.

## Shared boundaries and verification

- Keep Room as the production-time source of truth; no checkout, posting or report should wait for a server.
- Keep the existing Worker posting routes for legacy clients while migrating app flows.
- Never issue local invoice numbers from an unreserved counter or merge concurrent ledgers without an explicit device fence.
- Do not add dependencies, schema migrations, posting/tax/numbering/API changes, delete user files, or push/release without the approval required by `AGENTS.md`.
- The user declined the test-only `org.json:json` dependency; do not add it without renewed approval. The latest signed release CI run passed Android tests; earlier local Android stub failures should be reproduced before being treated as current.
- Latest release evidence: `android-verify.yml` stable build (run `50384883927`) passed for version `1.1.58`; tagged release run `50386257112` passed tests, APK signature validation, OTA publication, and GitHub Release upload. OTA reported latest version code `2001058`. The connected phone later disconnected before installation; the user said installation is no longer needed.
- The debug variant application ID is `com.hisab.pos.debug`; local builds may use Android's default debug signer, while Codemagic uses the separate stable debug key. It is not a stable-release update APK.
- Worktree contains unrelated user files and secrets. Preserve them; never stage, print, or change `.env`/secret files. Stage only explicitly reviewed paths if a later authorized commit is requested.

## GitHub runner constraints

- `feat/p5-local-ledger-foundation` is pushed to `origin` at `c4306e3b` and tagged `v1.1.58`. The worktree still contains unrelated uncommitted user changes; preserve them.
- `android-verify.yml` manual dispatch accepts optional `stable_version` (for example `v1.1.58`) to build and upload a signed stable-versioned artifact only. It does not publish OTA.
- `android-release.yml` runs on `v*` tags and publishes to OTA plus GitHub Releases. `v1.1.58` has already completed successfully; do not retag or rerun its publication.
- `android-lint.yml` has a manual dispatch, but runs lint only. A cloud run of exact uncommitted code still needs a separate safe CI route.

## Next actions

1. Keep Slice 1 effective-dated product GST behavior gated pending CA confirmation; review tenant/scope refresh overwrite paths.
2. Finish Slice 2 with airplane-mode UI/print/history and Android-to-Worker outbox recovery gates; the local sale path is already wired in MainActivity.
3. Continue slices 3–8 in `plan.md` order; keep the overall count at 1/8 and increment only when another full end-to-end gate passes.
4. Refresh Graphify at each code checkpoint and record implementation percentage separately from gate completion.
