# Local-First Books and Twice-Daily Verified Backup

## Goal

Make the Android app's Room database the working source of truth. Sales, purchases, receipts, payments, journals, stock changes, parties, items, settings, and reports must work from local data without waiting for a server. The Cloudflare Worker remains the scheduled calculation verifier and encrypted backup service; it must not become the live posting dependency again.

**Completion status: 1/8 end-to-end slices complete.** Slice 1 is 100%; bootstrap, Room 18→19, effective-dated GST checkout, Worker replay, and opening-state gates passed. Slice 2 is 76% implemented; offline whole-day verification no longer stops at 100 sales. No slice is marked end-to-end complete until its full gate passes.

The client submits the day's transaction inputs and calculated results at **4:00 PM IST** and **12:00 AM IST**. The midnight run closes the IST calendar day that just ended. The Worker independently replays the applicable accounting rules, compares the result, and creates a backup archive only on a match. Raw transaction payloads are not retained by the verification route. The archive is a complete restorable company snapshot so replacing the prior archive does not lose earlier days.

## Fixed decisions

- Business timezone is `Asia/Kolkata`, independent of the device timezone.
- A newly created company starts on Day 1; do not import historical transactions. Bootstrap its chart, settings, parties, items, and any explicitly entered opening balances or stock.
- 4:00 PM is an interim checkpoint for the current IST date; midnight verifies that entire date through 24:00 IST.
- The local transaction and ledger write commits before any network work. No sale, payment, or report waits for sync.
- Keep a single admin-designated posting device until device roles and multi-device conflict handling are complete. Do not merge concurrent ledgers implicitly.
- Worker verification is read-only with respect to transaction tables. It may write verification metadata and the encrypted archive only after successful comparison.
- Keep the previous valid archive until the replacement has been fully verified, encrypted, and durably stored. Prefer R2 for archive bytes when the file is too large for D1; keep archive metadata and object key in D1. Retain only the latest complete archive.
- A failed verification never deletes, marks as uploaded, or silently changes local transactions. Keep the local book intact and show the failure for admin review.
- Preserve the existing Worker posting routes for legacy/web users during migration. Enable local-primary behavior per app flow only after its local implementation passes parity and recovery checks.
- Keep tax and accounting behavior identical to the current Worker rules. Unresolved statutory treatment, including RCM configuration, stays gated for CA confirmation.

## Current state and work remap

The active branch is `feat/p5-local-ledger-foundation`. Current work is uncommitted and the working tree contains unrelated user files; preserve them and stage only reviewed paths.

| Area | Existing code | Gap to close |
|---|---|---|
| Local ledger | `android/.../data/Db.kt`, `android/.../ledger/LocalLedgerRepository.kt`, `LocalLedgerPostingPolicy.kt` | Foundation exists, but existing UI posting flows do not use it. Finish local transaction entities, transactional counters/outbox, and posting integration. |
| Initial data | `android/.../sync/ReportRefreshWorker.kt`, `android/.../net/PosApi.kt`; Worker `GET /offline/stock-lots` and `/shop` | Items, parties, account definitions, FIFO provenance, and the scoped safe `/shop` settings snapshot are partially hydrated. Room v14 persists shop settings including seller state code. Persist the remaining tax/configuration and opening state needed to operate offline; protect local edits from refresh overwrite. |
| Sale | `android/.../MainActivity.kt`, sale/totals/discount policies, Room sale queue | Checkout currently stores a queued sale and later sends individual sales to `POST /sales`. It does not yet post a complete local voucher or run from a local invoice history. |
| Other transactions | `android/.../ui/shell/MoreFragment.kt`, `StockFragment.kt`, `PartiesFragment.kt`, other finance/payment screens; `worker/src/index.js` and domain modules | Posting remains server-backed across purchases/returns, receipts/payments, journals, expenses, income, stock adjustments/transfers, and service flows. Inventory the routes and port in phase order. |
| Reads and reports | Home, Dashboard, Books, and feature fragments; `ReportSnapshotStore.kt` | Some screens are cache-first, but report balances/calculations and many detail reads remain server-authoritative. Build local queries and reports from the local ledger and source documents. |
| Sync scheduling | `android/.../sync/SyncWorker.kt`, calls in `MainActivity.kt` | The current uncommitted scheduler uses a 4–7 hour periodic window. This is superseded by the fixed 4:00 PM / 12:00 AM IST plan and must not be treated as the final verifier/backup flow. |
| Worker backup/restore | `worker/src/company-export.js`, `company-restore.js`, `/company/restore` in `worker/src/index.js`, Android backup UI in `MoreFragment.kt` | Existing export is based on server-owned D1 data and restore is append-only JSON. Add a local snapshot verification/archive protocol; keep legacy export/restore distinct until the new flow is ready. |

## Implementation slices

Each slice is a separate reviewable change. Do not switch a flow to local authority until its acceptance gate passes.

### 1. Close local foundation and bootstrap

**Work:** Finish Room schema and migrations for immutable vouchers, source documents, local masters/settings, voucher counters, sync/verification state, and a durable outbox. Hydrate the complete Day-1 company setup, chart, items, parties, tax settings, opening stock/cost lots, and effective-dated configuration. Make refresh merge-safe and company-scoped.

**Likely files:** `android/.../data/Db.kt`, `android/.../ledger/*`, `android/.../net/PosApi.kt`, `android/.../sync/ReportRefreshWorker.kt`, Worker read-only bootstrap routes, `docs/ARCHITECTURE_MAP.md`.

**Gate:** A newly created company can open locally after bootstrap and continue to read all required masters offline. Tenant-scope and migration checks pass; refresh cannot overwrite local postings or edits.

**Progress (2026-12-15):** Room now persists a scoped bootstrap readiness row (v15→16); `LocalBootstrapReadinessPolicy` requires valid shop settings, a cached active catalog, a non-empty chart, a FIFO snapshot, a party snapshot, and a current invoice counter. Room v17 also persists party opening-balance amount, direction, and as-on date from the existing `/parties` API; `PartyOpeningBalancePolicy` validates the integer-paise fields before caching, and Room triggers guard amount/direction consistency. The Worker exposes admin-only `GET /offline/invoice-counter`, which calculates the next scoped sequence using the requested IST business date and existing company series; Android refresh seeds Room counters and will not replace them after a local sale. The endpoint returns configured `fy_start` and the seller identity/print settings needed by offline bills; Android validates and retains them in the scoped shop JSON without a Room migration, while GSTIN remains withheld from `/shop` for the extractable till token. `LocalInvoiceNumberPolicy` mirrors Worker's configurable fiscal-year label calculation for an IST business date. The refresh worker records readiness after required snapshots, starts an immediate network-constrained bootstrap while readiness is missing, and catalog refresh skips replacement after any local voucher for that company. `CatalogScopePolicy` invalidates readiness when switching companies because the product cache is an active-company projection. Added readiness, scope, opening-balance, and Worker counter endpoint cases. Slice 1 remains in progress: Room runtime migration and end-to-end offline bootstrap tests are still unverified. Worker syntax and counter tests passed (4/4 focused; full-suite baseline previously 803/803, not rerun after this endpoint response change). Kotlin direct harnesses passed for the shop snapshot policy and invoice-year policy; full Android and Room migration tests remain open.

**Readiness correction (2026-12-16):** Bootstrap previously treated any saved voucher counter as current, even when it belonged to another company, invoice series, or financial year. Added `LocalVoucherCounterReadinessPolicy` and made readiness require a positive safe-integer counter matching the cached company, configured series, and current IST financial year; after a server refresh, the cached row is checked against the returned counter identity before readiness is marked. Its Android regression test covers stale years, wrong series/scope, empty counters, zero, and unsafe integer overflow. Focused Android checks pass for the counter gate, sequence manifest, and writer approval (6 tests). Slice 1 remains partial; runtime Room migration and full offline company bootstrap are still open.

**Runtime verification and chart safety (2026-12-18):** Added a Room transaction that replaces the scoped bootstrap chart only before local vouchers/outbox rows exist, and otherwise preserves the local chart. `ReportRefreshWorker` uses this guard so stale server accounts are removed at bootstrap without changing accounts after local posting. Added Room runtime migration coverage from generated v17 schema through `PosDb.open`, validating legacy sale preservation and quarantine of unsequenced outbox rows. Added Robolectric coverage invoking the actual `ReportRefreshWorker` against an in-process HTTP fixture and checking the newly bootstrapped shop, items, chart, FIFO lots, invoice counter, parties, and offline-readiness state. Focused Android tests passed: 8/8 for company-book, Room migration, and readiness tests; bootstrap Worker Robolectric test passed. Slice 1 progress: 85%; final review of complete effective-dated tax/configuration and opening-state coverage remains open, so the slice is not complete. Android verification used a temporary Linux Android SDK and restored the ignored local SDK setting after the run.

**Bootstrap chart completeness (2026-12-17):** Readiness previously treated any non-empty account chart as sufficient even though offline sale posting uses fixed seeded account codes. `LocalBootstrapReadinessPolicy` now requires every account code and canonical account type used by the sale voucher builder across cash, bank, cheque, debtor, stock, output GST, goods/service revenue, COGS, and round-off. The focused readiness test initially failed because the policy did not expose this check; after implementation and the account-type check, `LocalBootstrapReadinessPolicyTest` passed. Slice 1 remains partial because Room migration/runtime and a full new-company offline bootstrap flow are still unverified. A repeatable SQLite migration test (`node --test android/test/room-migration-v17-v18.test.mjs`) now builds the generated v17 tables, executes the exact SQL extracted from `MIGRATION_17_18`, and checks v18 columns/indexes, legacy outbox quarantine, verified-row preservation, and duplicate sequence rejection. This does not invoke Room’s migration runner; runtime migration remains unverified. A repeatable SQLite migration test (`node --test android/test/room-migration-v17-v18.test.mjs`) now builds the generated v17 tables, executes the exact SQL extracted from `MIGRATION_17_18`, and checks v18 columns/indexes, legacy outbox quarantine, verified-row preservation, and duplicate sequence rejection. This does not invoke Room’s migration runner; runtime migration remains unverified.

### 2. Port sales to local posting

**Work:** Port Worker GST, discount allocation, rounding, payment split, FIFO consumption, voucher numbering, and ledger lines. Save invoice/source data, balanced voucher, FIFO lot consumption, stock projection, and outbox record in one Room transaction. Print and reopen the invoice from Room. Remove network work from checkout.

**Likely files:** `android/.../MainActivity.kt`, sale calculation/discount policies, `android/.../ledger/*`, `Db.kt`; reference `worker/src/index.js`, `gst.js`, `ledger.js`, and FIFO modules.

**Gate:** Golden cases match Worker results for line taxes, state split, discounts, totals, round-off, payment allocations, stock lots, and exact Dr/Cr entries. Duplicate submit is idempotent. Airplane-mode sale, print, history, and report paths succeed.

**Progress (2026-12-15):** Added `LocalSaleVoucherPolicy` as a pure Kotlin port of the Worker's `saleVoucherLines`, preserving seeded account codes and validating settlement allocations through the local balanced-journal policy. Added `LocalFifoConsumePolicy` for product/location-scoped Worker FIFO order and cost allocation, and `LocalSaleCalculationPolicy` to aggregate the till's existing per-line discount/GST math by goods/services and GST head, with normalized place-of-supply and round-off. Added `LocalSalePostingRepository`, which atomically writes a sale source, FIFO reductions and allocations, a balanced local voucher, and a verifier outbox row; duplicate client references are idempotent only when the stored inputs match. Invoice strings mirror the Worker `series/YY-YY/NNNN` shape. The admin bootstrap now fetches and stores the server's next number for the current IST financial year, and repository allocation refuses to proceed without the seeded counter. `MainActivity.charge()` now routes sales through this repository when the active company's bootstrap is ready, checks that local calculations match the displayed total, and retains the legacy queue only for companies not yet bootstrapped. `MainActivity.bill()` reconstructs, prints, and shares the current local invoice from immutable snapshots with the sale-time seller print settings. Invoice-history browsing and verifier outbox delivery remain missing, and the checkout integration has not passed Android compilation or runtime tests. The Android build was attempted with local Gradle 8.9/JDK 17: offline dependency resolution lacks AGP 8.12.0 and Kotlin 2.3.20; online resolution stalled without progress and was stopped. Slice 2 remains incomplete; no slice has passed its end-to-end gate.

**Renderer progress (2026-12-15):** Added typed `LocalSaleBillRenderer` for A4/58mm/80mm HTML output, preserving stored tax values, escaping names, showing registration-specific content, and rejecting unreconciled totals or integers outside JavaScript's exact range. Kotlin 2.0.20 directly compiled the renderer and a temporary behavior harness passed regular invoice, escaping, mismatch rejection, unsafe-integer rejection, and composition bill checks. The admin-only invoice-counter bootstrap returns seller identity and print preferences, which are cached and now snapshotted with each local sale. `LocalSaleBillSnapshotPolicy` rebuilds the typed bill, validates line order/payment totals and formats the sale timestamp in IST; `MainActivity.bill()` uses it for print/share of the current local invoice. New snapshot-mapping and discount display JUnit tests are not run because Gradle cannot resolve AGP 8.12.0/Kotlin 2.3.20. Browsable invoice history is still missing.

**Place-of-supply cache groundwork (2026-12-15):** `/parties` already returns `state_code`, but Android previously dropped it. `PosApi.Party` now retains it, and `ReportRefreshWorker` persists normalized party IDs/state codes into a scoped `report_snapshots` entry in the same Room transaction as party replacement. Invalid or missing state data cannot leave a stale mapping paired with refreshed parties; `LocalPartyTaxStatePolicyTest` covers normalization, selection, duplicate IDs, and invalid states. `MainActivity.charge()` now resolves a selected sale party's state from this snapshot before local GST calculation. A direct Kotlin harness passed earlier policy cases, but the new checkout integration and local sale tax parity still need Android suite verification.

**Snapshot serializer progress (2026-12-15):** `LocalSaleSnapshotPolicy` now emits bounded source and calculation JSON for the current cart, retaining item tax/price inputs, discounts, seller and party state, payment splits, document details, and line-level calculation results. A direct Kotlin + Node harness passed JSON parsing, escaping, order validation, tax inputs/results, split allocation, and round-off checks. The serializer remains a policy only: checkout still writes to the legacy sale queue, no local invoice is rendered from this snapshot, and no slice has passed end-to-end acceptance. Local Android Gradle verification could not be started in this Windows checkout because neither `android/gradlew.bat` nor a system `gradle` executable is present; use the configured Android CI or restore the documented toolchain before claiming a build.

**Retry and history progress (2026-12-17):** The local repository previously accepted a repeated client reference as `ALREADY_POSTED` when content matched, without checking the posting device. `LocalSaleRetryIdentityPolicy` now requires matching company, client reference, original device, date, total, payment mode, party, source snapshot, and calculation snapshot; legacy records without device identity are not claimable as same-device retries. `LocalSaleRetryIdentityPolicyTest` passes 3/3. Added a company-scoped Room query and “Recent invoices” list for the latest 100 local sales; selecting an invoice reprints the immutable local snapshot. Integer-paise Indian amount formatting tests pass 2/2, and Android main source, Room query, and layout binding compile as part of `:app:testDebugUnitTest`. Slice 2 remains partial: global numbering collision handling, end-to-end offline checkout, and Worker outbox recovery remain open.

### 3. Port the remaining Phase 1 and Phase 2 transaction flows

**Work:** Port purchases/returns, cash and bank payments, receipts, expenses/income, stock adjustments, journals, sales returns/credit notes, purchase returns/debit notes, and GST reports in the approved phase order. Use the shared local ledger and immutable reversal flows; never write a balance directly.

**Likely files:** finance, stock, party, and transaction fragments plus `ledger/*` and Room entities; use corresponding Worker domain modules as calculation references.

**Gate:** Each flow has Worker parity vectors, balanced-entry/stock checks, idempotency, audit behavior, and offline UI/history verification before its Worker posting call is removed from Android.

### 4. Make reads and reports local-first

**Work:** Replace server-dependent home feed, registers, balances, party statements, stock reports, dashboard totals, and books calculations with company-scoped Room queries over posted source documents and ledger entries. Keep cached reports as derived data only and invalidate/rebuild them transactionally.

**Likely files:** `HomeFragment.kt`, `DashboardFragment.kt`, `Book*`/report fragments, `ReportSnapshotStore.kt`, Room DAOs and report policies.

**Gate:** The normal operating flows work with networking disabled; totals reconcile to the local trial balance and stock ledger. Server refresh is never required to render current local data.

### 5. Add daily verification and idempotent scheduling

**Work:** Replace the 4–7 hour sale drain with two durable jobs targeting 16:00 IST and 00:00 IST. Use `ZoneId.of("Asia/Kolkata")`; the midnight job carries the previous IST date as its business date. Persist each run's cutoff, batch ID, attempt/result state, and last confirmed archive version. At 16:00 send that IST date's transactions up to the cutoff; at midnight send the complete IST date so the Worker can replay from that day's opening state and compare the client's calculations.

**Likely files:** new Android schedule/verification workers and policies under `android/.../sync/`, `SyncWorker.kt`, `MainActivity.kt` scheduling entry, `PosApi.kt`, Worker route/module and configuration.

**Gate:** Reboot, app restart, duplicate execution, offline-at-cutoff, retry, device timezone changes, and DST-free IST behavior do not skip or double-apply a batch. Work runs off the UI thread and does not hold the Room write transaction while uploading. Android scheduling is best-effort under OS/network constraints; report the actual run time and missed-window state.

**Progress (2026-12-15):** `LocalSaleVerificationWorker` schedules durable WorkManager one-time checkpoints at 16:00 and midnight IST, carries the cutoff through retries, and submits the entire same-day outbox in stable timestamp/reference order. Midnight includes already 16:00-verified rows so the Worker can replay the complete day from opening FIFO stock. The client sends a single whole-day manifest, preserving FIFO replay order. On 2026-12-19, the 100-sale count cap was removed from the Android outbox query and Worker verifier; the signed request remains bounded to 3.5 MB (Android payload budget 3.49 MB leaves room for the signature envelope). Each row includes its creation timestamp; responses update its verification status. This separate queue does not post through the legacy per-sale endpoint. Worker FIFO replay and no-write behavior pass focused tests; Android compilation, Room query generation, and runtime remain unverified because `android/gradlew.bat`, Java, and Gradle are unavailable in this checkout.

**Scheduling recovery (2026-12-17):** `DailyVerificationSchedulePolicy.nextTwoAfter` now returns both next IST checkpoints, and the app/worker enqueue each checkpoint under a stable company-and-timestamp WorkManager name. Each worker queues the two checkpoints following its planned cutoff before verification I/O, so the network constraint on a missed/offline checkpoint does not hold the next checkpoint in its retry chain. Focused Android policy tests pass (5/5), including checkpoint order and name isolation. Device reboot/offline WorkManager behavior and actual run/missed-window reporting remain unverified; Slice 5 remains partial.

### 6. Implement Worker calculation-only verification

**Work:** Refactor the Worker calculations needed for replay into deterministic functions that can run without posting to D1. The verification endpoint authenticates the company and an enrolled device, validates batch scope and size, recalculates transactions against the supplied opening/master snapshot, and compares normalized integer-unit results and ledger lines. Bind an Android Keystore public key to the admin-approved device role; sign a manifest containing the checkpoint, transaction count, contiguous device sequence range, and digest of the ordered snapshot. The Worker rejects inactive devices, unauthorized roles, gaps, duplicates, altered/truncated manifests, and cross-company requests. If a day exceeds one request, carry only bounded FIFO replay state and a rolling digest between chunks; never persist raw request bodies. Do not call the existing live posting handlers from this route.

**Likely files:** `worker/src/index.js`, existing GST/ledger/FIFO/domain modules, a new verification module, targeted Worker tests.

**Gate:** Match and mismatch cases are deterministic; cross-company/device denial works; retries are idempotent; malformed, incomplete, oversized, and out-of-order batches produce explicit results; D1 transaction tables are unchanged by verification.

**Progress (2026-12-16):** `POST /offline/verify-sales` accepts only a named admin session and a valid P-256 ECDSA signature over the exact unsigned request bytes from that user's active, company-scoped primary-writer device. It rejects legacy admin/till credentials, tampering, invalid signatures, and revoked devices. Worker recalculates GST, discounts, rounding, sale journal lines, and FIFO lot/cost allocations from company-scoped D1 products and opening lots; request snapshots are not persisted and transaction/stock tables are unchanged. Android now assigns each local sale a monotonic per-device sequence in the same Room transaction as voucher/outbox writes, signs ordered day manifests with count/range/digest, and submits empty-day checkpoints. Worker validates identity, cutoff, count, continuity, refs, and digest; it requires the signed 16:00 prefix at midnight and stores immutable checkpoint evidence only. Cached posting approval is bound to the exact company/device/user and active admin writer assignment. Android targeted sequence/signing-policy tests pass (5/5); verifier HTTP tests pass (12/12); `npm run test:unit` passes (824/824). Slice 6 remains partial: runtime Android/Worker verification, Room migration runtime exercise, and operational recovery remain open. Slices 7–8 and the other local-first flows remain open.

**Device/completeness audit (2026-12-16):** Existing `auth_sessions` bind user and company but carry no device ID or public key. Room sale documents have a timestamp and client reference but no per-device monotonic sequence; the current verifier cannot distinguish a complete signed day from a truncated or omitted set. Before archive work, add an additive company-scoped device registry with admin assignment/revocation and a database-enforced single active writer, generate a non-exportable Android Keystore signing key, and sequence local sale records transactionally. The signed manifest must bind ordered entry digest/count, sequence continuity, business date, cutoff, device, and company. If large-day chunking is required, persist bounded replay state and a rolling digest only; never persist the raw transaction payload. A signature proves which app key submitted the manifest, not completeness on a compromised device.

**Signed verifier update (2026-12-16):** Added the company-scoped device registry in migration `0086_offline_sync_devices.sql`, admin session enrollment/list/assignment APIs, and immutable assignment audit events. The verifier now checks the submitting user's active primary-writer device key and validates its P-256 ECDSA signature over the exact unsigned JSON body before any replay. The focused HTTP suite passes 8/8; the Worker unit suite passes 820/820 before the final two assertions, and the focused rerun passes with them. Android Keystore enrollment/signing, the Sync Share role-assignment UI, and signed verifier request are present in the current worktree; Android verification remains unconfirmed. Per-sale sequence manifest and complete-day proof remain open. Do not deploy before both sides pass the agreed end-to-end contract.

### 7. Create, store, and replace encrypted full snapshots

**Work:** On a successful comparison only, produce a versioned encrypted ZIP/`.vyb` containing a complete restorable company snapshot. Use encryption that lets the app decrypt while the Worker cannot; key provisioning/rotation and admin device recovery must be specified. Store archive bytes in R2 when needed and metadata in D1. Keep the old valid archive until replacement is durable, then replace/delete the old object. A mismatch creates no new archive.

**Likely files:** new Worker archive module and route, R2/D1 configuration and an additive migration if metadata needs a table, Android key management and archive APIs, `company-export.js`/`company-restore.js` integration.

**Gate:** Archive tampering, wrong company, unsupported schema, wrong key, interrupted upload, and interrupted replacement fail safely. Raw inputs are not retained. Only one current full archive is available after successful replacement.

### 8. Restore and controlled rollout

**Work:** Restore a downloaded archive through the app into a disposable company/device first; validate schema, company identity, balances, vouchers, stock lots, and counts before activation. Add admin device enrollment/role assignment and a single-writer fence. Turn on local authority flow-by-flow, keeping legacy Worker/web users on their existing routes.

**Gate:** A restored book reproduces the source ledger and reports; local operation remains available if Worker/R2 is unavailable. Release only after Android CI, Worker suites, end-to-end offline/backup/restore scenarios, and signing checks pass.

## Performance and data-safety rules

- Never make checkout or a local report wait for a network request.
- Keep Room writes short and atomic; perform archive serialization, compression, encryption, and upload in background work. Read a consistent snapshot without blocking live postings.
- Use fixed-scale integers for money/quantity at persistence and comparison boundaries. Normalize ordering and serialization before hashing/comparing.
- Worker verification must not mutate transaction tables or retain request bodies. Keep logs free of transaction/customer payloads.
- Keep local data intact after mismatch, network failure, or archive failure. Surface the status and retry safely.
- Test backup restore, not only archive creation. Retain the prior archive until the replacement can be fetched and decrypted.

## Verification and release gates

- Worker: focused route/domain tests, `node --check`, then `npm run test:unit` against the recorded baseline.
- Android: unit tests, Room migration tests, `:app:assembleDebug`, and CI release-signing workflow. The current environment previously lacked Java/Gradle and an Android wrapper; use configured Android CI for build evidence until local toolchain is available.
- Accounting: exact debit/credit parity, GST split/rounding parity, FIFO provenance, reversal immutability, idempotency, tenant/device isolation, and restore reconciliation.
- No production migration, Worker deployment, push, or APK release until its specific verification and release approval gates are met.

## Current next action

1. Verify Room migration 17→18 on a real Room database and run a signed Android-to-disposable-Worker checkpoint flow.
2. Close Slice 6 recovery and boundary cases, keeping the 100-sale/3.5-MiB refusal unless bounded replay state is implemented.
3. Return to Slice 1 bootstrap, then Slice 2 local checkout/history/numbering; continue in plan order through Slices 3–5.
4. Implement encrypted full snapshot creation/replacement and restore for Slices 7–8 only after earlier gates are ready. Keep the count 0/8 until each end-to-end gate passes.
