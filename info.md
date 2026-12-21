# Local-First Work Handoff

Updated: 2026-12-21
Branch: `feat/p5-local-ledger-foundation` (Slice 6 checkpoint commit: `38341ccc`; latest release remains `v1.1.59`, commit `265a2810`)
Goal and acceptance plan: [`plan.md`](plan.md)
Historical engineering handoff (last updated 2026-12-16): [`docs/LOCAL_FIRST_NEXT_AI_HANDOFF.md`](docs/LOCAL_FIRST_NEXT_AI_HANDOFF.md)

## Current ownership

- **Slice 2 complete: 100% against planned automated acceptance gates.** Offline checkout, immutable balanced Room posting, history/reprint, same-device idempotency, cached Home report visibility, and Worker verifier/recovery are covered by Robolectric. The focused sale-domain/offline UI suite passed 58/58; 503 retry recovery passed 1/1; the Android-to-real-Worker route integration passed signed 16:00/midnight replay, prefix retention, mismatch quarantine, and read-only assertions. The print test uses the real framework `PrintManager` and a fake in-memory `IPrintManager` binder to verify request delegation and attributes. Physical print-spooler output and production hardware Keystore behavior are not simulated by Robolectric. Slice 2 was subsequently included in the signed v1.1.59 release.
- **Slice 6 complete: 100% against planned automated acceptance gates.** Device enrollment/assignment, Android manifest/signing policies, Worker tenant/device fencing, replay, checkpoint completeness, migration constraints, retry recovery, and read-only transaction behavior passed the Android cloud verification and focused Worker checks. Android-to-real-Worker integration previously passed against the actual Worker route. Physical hardware Keystore behavior and reboot-level WorkManager behavior were not tested here.
- **Overall: 3/8 end-to-end slices complete.** Progress: Slice 6 `[██████████] 100%`; overall `[███░░░░░░] 37.5%`. Slice 3 remains at its last denominator-tracked **63% implementation / 44% acceptance gates verified**. Earlier full-suite evidence remains: Android 608 passed, 0 failed/errors, 3 skipped; Worker 865/865. The latest full Worker run passed pretest 14/14 and main suite 864/865; `test/offline-sale-verification-http.test.js:338` returned 401 instead of 200. The focused five-suite Worker set passed **106/106**; after adding Worker-safe large customer/supplier paise cases, `party-ledger-http.test.js` passed **35/35**. The latest Android attempt failed before project configuration while extracting `native-platform.dll`; 0 tests ran. New Android parity vectors and Long-paise changes remain unverified.
- **Slice 3 parity follow-up (2026-12-21):** Added exact Android test vectors aligned to existing Worker fixtures for supplier bank advances, FIFO shrinkage and ITC-reason refusals, purchase debit-note intra-state/IGST/non-creditable and partial-rounding lines, commercial sales credit notes including round-off, GSTR-1 registered credit-note presentation, and the paged GST Transaction Register payload. Removed 32-bit paise narrowing from party transaction amount parsing/request serialization, party-ledger response parsing, and local-history formatting; request amounts are bounded to Worker safe integers. Added safe-integer boundary, serialization/rejection, response parsing, and Room regressions above `Int.MAX_VALUE`. Worker debit-note suite passed 6/6. Android verification remains blocked before test execution by Gradle native-platform initialization. CA questions are in `docs/CA_COMPLIANCE_QUESTIONS_SLICE3.md`; the uploaded `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md` identifies itself as an unsigned research draft, so its `[CA TO CONFIRM]` items remain gated. The denominator and percentage remain unchanged.
- **Other worktree status:** the Slice 4 stock-screen change and unrelated user changes remain outside this Slice 6 checkpoint.
- **Latest verification update (2026-12-21):** GitHub run `50873902636` passed the Android unit suite (**620 tests, 0 failures/errors, 3 skipped**) and signed `assembleRelease` artifact validation/upload; no release/OTA was published. Worker `npm run test:unit` passed **866/866**. Android lint run `50876013627` was cancelled at its 45-minute timeout while `:app:lintDebug` remained active; lint is not verified. These results supersede the older local Gradle initialization failure above. Slice 3 remains at 63% implementation / 44% verified pending gate-by-gate reconciliation; CA GRN/ITC policy remains unsigned.

## Latest stable release

- Hisab **1.1.59** is published to the OTA endpoint and GitHub Releases from tag `v1.1.59` at commit `265a2810`. The OTA publisher confirmed `latest_version_code=2001059`.
- The tagged release workflow (run `50524436448`) passed Android tests, signed release APK build, package/signature verification, OTA publication, and GitHub Release upload. APK SHA-256: `35cb96476a1f591adb0831aaa29ecc8d48782b0096060b8844ce41d9ddd5beaf`.
- [GitHub release and APK](https://github.com/saikatx21/hisab/releases/tag/v1.1.59).

## All eight slices

| Slice | Scope | Status | Being worked on now? |
|---|---|---|---|
| 1 | Company bootstrap, Room schema/cache, initial company data and opening state | **100% implementation; complete** — Room 18→19 GST-rate migration, invoice-date lookup, Worker rate parity, and bootstrap integration verified | No — complete |
| 2 | Sale checkout, local ledger posting, collision-safe numbering, bill and history | **100% of planned automated acceptance gates; complete** — offline checkout, Room posting, bill/history, print API delegation, and Worker verification/recovery verified | No — complete |
| 3 | Remaining Phase 1/2 transactions through the local ledger | **63% implementation / 44% acceptance verified; partial** — local receipt FIFO/allocation is tested; Worker service receipts are payload-bound and fenced, and the Worker unit suite is green | Yes — active |
| 4 | Local-first reports, registers and catalog reads | **20% implementation; partial** — Room-first stock/catalog reads exist; most reports/registers remain server-backed or unverified | No |
| 5 | Durable twice-daily 16:00 and 00:00 IST scheduling | **65% implementation; partial** — durable checkpoint scheduling exists; device-level recovery remains unverified | No; shares files with Slice 6 |
| 6 | Worker replay, whole-day completeness, device fence and verification status | **100% of planned automated acceptance gates; complete** — Android cloud tests/build passed at `38341ccc`; Worker verifier and device/migration tests passed; signed 16:00/midnight replay, retry recovery, mismatch handling and transaction immutability verified | No — complete |
| 7 | Match-gated encrypted full-company `.vyb` backup, latest archive replacement | **0% — not implemented**; depends on verified complete snapshot and key/storage design | No |
| 8 | App-controlled restore, validation, device roles and staged local-primary rollout | **0% — not implemented**; depends on archive and device identity/fence | No |

Do not count a slice complete until its `plan.md` acceptance gate passes end to end. In particular, archive creation must not proceed from a partial day or a verifier result without device/completeness controls.

### Slice 6 design findings

- Existing Worker auth sessions bind user and company but do not identify a posting device. Add an admin-managed, company-scoped registry keyed by a digest of the device's public signing key; enforce at most one active writer per company in D1.
- Generate the signing key in Android Keystore. Give locally posted transactions a monotonic per-device sequence in the same Room transaction as the voucher. Sign a canonical manifest with company/device, IST business date/cutoff, entry count, contiguous sequence range, and digest of the ordered entries.
- The Worker must check the authenticated company/user, active device and assigned role, signature, manifest digest, and sequence continuity before returning a complete-day match. If batching across requests is needed, retain only bounded FIFO replay state and a rolling digest; never retain raw transactions.
- A valid app signature attests the app key's submission; it cannot prove completeness if the device/app itself is compromised. Never create an archive from an incomplete or unverified manifest.
- Current implementation includes migrations `0086`–`0087`, company-scoped admin device assignment, Android Keystore P-256 signing, local sequence manifests/outbox scheduling, Worker replay and signed request verification. The admin enrollment/assignment UI and client call path are included in commit `38341ccc` and compile in the passing Android cloud run. End-to-end complete-day proof and retry recovery passed; hardware Keystore and reboot-level scheduling remain outside this automated acceptance run.

### Percentage basis

The 20% / 65% / 75% values for Slices 4–6 are implementation estimates recorded on 2026-12-19 after searching the existing notes; no earlier explicit percentages were found. They measure implemented scope, not end-to-end completion. The acceptance gates remain the source of truth.

### Slice 3 journal checkpoint (2026-12-20)

- The Android journal form reads the company-scoped Room chart, validates Worker-compatible manual-journal rules, and posts balanced immutable entries locally with the approved primary-writer fence, actor identity, idempotency, and cached FY numbering/lock state. Room 19→20 adds actor and cached-lock fields; Worker `GET /offline/journal-counter` supplies the scoped sequence and the new primary-writer fence prevents legacy Worker posting after assignment.
- Verification passed: Android focused journal tests **6/6** (Room posting/idempotency, number allocation, policy vectors, and offline Robolectric history); `android/test/room-migration-v19-v20.test.mjs` **1/1**; `node --check worker/src/index.js`; `worker/test/journal-entries-http.test.js` **6/6**.
- **Slice 3: 15% implementation; 12% of slice acceptance gates verified.** Journal is the first verified family. Purchases, purchase/sales returns, receipts/payments, expenses/other income, stock adjustments, GST reports, and offline history/parity remain. Overall end-to-end progress remains **3/8 (37.5%)**.
- Local Windows Gradle 8.13 with JDK 17 and the configured `-PbuildOut` path is the verified Android test route. No push, database migration application, or release was performed.

### Slice 3 Other Income checkpoint (2026-12-20)

- Approved primary writers now record cash, bank, and cheque Other Income locally. Source snapshots retain date, amount, category/item names, actor, and cheque date/bank/last four; the full cheque number is encrypted with the existing Android Keystore cipher. The source record and balanced `Dr Cash/Bank/Cheques In Hand · Cr 4200 Other Income` voucher commit atomically and reject changed-content retries.
- The Other Income register merges company-scoped local history with the Worker page and supports date-range paging. Worker legacy posting and the D1 insert path are fenced after a primary writer has ever been assigned.
- Verification passed: focused Android tests **4/4** (Robolectric form/register, Room source/idempotency, and policy vectors); Room 20→21 migration test **1/1**; Worker `expenses-http` **14/14**; Worker syntax check.
- **Slice 3: 20% implementation; 20% of slice acceptance gates verified.** Remaining: purchases, returns, party receipts/payments, expenses, stock adjustments, GST report parity/history, and their offline cases. Migration 0092 is not applied to a live D1 database; no push or release was performed.

### Slice 3 Expense checkpoint (2026-12-20)

- Approved primary writers now record expenses locally. Room stores the category ID/account/name, amount, mode, date, narration, optional item snapshot, actor, and encrypted cheque metadata. The source and immutable balanced `Dr expense category · Cr Cash/Bank/Cheques In Hand` voucher commit together; identical retries are idempotent and changed-content retries conflict.
- Expense transaction history merges local company-scoped records with the existing Worker list and falls back to local rows offline. Legacy Worker expense POST and direct D1 inserts are fenced after primary-writer assignment.
- Verification passed: focused Android tests **3/3** (Expense policy vectors and Room source/posting/idempotency); Room 21→22 migration test **1/1**; Worker `expenses-http` **15/15**; Worker syntax check; Graphify code-only refresh and clustering. The initial Android runs found and corrected two test fixture expectations before the passing run.
- **Slice 3: 25% implementation; 28% of slice acceptance gates verified.** Purchases, returns, party receipts/payments, stock adjustments, GST report parity/history, and wider offline cases remain. Room migration 21→22 and Worker migration 0093 are unapplied; no push or release was performed.

### Slice 3 supplier on-account checkpoint (2026-12-20)

- Approved primary writers can post supplier advances offline through the balanced ledger: Dr 1120 Supplier Advances / Cr Cash, Bank, UPI, card settlement, or 2040 Cheques Issued. The supplier must exist in the scoped Room party cache and the required chart accounts must be present. Room v23 stores immutable company-scoped source history; cheque numbers are encrypted, identical retries are idempotent, and changed-content retries conflict.
- `PartiesFragment` provides local on-account payment and advance history. Invoice allocation, settlement discounts, and TDS are excluded. The legacy Worker payment route and D1 insert path are fenced after primary-writer assignment; customer receipts remain available.
- Verification passed: Android focused policy/Room tests **10/10**; Room 22→23 migration test **1/1**; Worker `party-ledger-http.test.js` **30/30**; Worker syntax check. The first Android run caught an incorrect last-four test expectation; the corrected run passed. No live D1 migration, push, or release was performed.
- **Slice 3: 30% implementation; 33% of slice acceptance gates verified.** GRN/purchases, returns, customer receipts, stock adjustments, GST report parity/history, and wider offline flows remain. GRN receipt-time cost and later invoice variance treatment still need CA confirmation.

### Slice 3 local stock-out adjustment checkpoint (2026-12-20)

- Approved primary writers now have a local path for `recount_down` and `shrinkage`. A company-scoped Room retry source is persisted before posting; FIFO lots, cached quantity, and the balanced immutable voucher (Dr 5100 Goods Written Off / Cr 1200 Stock) commit atomically. Item details expose company-scoped local posted and pending history. Damage, theft, free sample, and expiry remain excluded for their separate ITC-reversal workflow.
- Worker legacy stock-adjustment POST and direct D1 insert fences are in migration 0096. Verification passed: Room 24→25 SQLite migration test **1/1**, stock-adjustment Worker HTTP suite **14/14**, Worker syntax check, and full Worker unit suite **851/851**. Android Robolectric tests were added but could not run locally because WSL Build Tools 35.0.0 lacks Linux `aapt`; the configured GitHub Actions runner can run them after the exact worktree is pushed.
- Kilo's focused Android compile exposed two unresolved `appContext` references in `StockFragment.showAdjustDialog`; the method now obtains its own application context. Android compilation has not been rerun. Follow-up Worker party-ledger + stock-adjustment suites passed **46/46**, syntax check passed, and Room 24→25 migration test passed **1/1**.
- Local inbound `found`/`recount_up` and `production_in` remain disabled for primary writers. Receipt-time unit-cost source, zero-cost treatment, and production/WIP contra-account treatment need a CA decision; no accounting policy was guessed. Room 24→25 and Worker 0096 migrations are unapplied; no push or release has occurred.
- **Slice 3: 35% implementation; 34% of acceptance gates verified.** Android local posting/history remains unverified until Robolectric runs on the cloud runner.

### Slice 3 local customer on-account receipt checkpoint (2026-12-20)

- Approved primary writers now have a local customer receipt path: Dr the selected settlement account / Cr 2010 Customer Advances, Payment-In numbering, company-scoped history, and same-reference idempotency. Local receipts remain on-account only; allocation/discount controls are disabled/rejected, and the submit path bypasses invoice lookup and FIFO allocation so offline posting does not depend on document fetch.
- Kilo added focused Robolectric repository coverage and a policy test for skipping allocation-document lookup. `git diff --check` passed, but Android tests were not run: the cloud runner checks out remote commits and cannot see the dirty worktree without a push. The earlier local Gradle attempt stopped at two `StockFragment` `appContext` compiler errors; `showAdjustDialog` now defines its own application context, but Android compilation has not been rerun.
- Worker syntax plus party-ledger and stock-adjustment HTTP suites passed **46/46**; Room 24→25 migration test passed **1/1**. The Room 23→24 receipt migration contract test currently fails because expected generated `24.json` is absent; Kilo is correcting the test without hand-editing generated schema JSON. Receipt Android acceptance gates remain unverified. GST treatment for taxable service advances remains an open CA question. Sources: [CBIC CGST Act §13](https://cbic-gst.gov.in/pdf/CGST-Act-Updated-01082021.pdf#page=33), [CBIC Notification 66/2017-Central Tax](https://cbic-gst.gov.in/hindi/pdf/central-tax/notfctn-66-central-tax-english.pdf).
- **Slice 3: 40% implementation; 34% acceptance gates verified.** Overall end-to-end completion remains **3/8 (37.5%)**.

### Slice 3 purchase / GRN design hold (2026-12-20)

- The functional spec §3.4 requires stock receipt at a GRN before purchase-invoice approval, but there is no GRN route or local model. The existing Worker `recordPurchase` creates FIFO lots during invoice posting, so copying it locally would preserve a spec conflict.
- The user supplied CA confirmation to credit existing account **2000 Sundry Creditors** at GRN. Receipt-time FIFO cost and the treatment of later supplier-invoice price differences are still unconfirmed; purchase/GRN posting remains blocked until those are resolved. CGST Act §16 requires both a qualifying tax document and receipt of goods for input tax credit; the GRN alone will not post Input GST. [CBIC CGST Act §16](https://cbic-gst.gov.in/pdf/CGST-Act-Updated-01082021.pdf#page=39).
- Kilo Code independently reviewed the GRN route and agreed a separate GRN step is needed before purchase invoices, with cost/variance policy still open. Slice 3 percentage is unchanged at **25% implementation / 28% acceptance gates**; no GRN implementation or migration was made.

### Slice 3 local credit-note source checkpoint (2026-12-20)

- Added Room v26 company-scoped, immutable credit-note source snapshots linked by composite company/sale identity to the original local sale. The schema has a per-company unique document number, company/original-sale/date lookup index, and SQL update/delete fences. Kilo added the Worker credit-note route and direct-D1 insert fence in additive migration 0097; it remains unapplied.
- The Room 23→24, 24→25, and 25→26 SQLite migration contract tests passed **3/3**, including unique numbering, tenant-linked sale identity, and source immutability. Node syntax checks and `git diff --check` passed. Windows Android tests now run locally with JDK 17, Android SDK, Gradle 8.13 and external build output; the latest full run had one stale menu expectation failure. No live migration, release, or push.
- Added the pure local FIFO return planner and test vectors for reverse sale-allocation order, staged partial returns, rounded proportional cost, final-remainder conservation, and over-return rejection. Kotlin tests remain unrun pending cloud verification; this implementation does not yet restore lots or post a credit-note voucher.
- Added a separate Worker-parity amount policy for repeated return portions and cumulative/final invoice rounding. `portion` uses half-up integer paise division but consumes the exact remaining amount on a full remaining-quantity return; `total` mirrors the Worker's cumulative rounding and final-return remainder. Kotlin tests cover 333+334+333 paise conservation and a rounded non-final plus final credit-note split; Android execution remains pending.
- Kilo's read-only schema audit found no Room v26 defect; it noted the v25→26 test could assert affinities, FK actions, and index details more deeply. Those checks are now covered, and Room 23→24 through 25→26 migration tests pass **3/3**. The credit-note voucher, FIFO-return, and return-amount policies have test cases, but Android repository posting, integrated quantity/stock guards, numbering, UI, and history remain incomplete.
- The admin-only offline invoice-counter response now includes the configured credit-note series and company/FY next number. `worker/test/offline-invoice-counter.test.js` passed **5/5**, including custom series, fiscal-year reset, and cross-company isolation. Android parses and seeds this counter into the local voucher counter table; Android tests remain unverified. **Slice 3 implementation: 44%; acceptance gates verified: 35%.** Overall end-to-end remains **3/8 (37.5%)**.

### Slice 3 local credit-note atomic posting checkpoint (2026-12-20)

- Added `LocalCreditNotePostingRepository`: it reads only a company-scoped saved sale already posted to the local ledger, validates line totals against the source document and checks business date against FY, calculates current returnable quantity/tax/rounding from immutable snapshots, restores the original FIFO lot and cached item quantity, allocates the company/FY credit-note number, and stores the immutable source plus balanced voucher inside one Room transaction. The source identity includes actor ID; same-reference exact retries return the existing note and changed payloads conflict.
- Added repository Robolectric vectors for a real other-company sale reference, wrong FY, and a locked FY. They assert tenant-hidden lookup and all-or-nothing rollback of stock, voucher, source and counter. The latest full Android run executed these tests successfully; one unrelated menu-availability assertion failed.
- Kilo added Worker-parity policy boundary vectors for shuffled allocation order, safe-integer full take, zero-cost large quantity, unsafe partial arithmetic, invalid prior allocations, portion rounding/range limits, and cumulative/final rounding. Kilo's allowed `git diff --check` ran, but both test files are untracked so Git did not inspect their contents; no Gradle test ran.
- Approved primary writers now use an offline local credit-note UI/history backed by the Room repository; other admins retain the Worker-backed flow. Submit rechecks the approved writer, the form uses fixed milli quantities and cash/party-credit modes, and the configured local CN series plus FY start are persisted from the trusted offline invoice-counter response. Robolectric coverage now includes rollback when a tentative FIFO restore cannot be reflected in the catalog. Focused Android menu/credit-note/receipt tests passed **12/12**. The full suite's latest rerun stopped before tests because only **0.73 GB** was free. The repository flow still blocks tax-adjusted credit notes (Worker compliance evidence is not locally modeled) and cheque refunds (no encrypted cheque metadata field exists on the credit-note source). Relevant Worker suite previously passed **853/853**; the new voucher-reference migration needs a fresh full run. **Slice 3: 58% implementation / 37% acceptance gates verified.** No live D1 migration, push, or release occurred.
- Kilo added customer receipt Robolectric cases for idempotency, same-reference cross-company isolation, and locked-FY atomic rejection. Review found the production receipt writer was missing a cached financial-year lock check; it now rejects a locked counter before any number allocation or ledger write. These tests passed in the focused **12/12** Android run; Slice 3 remains **58% implementation / 37% acceptance gates verified** pending the full-suite rerun and remaining flows.
- Re-run verification: Worker pretests **13/13**, Worker unit suite **853/853**, Kotlin source and Kilo test whitespace scan, XML parse, and Worker syntax check passed. Found Windows JDK 17 and Android SDK after an earlier failed `JAVA_HOME` probe; the latest full run completed 589 tests with one menu-policy assertion failure, and a targeted Android rerun is in progress. No full green Android result is claimed yet.

## Graphify

Graphify is the codebase relationship map. Use it to find connected files, callers, dependencies and tests before editing across modules. It can speed up tracing a flow and show where a change may have impact. Refresh the root graph after code edits as the user requested; it is under `graphify-out/`.

Graphify CLI is available at `C:\Users\swastika\.local\bin\graphify.exe`. The current root report was refreshed on 2026-12-20 and contains 5,722 nodes, 15,952 edges, and 289 communities; the HTML shows the aggregated community view because the graph exceeds 5,000 nodes. The incremental run refreshed 104 code files and used no LLM tokens. SQL extraction remains unavailable because `tree_sitter_sql` is missing; the current report marks 153 files unclassified, mostly XML and archives.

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
