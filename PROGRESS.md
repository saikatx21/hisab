## Opening balance and cash/bank adjustment follow-up (2026-12-28)

- Party opening balances stay create-only by user's choice. The Android Add Party form now accepts an optional amount and as-on date; the Worker derives customer debit / supplier credit and posts the existing balanced opening voucher. Later changes remain journal corrections.
- Found why Adjust Bank was invisible: `showTransactions` added the button before `loadTransactions`, which immediately cleared that dialog content. Active bank accounts now expose an explicit “Adjust bank balance” action on the account list, through the existing ledger-backed, idempotent Worker flow. Cash count adjustment remains on the same screen.
- Cash opening balances can now be recorded once per company; bank opening balances once per bank account. Worker posting and source persistence are atomic, use Dr Cash/Bank and Cr Opening Balance Equity, enforce one-time/idempotent behavior, and appear in cash/bank books. Worker verification: banking/report tests **24/24**, full `npm run test:unit` **928/928**, syntax checks passed. Android hosted verification is pending. Migration `0111_cash_bank_opening_balances.sql` is not applied to production yet.

## Sundry creditor journal party selection (2026-12-28)

- Manual journal lines now show a supplier selector when Sundry Creditors is chosen and a customer selector for Sundry Debtors. Posting validates party type and persists the party ID on the immutable Room ledger line; migration 38→39 adds nullable attribution for existing journal history.
- Added policy, journal UI, posting/persistence, and SQLite migration regression coverage. `node --test android/test/room-migration-v38-v39.test.mjs` passed. The first hosted Android run caught two fixture issues; both were fixed. Hosted run [52334084527](https://github.com/saikatx21/hisab/actions/runs/52334084527) passed Android unit/Robolectric tests, signed APK assembly and validation on `ef0c79fb`.
- Stable release/OTA run [52335432226](https://github.com/saikatx21/hisab/actions/runs/52335432226) passed and published v1.1.92. APK size: **5,877,143 bytes**; SHA-256 `2E35F813E7F83B2C604C9DCC8E3E2B679A8CC59162A536B852EAF9635149A190`.

## Local journal party balance and Home visibility follow-up (2026-12-28)

- Local manual journal control-account movements now add to the party balance shown on Home and Party Details; locally posted journals also appear in Home's transaction feed. Room reads stay company-scoped and use exact integer-paise arithmetic. Added balance policy and Home feed regressions. Android CI and release validation are pending.

## Home party balances and journal bootstrap gate (2026-12-28)

- Home balance reports intentionally omit parties with zero outstanding. When both customer and supplier reports are valid, the app now treats omitted known parties as settled; missing or malformed reports still show unavailable. Added policy coverage for zero, non-zero, and unavailable results.
- Manual journals no longer depend on the unrelated full offline bootstrap. The existing approved-primary-writer, local chart, company settings, and FY journal-counter checks remain. Added a Robolectric assertion for this gate.
- Local Android verification is unavailable in this checkout because Java and the Gradle wrapper are missing. Hosted Android verification [52323814730](https://github.com/saikatx21/hisab/actions/runs/52323814730) passed Android tests, signed release assembly, and APK validation for the fixes. Stable v1.1.91 candidate [52325397615](https://github.com/saikatx21/hisab/actions/runs/52325397615) and release/OTA workflow [52326797169](https://github.com/saikatx21/hisab/actions/runs/52326797169) passed. Published APK: **5,872,667 bytes**, SHA-256 `8645B5966FE0E72FCC580BF438C0ACDAED37F818D6B88EBD7297152C20CDFF8F`.

## Party balances, ledger labels, dark reports and journal controls (2026-12-28)

- Returning from Party Details now reuses that party's server-computed ledger balance in the company/session-scoped Home list when a complete balance report is unavailable. Complete fresh balance reports still take precedence. Added policy and Home Robolectric coverage.
- Accounting codes are hidden from journal pickers, account report rows, Day Book ledger rows, and the Capital Employed breakdown. They remain internal identifiers for posting and search. Report labels, values and validation text now use Material theme colors in dark mode; added night-mode Robolectric coverage.
- Per user approval, manual journals can select and post system control ledgers. Android and Worker still reject account groups and unknown or cross-company accounts; the ledger posting path, balancing validation, audit and FY locks remain in force. Worker journal test first reproduced the previous 400 rejection, then passed after the guard was removed.
- Verification: `node --test worker/test/journal-entries-http.test.js` **8/8**; `cd worker && npm run test:unit` **928/928**; Worker `node --check` passed; `git diff --check` passed. Hosted Android verification [52315399940](https://github.com/saikatx21/hisab/actions/runs/52315399940) passed Android unit/Robolectric tests. Stable v1.1.90 signed candidate [52316790151](https://github.com/saikatx21/hisab/actions/runs/52316790151) passed tests, APK signing and validation. Final release workflow [52320521084](https://github.com/saikatx21/hisab/actions/runs/52320521084) passed and published the v1.1.90 OTA/GitHub release. APK: **5,872,507 bytes**, SHA-256 `F56359734114897E85A6F16CD8EC7FA250FC187F0DB842E26309175A679906BA`. Worker `pos-api` was deployed after dry-run using `npm run deploy`; Wrangler version `b53eafa9-95d7-45ae-8621-1bfd3f11800a` is live. No D1 migration was needed.

## Android release fixture corrections (2026-12-28)

- CI v1.1.88 report artifacts identified two failing Robolectric fixtures. The Dashboard fixture posted a 300,000-paise inventory balance without its matching company stock item/FIFO lot, so the local stock integrity check rejected the entire local Dashboard render. Added a matching scoped item and FIFO lot; product code and ledger calculations are unchanged.
- The Home fixture wrote party-balance snapshots before posting a local receipt; the ledger transaction correctly invalidated stale report snapshots. The fixture now writes its simulated fresh server snapshots after posting, matching the case the regression covers.
- CI v1.1.88 compiled successfully; its only test failures were those two fixture assertions. Stable release v1.1.89 workflow [52306136072](https://github.com/saikatx21/hisab/actions/runs/52306136072) passed Android unit/Robolectric tests, signed release assembly, APK validation, OTA publication, and GitHub Release upload. Downloaded APK is 5,873,047 bytes; SHA-256 `C228E8D8E0B881388BF5E747CBAA143C95CFE19A7D4D0F2B66FD431333A760B2`.

## Party balance snapshot regression (2026-12-28)

- Home’s local-voucher overlay incorrectly cleared a valid cached server party-balance snapshot and marked every party balance unavailable. It now keeps the cached snapshot while merging locally posted activity into the transaction feed. Added Robolectric coverage for cached balances coexisting with local party vouchers.
- Android unit tests cannot run locally because this checkout has no Gradle wrapper or system Gradle. The signed release workflow runs tests before APK validation and OTA publishing.

## Dashboard Capital Employed and journal chart UI (2026-12-28)

- Dashboard now derives Capital Employed as total balance-sheet assets minus total liabilities, per the user's selected basis. Its themed account breakdown lists each asset and liability ledger, including debtors and inventory; it is read-only and does not create or alter journal entries.
- The journal picker refreshes the full chart from Worker when online, falls back to the company-scoped offline ledger cache, shows group/ledger/system labels, opens groups instead of auto-selecting children, and keeps manual-post controls visible with their restriction explained. The search and account-group creation fields use outlined Material controls.
- Journal save now reads narration directly from its Material field, shows a field-specific required message, and reports date/line balancing errors separately. Added a Robolectric flow that enters narration and balanced amounts and checks it reaches posting preconditions. The party-balance regression now waits for the asynchronous cached-balance render before asserting it.
- Added `DashboardCapitalEmployedPolicyTest` coverage for the asset/liability calculation, debtor and inventory inclusion, and invalid payload handling. Signed release v1.1.84 workflow #71 first failed on Maven Central HTTP 429; retries exposed and fixed the picker callback compile error (#72) and test-source compile errors (#73). v1.1.87 compiled but two Robolectric assertions failed (Dashboard local screen and Home cached balances). The release workflow now uploads Android test reports on failure for diagnosis. Local Java, Android SDK and Gradle are unavailable; no replacement APK has been produced yet.

## Android responsiveness checkpoint (2026-12-28)

- Home was rebuilding its four quick-link cards during every content render, including each search keystroke and each cached/fresh data update. It now rebuilds them only on initial display and Home tab changes.
- Home report validation, transaction JSON parsing, invoice-balance parsing, and cached party-balance parsing now run on `Dispatchers.Default`, keeping that work off the UI thread. No ledger, tax, rounding, encryption, or posting behavior changed.
- Static review found sale tax calculations use integer paise and posting runs on `Dispatchers.IO`; item image decode/compression also runs on `Dispatchers.IO`. Encryption is limited to credential restore or transaction posting. No Android device or local Gradle executable is available here, so runtime frame timing and local Android tests remain unavailable; the tagged hosted Android workflow is the verification gate.

## Release checkpoint — chart accounts, party codes, geofencing (2026-12-28)

- Reviewed and applied pending remote D1 migrations 0080–0110 to `pos`; Wrangler reported no pending migrations afterward. The deployed Worker `pos-api` is version `99238b50-0c6b-4dd6-96f3-89af1d3c8ff0`.
- The v1.1.81 Android base already includes journal chart-account creation and sales-role geofence setup. This release keeps those flows and updates party creation to generate hidden internal codes, with a regression test for customer/supplier code format.
- Native Android build and tests still need the hosted signed release workflow; local Gradle is unavailable.

## Current resume card — Phase 5 local-first migration (2026-12-27)

### Android release candidate 1.1.95 (2026-12-29)

- Prepared a release candidate from the committed `feat/p7-party-geofence-and-code-privacy` source, which contains the 1.1.94 build. Global Search party rows now show the party type instead of the internal party code in both success and partial-load states. `android/version.json` advances to 1.1.95, and `codemagic.yaml` includes the candidate branch trigger so CI can build its APK.
- Android build and Robolectric checks remain unverified because this checkout has no Gradle executable or wrapper. A version-tag build is still required for OTA publishing; no push, tag, or publication has run.

### Cash/bank adjustment and unit setup slice (2026-12-28)

- Added Worker cash-count and bank-reconciliation adjustment posting paths with immutable source rows, idempotency, audit entries, balanced vouchers, and bank-register movement. Cash count uses the company ledger `Cash Short & Excess` under `Indirect Expenses` (created if missing); bank reconciliation enforces Bank Charges, Interest Income, or a Suspense child ledger. Timing differences and incorrect-book-entry corrections remain no-post cases.
- Added cash-to-bank / bank-to-cash UI through the existing Worker transaction route and bank adjustment/cash count dialogs in the themed Bank Accounts screen. Added the company unit-library endpoint, D1 product unit fields, Room v35→v36 fields, and item-create controls for primary and secondary labels with exact milli-primary conversion factors.
- Sale item selection now offers primary or configured secondary units; the exact converted primary quantity drives the existing sale total, FIFO, and stock posting. Local GRN receipt accepts either configured unit and converts to the cached PO/product primary unit before the existing exact cost/stock/ledger post. Non-exact or overflowing conversions are rejected without rounding. Sale entry remains whole-primary-unit based; a secondary count is accepted only when it converts to an exact whole primary quantity.
- Room `37→38` adds a company-scoped durable outbox for cash counts, bank adjustments, and cash/bank transfers; the themed bank/cash dialogs persist the operation before sending, and `SyncWorker` retries exact idempotent requests after network loss. Migration contract tests passed **21/21** (`node --test android/test/room-migration-v*.test.mjs`).
- `0110_bank_reconciliation_adjustments.sql`, `0109_company_unit_library.sql`, and `0108_party_geofence_auth_users.sql` are unapplied. Worker full unit tests now pass **928/928**, Worker pretests pass, and Room migration contracts pass **21/21**. The first full Worker run exposed two stale fixtures; those fixtures now apply the relevant additive migrations and the rerun is clean.
- Native Android compilation and Robolectric remain unverified because this checkout has no `android/gradlew` wrapper or system Gradle executable. The hosted signed release workflow is required to verify and produce the release APK. No D1 migrations have been deployed.

### Geofence local Room fallback (2026-12-28)

- Party pin saves now update the existing company-scoped Room party row and a durable sync outbox in one transaction. `SyncWorker` retries queued pins on connected networks and marks a row synced only after a successful Worker response for the exact queued pin. Nearby registration reads the local cache, and party refreshes preserve device-local pins.
- Room migration 34→35 adds the scoped outbox; no party cache columns were changed. The Worker sales role permissions and session identity check are corrected; approved migration 0108 maps Worker attribution to `auth_users` while retaining legacy actor IDs.
- `npm run test:unit` passed **928/928** after repairing the focused party-ledger fixture for empty GRN-match reads. Worker geofence/auth tests passed **14/14**; Room migration contracts passed **19/19**. The new Room DAO Robolectric test and Android compilation remain unrun because local Gradle is prohibited; no remote migration or deployment has run.

### Slice 3 purchase-order snapshot ingestion (2026-12-27)

- Connected Android's periodic company cache refresh to the existing paginated Worker purchase-order transaction and line reports. It validates the complete purchase snapshot, exact integer milli/paise fields, unique line identities, and header/line references before atomically replacing the Room v32 cache. The refresh fails closed instead of replacing the source once any local GRN exists, preserving historical PO evidence.
- Extended `ReportRefreshWorkerBootstrapTest` to assert the imported company-scoped supplier order and exact line quantity/price. Android/Robolectric was not run because this checkout prohibits local Gradle; exact-worktree CI is required. The Room migration contract suite passed **16/16**, and Worker order report tests passed **5/5**.
- Android GRN posting now supports the safe approved-PO source only: same supplier/open PO, matching stocked item/unit, cumulative quantity no greater than the order, integer paise line costs, FIFO lot creation, stock increase, and a balanced Dr Inventory 1200 / Cr Sundry Creditors 2000 accrual in one Room transaction. Fiscal-year GRN numbering is allocated transactionally; retries compare immutable source and ledger content. Android exposes a local GRN register/receive screen for the approved primary writer. The sale FIFO path blocks pending-cost lots unless that exact lot has persisted owner-approved sale permission.
- Room v33 adds a durable GRN sync outbox and immutable local-to-Worker FIFO lot mapping. `SyncWorker` verifies GRNs before queued sales, and local sale verification translates receipt-lot IDs only after an exact Worker mapping is saved. Worker GRN responses now include idempotent per-line cost and lot identity evidence; mismatched source, price, or mapping fails closed and leaves sales blocked.
- Regression coverage was added for exact GRN ledger/stock/lot values, retry identity, over-receipt rollback, snapshot guards, sale cost-pending behavior, the v32→v33 outbox/mapping constraints, and Worker FIFO mapping response. Worker GRN/FIFO tests passed **47/47** and Room migration contracts passed **17/17**. Android Robolectric and Room/KSP compilation were not run because this checkout prohibits local Gradle; exact-worktree Android CI remains required. Graphify source index refreshed.
- Android's purchase-invoice chooser submits Worker-returned GRN line identities and requires a distinct owner plus reason when invoice taxable value exceeds PO provisional cost. It prepares an immutable pending invoice mirror before the Worker write, validates the Worker match/voucher response, and transactionally saves G2 match evidence, the balanced purchase voucher, and remaining FIFO inventory variance. A pending source can be reconstructed after process death and retried with the same idempotency reference; pending mirrors block local sales. Existing sales must sync before preparing an invoice. Worker GRN/G2/FIFO contracts pass **47/47**; Room migration contracts v17→v35 pass **19/19**. Android Robolectric/KSP/runtime verification remains unrun because local Gradle is prohibited.
- Purchase returns still use the online Worker debit-note path; a response-backed Android local return mirror is not implemented. Local GRNs also currently accept only the approved-PO source, not delivery-document or last-approved-invoice costs; the local UI does not provide owner-approved over-receipt or pending-cost source choices. Permanent GRN/invoice rejection recovery remains manual. These items and exact-worktree Android CI remain open; Slice 3 remains **2/9**.

### Tally journal groups and chart account creation (2026-12-27)

- Added the 28 Tally groups from `tally_total_groups_list.md` as parent group rows in additive Worker migration `0107_tally_chart_account_groups.sql`. The chart API returns group metadata, creation accepts only real groups as parents, and manual journal posting rejects group rows.
- Android account creation now lists primary and nested groups and consumes the account returned by the create request, so it does not depend on a second chart fetch. Only ledger rows are copied into the offline posting-account cache.
- `node --test test/journal-entries-http.test.js` passed **8/8**; `npm run test:unit -- --test-concurrency=1` passed pretests **14/14** and the unit suite **928/928**; `node --check src/index.js` and scoped `git diff --check` passed. Android compilation is unverified because this checkout has no `android/gradlew` wrapper or system Gradle executable. Migration 0107 has not been deployed.

### Android journal history build repair (2026-12-27)

- The project log ending in `9994` is signed-release run [#51](https://github.com/saikatx21/hisab/actions/runs/52007832995), tag `v1.1.62`, source `81323bb`. It ran 697 Android tests and failed only `LocalJournalHistoryRobolectricTest.journalHistoryOpensFromRoomWithoutWorkerConfiguration`, which timed out before the local journal-history dialog appeared. Android verification run [#376](https://github.com/saikatx21/hisab/actions/runs/52006461653) has the same failure with its underlying exception: the screen tried `GET /journal-accounts` before using cache; with no API base configured this built an invalid URL and threw.
- The entry screen now uses the company-scoped cached chart first and fetches from Worker only when no usable cached accounts exist. This matches the exact repair in remote commit `c035772`; Android verification run [#378](https://github.com/saikatx21/hisab/actions/runs/52006947052) passed. Local Gradle remains prohibited in this checkout, so no local Android command was run.
- Built stable version `1.1.62` from `c035772` with Android verification run [#379](https://github.com/saikatx21/hisab/actions/runs/52010704541). Android tests, signed release assembly, package/signature validation, and artifact upload passed. Downloaded the 5,711,995-byte APK to `apk/hisab-v1.1.62-release.apk`; its SHA-256 `288ecd675f9afae6db8303d821496ddab6993f06fc3c3ffd4a4a47ac3a7e1649` matches the CI checksum report. Artifact `hisab-379-signed-release` is available through 2027-01-09; this workflow did not publish a release or OTA update.

### Dedicated journal editor and chart creation follow-up (2026-12-27)

- Home Journal now launches `JournalEntryActivity`, a separate screen with ledger search, debit/credit rows, local history, and chart account creation. It retains the primary-writer, bootstrap, FY counter, balanced-posting and immutable local voucher path. The chart creation action fetches group rows when the offline cache contains only ledgers.
- `LocalJournalHistoryRobolectricTest` now targets the dedicated screen. `npm run test:unit -- --test-concurrency=1` passed 928/928 and `git diff --check` passed. Android compilation and this test require hosted CI because this worktree has no Gradle wrapper or installed Gradle. Remote chart creation still requires reviewed Worker migrations 0106/0107 and the corresponding Worker deployment; this environment has no Cloudflare credentials.

### Purchase entry and journal ledger search (2026-12-27)

- Purchase invoice state now defaults from the selected supplier's saved state code, while the user can still change it. Purchase save continues to use the existing admin-only Worker purchase route and ledger posting transaction.
- The full-screen journal window now uses app-themed Material buttons and a searchable ledger picker that filters by account name or code. Added a Robolectric regression for filtering and selecting an account. Tagged release v1.1.71 passed signed Android release workflow [#58](https://github.com/saikatx21/hisab/actions/runs/52113081333), including Android unit tests, signed APK assembly and APK validation; OTA and GitHub release publication completed. APK SHA-256: `781ff033c712ea4b45b1ad54f64d2b35d820ac7f0a6e7d5962a5300d1e6895d7`.

### Tally journal voucher presentation (2026-12-27)

- Corrected the journal editor to keep explicit debit rows above credit rows, display side-specific amount columns and aligned totals, and accept `DD-MMM-YYYY` dates while posting ISO dates. Local journal history opens a voucher view with the saved number, date, Dr/Cr ledger lines, totals, and narration. `LocalJournalHistoryRobolectricTest` covers the editor and saved voucher view.
- Android hosted verification [52093373836](https://github.com/saikatx21/hisab/actions/runs/52093373836) passed unit tests, signed APK assembly, API check, and APK validation. Tagged release [v1.1.66](https://github.com/saikatx21/hisab/releases/tag/v1.1.66) passed its separate test/build/sign checks and published to the OTA endpoint and GitHub Releases in [52094208416](https://github.com/saikatx21/hisab/actions/runs/52094208416). Worker posting and schema are unchanged.

### Tally journal groups and chart account creation (2026-12-27)

- Added the 28 Tally groups from `tally_total_groups_list.md` as parent group rows in additive Worker migration `0107_tally_chart_account_groups.sql`. The chart API returns group metadata, creation accepts only real groups as parents, and manual journal posting rejects group rows.
- Android account creation now lists primary and nested groups and consumes the account returned by the create request, so it does not depend on a second chart fetch. Only ledger rows are copied into the offline posting-account cache.
- Focused and full Worker checks passed: journal HTTP tests **8/8**, Worker unit suite **928/928**. Android hosted verification and remote migration application are pending.

### Journal and account sign-in polish (2026-12-27)

- Journal account lookup now includes protected chart heads for custom-account parent selection; manual posting rows still omit protected control accounts, and Worker posting validation still rejects them. Signup screens use the existing full-page sign-in frame. Pasted OTP text is digit-normalized and the stationary caret is hidden.
- Worker `npm run test:unit` passed **927/927**. Android verification run [#383](https://github.com/saikatx21/hisab/actions/runs/52073175971) on commit `1874b30d` passed Android unit tests, signed release assembly, APK package/signature validation, and artifact upload. Signed APK SHA-256: `86587c1d4f2c737aee37e78ff28505281cdde4d0eca76b95b01455f3ac8d4d99`. Artifact is version 1.1.62; no release or OTA was published.

### Party, sale-picker and bulk-import fixes (2026-12-27)

- Fixed the hosted Android compile failure in the party search field by calling `EditText.setSingleLine(true)` instead of assigning the unresolved `singleLine` property. This machine has neither a Gradle executable nor an Android Gradle wrapper, so hosted CI is the available verification path.
- Worker `PATCH /parties/:id` now treats a blank GSTIN as an explicit clear, matching the Android party editor. Regression: `node --test test/parties-http.test.js` passed 20/20.
- Android's Start Sale picker now downloads the role-scoped customer directory, overlays geofence pin metadata without replacing it with the geofence-only response, preserves non-customer cache rows, and offers name/code search. POS item photo tile uses a square measured image frame.
- Party and item import previews now show every row and issue. Party type conflicts and existing-item reconciliation errors are reported during preflight, before any corresponding update/posting. Targeted Worker checks passed 60/60 and JS syntax checks passed. Android unit/Robolectric and release APK checks remain pending exact-worktree hosted CI.
- Added an admin-only company chart child-account route. The selected existing head supplies the account nature; account-list and manual-journal posting checks scope custom accounts to the company. Android journal UI exposes account creation and refreshes the offline chart cache. Migration 0106 is additive, unapplied, and needs production review/deployment before this API is live. `journal-entries-http.test.js` covers tenant isolation and route creation.
- Stable signed APK has not been built. Exact-worktree Android unit/Robolectric and release signing checks remain pending hosted CI. No production migration was applied.

### Android CI failure repair (2026-12-27)

- [Run 51992027325](https://github.com/saikatx21/hisab/actions/runs/51992027325) on `ae52aa83` compiled and reported 11 failures in 696 tests, with 3 skipped. Corrected the offline dashboard prompts and duplicate currency symbol. Updated fixtures and assertions for balanced journal posting, the Room upgrade, stock limits and UI, payment ordering, credit-note rollback and the distinct sales and GST register presentations.
- [Run 51993785850](https://github.com/saikatx21/hisab/actions/runs/51993785850) reduced the failures to two. Fixed Home's missing expense narration and split mode display, then removed the obsolete dialog override forcing a local Stock In selection back to Stock Out. The existing stock validation, posted journal, FIFO and retry rules remain in force.
- Room migration checks passed 15/15. The WSL Node 22 Worker run exposed an undefined SQLite binding in the credit-note fixture. With its default tenant explicit, credit-note tests passed 20/20 on Node 22 and 26, and the local Worker suite passed 14 pretests plus 923/923.
- This branch now checks the offline debug APK without production credentials, plus lint, Room migrations, Worker unit tests, and the three separately configured loopback and in-memory Worker integrations. Signed builds remain available through an explicit stable version. Hosted verification is pending. No posting, tax or schema changes.

### Slice 3 Android purchase-order source storage (2026-12-27)

- Added Room 31→32 storage for company-scoped purchase-order headers and lines, the DAO read/write surface, and the migration registration. The cached line values preserve the approved purchase order's item, quantity, and unit price needed for local G1 GRN cost precedence. Existing GRN storage remains unchanged.
- The new SQLite migration contract passed test-first (failed before the migration existed, then passed). The full `node --test test/room-migration-v*.test.mjs` suite passed **16/16**, including tenant/FK, duplicate-line, invalid-quantity, and invalid-price cases. Historical Room version/chain assertions were refreshed to v32.
- This is a storage foundation only: no API cache ingestion, GRN posting, pending-cost sale fence, purchase UI/history, or local supplier return was added. Android Room/KSP compilation and generated schema 32 are pending exact-worktree CI; local Gradle remains prohibited. Slice 3 remains **2/9 (22%)**.

### Slice 3 local credit-note UI safety follow-up (2026-12-26)

- Tightened the local tax-adjusted credit-note UI to use the original sale's immutable recipient snapshot rather than caller-entered GSTIN/type. It now fails closed when the snapshot, configured cutoff, or saved `gstr9_filed_<FY>` record is unavailable, and derives the effective deadline from trusted settings. The confirmation identity is content-derived so an unchanged retry reuses the same client reference.
- Updated the local UI Robolectric fixture for the trusted filing-date path. No Room schema change was made. Android compilation/Robolectric remains unverified because local Gradle execution is prohibited in this checkout; exact-worktree Android CI is required.

### Slice 3 physical shrinkage fail-closed parity (2026-12-25)

- Android's local stock adjustment previously allowed `shrinkage` to post as an ordinary Dr Goods Written Off / Cr Stock voucher, while Worker rejects it because physical shrinkage may require Section 17(5)(h) ITC reversal. Restricted the Android stock-out selector and local posting policy to `recount_down` count corrections; physical shrinkage now fails before a durable retry row or stock/ledger write. The source-linked inventory-loss workflow remains incomplete and gated.
- Added local policy and Room repository regressions for shrinkage refusal with unchanged stock, FIFO lot, retry source and voucher; updated the generic Android reason contract and architecture/gate descriptions. Worker reference `node --test test/stock-adjustments-http.test.js` passed **18/18**. Android tests were not run under the no-local-Gradle constraint; exact-worktree CI is still required. This safety correction does not close the Stock Adjustments flow gate.

### Slice 3 shrinkage guard verification refresh (2026-12-26)

- Re-ran `node --test test/stock-adjustments-http.test.js`: **18/18 passed**, including physical-shrinkage refusal before writes and same-reference source conflict checks. `node --check src/index.js` passed. Scoped `git diff --check` passed for the stock-adjustment policy/repository tests, Worker route/tests, and this progress note (Git emitted line-ending warnings only).
- Established a fresh Worker baseline with `npm run test:unit -- --test-concurrency=1`: pretests **4/4** and **10/10**, unit suite **923/923** passed.
- Android compilation and Robolectric remain unverified because this checkout's resume instructions prohibit local Gradle; the physical shrinkage source-linked ITC flow is not implemented. Slice 3 remains **2/9 (22%)**; this check does not close the stock-adjustments gate.

### Slice 3 verification refresh (2026-12-25)

- Re-ran the full sequential Worker unit suite. The first run had one verifier assertion mismatch (401 actual vs 409 expected); the isolated verifier file passed **19/19**, and the immediate full rerun passed **923/923** with no failures.
- Re-ran Android SQLite migration contracts through the draft GRN v30→31 contract: **15/15** passed. These are SQL contract tests only and do not compile Room/Kotlin or execute Robolectric.
- Scoped `git diff --check` passed for the current credit-note, sale snapshot, MainActivity and MoreFragment paths. No Kotlin or Android Gradle tests were run.
- This refresh changes no Slice 3 acceptance status: `info.md` still records **2/9 full flow gates (22%)**. Seven flows remain partial/unimplemented, and Android acceptance for current local flows still needs exact-worktree CI. Explicit CA-uncertain cases remain gated.

### Slice 3 GRN priced-PO precedence guard (2026-12-24)

- A focused regression proved Worker `POST /grns` accepted an unlinked delivery-document price while an open PO for the same supplier and item still had receivable quantity. The route now rejects that omission; additive migration `0105_grn_unlinked_po_priority_guard.sql` rechecks it at insertion so a PO created between route validation and batch write cannot bypass the rule. `node --test test/grn-http.test.js` passed **7/7** and `node --check src/index.js` passed. No production migration was applied. Android still lacks a complete local PO snapshot and GRN posting remains held; Slice 3 stays **2/9 (22%)**.
- Follow-up regression found that omitting `party_id` and supplying a free-text supplier name could bypass the same PO precedence. The route and 0105 trigger now reject an unlinked receipt if any open PO for that item has remaining quantity while supplier identity is unverified; a party-linked receipt checks that party's POs. Route and write-boundary race regressions pass **9/9** in `test/grn-http.test.js`; the offline verifier's earlier full-suite 401/400 failure passed **19/19** in a focused rerun. Final sequential Worker checkpoint `npm run test:unit -- --test-concurrency=1` passed pretests **4/4**, **10/10** and unit tests **920/920**; `node --check src/index.js` and scoped `git diff --check` passed. Android GRN posting remains held.

### Slice 3 local GRN storage checkpoint (2026-12-24)

- Added draft additive Room 30→31 GRN header/line storage in `android/app/src/main/java/com/example/pos/data/Db.kt`, with company-scoped receipt identity, FIFO lot link, quantity/cost/source checks and immutable-row triggers. A draft delivery-document posting path was removed after review: without a complete local PO source it could incorrectly bypass the approved-PO-first cost rule. Posting, PO matching, invoice approval, sale fence, and purchase return remain open.
- `node --test test/room-migration-v30-v31.test.mjs` passed **1/1** and the Room migration contract suite passed **15/15** before the final SQL constraint tightening; the focused contract passed again **1/1** afterward. Android Room compilation and migration runtime remain unverified because local Gradle is prohibited. The purchase gate and Slice 3 count remain **2/9 (22%)**.

### Slice 3 inventory-loss ITC policy core (2026-12-24)

- Added standalone Android policy and focused tests for evidence-backed ordinary inventory loss: same-company invoice/line plus filed GSTR-3B and GSTR-2B or ITC-ledger evidence; per-component paise reversal, capped by remaining line ITC, with exact remainder on the last eligible quantity. Not-claimed/count-correction cases produce no reversal; unknown/disputed, legacy evidence gaps, unresolved variance, and normal wastage are held. No posting, Room, UI, or Worker integration was added.
- Kotlin tests were not run (local Gradle prohibited; no `kotlinc`/`kotlin` executable found). Scoped whitespace check passed. Exact-worktree Android CI must compile and run `LocalInventoryLossItcPolicyTest` before runtime verification; broader stock-loss posting remains unimplemented.

### Slice 3 credit-note tax evidence policy (2026-12-24)

- Extended standalone `LocalCreditNotePolicy` and test vectors from approved CA C1–C4: qualifying reasons require recipient-specific evidence, notes after the s.34 deadline fall back to commercial-only, post-supply discounts cannot be tax-adjusted before 2026-11-01, component-wise paise caps use the exact residue on the final quantity, and unknown/pending IMS remains commercial-only. This is policy-only; the offline repository still rejects tax-adjusted drafts and no posting/UI/history gate closed. Kotlin tests were not run (local Gradle prohibited; no Kotlin executable installed); exact-worktree Android CI remains required.

### Slice 3 Android GRN policy checkpoint (2026-12-24)

- Added `LocalGrnCostPolicy` and policy vectors for the approved G1 precedence (approved PO, owner-approved delivery document, owner-approved estimated prior invoice, owner-approved zero-value cost-pending), over-receipt PO authorization, sale blocking for pending cost, and integer milli/paise half-up rounding. Review found and fixed a parity edge: an over-receipted PO without explicit approval now fails before delivery-document, prior-invoice, or pending-cost fallback in both Worker and Kotlin policies. Worker focused GRN policy/route tests pass **21/21**; the Kotlin policy tests were added but not run. The policy is intentionally standalone: current Room has no local PO received-balance or prior approved purchase invoice source from which a receipt repository could prove those decisions offline.
- No GRN Room entities, migration, generated schema, atomic posting, sale fence, receipt UI/history, or purchase return path was added. Room is registered as v30 but the checked-in schema history is absent at 29/30; local Gradle/KSP is explicitly prohibited, so generated v31 schema and Android compile/runtime evidence cannot be produced here. Do not treat the policy vectors as an end-to-end GRN gate or change Slice 3's 2/9 count.
- Android policy tests were not run. Remaining work requires a reviewed additive v30→31 migration and generated schema through the project Android CI/tooling, plus local purchase-order/invoice inputs, an atomic GRN accrual/FIFO transaction and source-linked return model. Required cloud CI after integration: exact-worktree `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`, including `LocalGrnCostPolicyTest`, Room migration and GRN/return repository/UI regressions. Explicit `[CA TO CONFIRM]` / `[CA TO DECIDE]` policies remain gated.

### Slice 3 Worker G1/G2 progress (2026-12-24, latest)

- Began the next approved CA B1/B2 inventory write-off policy step. Worker now has a pure, unintegrated planner requiring matching purchase invoice/line, filed GSTR-3B and GSTR-2B or ITC-ledger reference, reviewer/date, company-matched FIFO source lines, per-component paise arithmetic, and a last-quantity exact-residue cap. `unknown`/`disputed`, missing evidence, and source/tenant mismatches return held. Worker policy tests pass **5/5**; the final full sequential suite passes **915/915**, with pretests **4/4** and **10/10**. Kilo added the parallel standalone Android policy and seven test methods; Kotlin tests remain unrun because local Gradle is prohibited and no Kotlin compiler is installed. Neither policy posts stock, ledger entries, or ITC, and neither closes a Slice 3 flow gate.

- The user explicitly approved implementing the CA decisions recorded in `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md`. Worker G1 receipt-time costing and G2 invoice variance now use those decisions: provisional cost source precedence, GST excluded at GRN, matched quantity in FIFO order, variance split between same-lot inventory and sold-quantity COGS, with owner approval/reason and a receiver/approver separation check for above-PO price.
- Added migration `0103_grn_invoice_matching.sql` with immutable cumulative match rows, purchase-line source link, same-lot carrying-value update, pending-cost completion, tenant/source constraints, and an atomic on-hand snapshot check. Worker invoice approval posts only the clearing/variance/GST/payable journal and preserves per-match cost layers for later FIFO sales. Stale match snapshots return 409; ordinary purchase writes remain compatible with databases before 0103.
- Verification: focused GRN/FIFO/ledger tests passed **76/76**; combined GRN + party purchase regression run passed **142/142**; `npm run test:unit -- --test-concurrency=1` passed **906/906**, with pretests **4/4** and **10/10**. `node --check src/index.js` passed. One earlier full-suite run failed because normal purchase tests exercised a pre-0103 fixture; the backward-compatible insert was fixed and the full suite then passed.
- Worker supplier debit notes now recognize GRN invoice lines as their stock source. Returns are limited to matched, unsold, not-yet-returned quantities and use the matching invoice FIFO cost segment even after an earlier sale; the stock update is guarded by the observed lot quantity/cost. Added regressions for invoice variance, prior sale, multiple partial invoices, partial return, exact retry, and over-return rejection. `node --test test/debit-note-http.test.js` passed **8/8**; the subsequent full sequential Worker suite passed **908/908**, pretests **4/4** and **10/10**; syntax and scoped whitespace checks passed.
- Added migration `0104_grn_po_receipt_guard.sql`: database triggers revalidate PO/item/supplier identity and cumulative received quantity at line insertion, closing the concurrent over-receipt race. Over-receipt has a separate approved flag and owner ID, requires `admin.all` plus a reason, and stores the approval identity; unrelated delivery/cost approvals cannot bypass the quantity guard. Tests cover owner approval, staff refusal, and a competing GRN consuming the PO balance between route validation and batch commit. `node --test test/grn-http.test.js` passed **5/5**; full sequential Worker suite passed **910/910**, pretests **4/4** and **10/10**; syntax and scoped whitespace checks passed.
- Slice 3 remains **2/9 (22%)**: Android Room/offline GRN and purchase UI/history, source-linked supplier returns/debit notes, and other incomplete end-to-end gates remain. Android/Gradle was not run locally. Open CA-marked questions in the source answer file remain gated.
- Next: finish the Android local GRN/purchase source, cost-pending fence, and offline history/return parity; audit the remaining policy and end-to-end gates in `info.md`. Worker GRN receipt, invoice variance, matched returns, and the PO over-receipt race guard now have targeted and full-suite evidence.

### Slice 3 approved GRN receipt implementation (2026-12-24)

- The user directed that `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md` is approved for implementation. G1/G2 are therefore actionable: approved PO line price first, then owner-approved delivery document, then owner-approved last supplier invoice as estimated, then owner-approved zero-value cost-pending; GST is excluded from GRN inventory cost. Explicit `[CA TO CONFIRM]` / `[CA TO DECIDE]` cases remain gated.
- Added Worker `POST /grns`, immutable company-scoped GRN/line storage in migration `0102_goods_receipt_notes.sql`, atomic FIFO lot linkage, cost-pending sale fencing, and Dr Stock 1200 / Cr Sundry Creditors 2000 accrual posting. Added exact HTTP coverage for purchase-order price sourcing, balanced posting, lot linkage, supplier-required PO matching, and idempotent retry. `node --test test/grn-http.test.js test/grn-cost-policy.test.js test/grn-migration.test.js test/fifo.test.js test/ledger.test.js` passed **68/68** after tightening the PO supplier check. Syntax checks and scoped `git diff --check` passed.
- Invoice approval matching/variance posting and local Room/offline UI/history are still incomplete; Worker `recordPurchase` still posts lots at invoice time. The first full sequential Worker run reached 897/898 with one unrelated offline-sale verifier 401/400 mismatch, but the specific verifier retry passed and the second full sequential run passed **898/898** (pretest gates also passed: party transfer 4/4 and route/migration 10/10). Android remains unverified because local Gradle is prohibited. Slice 3 remains **2/9 (22%)** until acceptance gates, including Android/offline parity, are complete.

### Slice 3 full Worker and migration verification refresh (2026-12-24)

- Re-ran `npm run test:unit` in `worker/`: pretests passed (party transfer **4/4**, route/migration **10/10**) and the Worker unit suite passed **875/875**. An initial full run had one 401/400 assertion mismatch in the offline-sale sequence-gap test; that test passed alone **19/19**, and the full rerun passed **875/875**.
- Re-ran `node --test test/room-migration-v*.test.mjs` in `android/`; all **14/14** SQLite migration contract tests passed through Room 29→30. These validate SQL contracts only; they do not compile Room or execute Android/Robolectric tests.
- This is current Worker/reference and SQLite migration evidence. It does not close any Slice 3 flow gate: Android acceptance remains unverified, purchase/return sources remain incomplete, and unresolved policy paths remain gated. Current count stays **2/9 (22%)**.

### Slice 4 party statement completeness finding and local item reports (2026-12-24)

- Party statement parity is not currently provable from Room. Worker `partyLedger` in `worker/src/index.js` combines party opening balance, all `party_transactions`, credit `party_invoices`, credit-mode credit notes joined to sales, and `party_transfers`, then chronologically calculates the natural-direction running balance. Android Room has company-scoped opening balance fields and local-owned receipt/payment/sale/credit-note rows, but no complete historical party transaction/invoice/transfer read source and no marker proving those sources are complete. Displaying a balance from these rows would omit possible Worker movements. No partial statement or balance was exposed; Home's existing unavailable state remains.
- Advanced an unblocked Slice 4 domain instead: Books now calculates Expense Items and Other Income Items/Categories from immutable same-company Room documents, stored amounts, saved item/category labels, inclusive date filters, and Unassigned grouping. A result with more than 500 groups fails closed instead of rendering an incomplete list as complete. No schema, migration, posting, numbering, or tax changes were made.
- Added a policy regression for inclusive bounds, other-company exclusion, Unassigned item grouping, category grouping, and totals. Exact Android tests were not run; local Gradle is prohibited. Worker party-ledger/report suites are reference evidence only and do not verify the Android Room path. Required Android CI: compile Room DAO queries and run `LocalLedgerRegisterPolicyTest`, report presentation/Books offline UI tests, then full `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` on the exact worktree. Party statements remain open pending local historical party transaction, invoice, transfer sources and explicit completeness proof.

### Slice 3 cheque credit-note account parity fix (2026-12-24)

- Static ledger audit found local credit-note cheque refunds credited account **1020 Cheques in Hand**, while Worker `issueSettlementAccount('cheque')` credits **2040 Cheques Issued** and records an issued instrument. Changed `LocalCreditNotePolicy` to 2040 and updated the exact policy and Room regression fixtures/assertions to require the issued-cheque liability account.
- Reference verification: `node --test worker/test/credit-note-http.test.js` passed **19/19**, including the Worker cheque-refund test that asserts the voucher credit to account 2040 and issued instrument direction. Android policy/Room tests were not run because local Gradle is prohibited and no cloud Android workflow tool is exposed in this session; this posting fix remains unverified on Android until those exact tests run.

### Slice 3 offline split customer receipt UI regression (2026-12-24)

- Added `PartiesFragmentLocalSplitCustomerReceiptRobolectricTest` for API-unconfigured offline cash+bank on-account receipt entry with invoice linking explicitly disabled. It seeds the live Asia/Kolkata business date/FY counter, enters 400 paise cash plus 600 paise bank for a 1,000-paise receipt, and asserts saved split rows, Payment-In number, Party Ledger history, Dr 400 Cash / Dr 600 Bank / Cr 1,000 Customer Advances, and balance. Static review corrected an initial incorrect cash-line assertion from 1,000 to 400 paise.
- The architecture map indexes the new UI regression. `git diff --no-index --check -- NUL android/app/src/test/java/com/example/pos/ui/shell/PartiesFragmentLocalSplitCustomerReceiptRobolectricTest.kt` and scoped `git diff --check` passed (line-ending warnings only). Android/Robolectric execution remains unverified because local Gradle is prohibited and no cloud Android workflow tool is exposed in this session.

### Slice 3 offline split supplier payment UI regression (2026-12-24)

- Added `PartiesFragmentLocalSplitSupplierPaymentRobolectricTest` for an API-unconfigured approved local writer with invoice linking explicitly disabled. The screen enters 500 paise cash + 620 paise bank for a 1,120-paise on-account supplier payment, then asserts persisted settlement rows, rendered Party Ledger history, and balanced Dr 1,120 Supplier Advances / Cr 500 Cash / Cr 620 Bank.
- The architecture map indexes the new UI regression. Scoped no-index whitespace checking passed (CRLF warning only). Android/Robolectric execution remains unverified; local Gradle was not run.

### Slice 3 Worker party-ledger verification refresh (2026-12-23)

- Refreshed the current Worker route evidence after the latest split-settlement and on-account changes: `node --test test/party-ledger-http.test.js` passed **42/42**; `npm run test:unit` in `worker/` passed pretest transfer **4/4**, pretest route/migration checks **10/10**, and the Worker unit suite **875/875**. Coverage includes split customer/supplier settlement, exact retry breakdowns, invoice-link setting gates, tenant/writer fences, and party ledger reports.
- Non-Gradle SQLite migration contract refresh: `node --test test/room-migration-v27-v28.test.mjs test/room-migration-v28-v29.test.mjs test/room-migration-v29-v30.test.mjs` in `android/` passed **3/3**, checking legacy stock-adjustment preservation/defaults and immutable company-scoped customer/supplier split-settlement rows. These SQL contract tests do not replace Room runtime migration or Android compilation.
- This confirms Worker reference behavior only. It does not verify Android Room/Robolectric source, generated Room schema 30, or the current dirty worktree in cloud Android CI. Slice 3 remains **2/9 complete flow gates (22%)** until the Android evidence and other listed flow gaps are closed.

### Slice 3 Android migration-contract suite refresh (2026-12-23)

- Running all Android Node SQLite migration contracts exposed three stale historical checks: migrations 24→25, 25→26 and 26→27 still expected Room version 27, and the 26→27 test extracted later migrations as part of its SQL block. Updated only those assertions to recognize the current Room v30 registration/full chain and bound the 26→27 block at 27→28. The assertions still execute and validate each historical migration's own SQL and constraints.
- Verification: `node --test test/room-migration-v*.test.mjs` in `android/` passed **14/14**, including the full v17→30 contract set. This is SQLite contract evidence, not Room runtime migration or Android compilation. No schema or production code changed.

### Slice 3 zero-cost inbound stock parity correction (2026-12-23)

- Test-first regression showed Worker `recordStockAdjustment` accepted zero `cost_paise` in validation, then `buildVoucher` removed both zero lines and threw `UnbalancedVoucher: voucher has no lines`, surfacing as HTTP 500. Android local stock adjustment already rejected zero cost because there is no monetary journal value to post. Worker now requires a positive safe-integer total cost for stock-in and returns 400 before a stock adjustment, FIFO lot, or voucher is written; Android form validation uses the same boundary and paise range.
- A second test-first regression showed Worker same-reference retries compared only direction, item, and quantity; changed reason, inbound cost, date, or narration was incorrectly reported as a duplicate while the local source repository binds those fields. Worker now compares those source fields (plus actor/business date) before returning duplicate success. Outbound cost remains derived by FIFO and is not compared to a client-supplied value.
- Verification: `node --test worker/test/stock-adjustments-http.test.js` passed **17/17**, including zero/unsafe-cost rejection before writes and changed-source retry conflicts. Full Worker `npm run test:unit` then passed **875/875**, and `node --check worker/src/index.js` passed. Added Android policy validation for zero/unsafe cost, but Android tests remain unrun because local Gradle is prohibited. This does not change valuation or costing policy for positive-cost stock-in.

### Slice 3 customer receipt link-setting parity guard (2026-12-23)

- Worker `recordPartyTransaction` defaults an unallocated customer receipt to Dr settlement / Cr Sundry Debtors when invoice linking is enabled; it posts Cr Customer Advances only when linking is disabled (or an explicit partial allocation leaves an advance). The local on-account path previously credited Customer Advances even when the cached setting was enabled or unknown. Both the UI and posting policy now reject unallocated local receipts unless the cached setting explicitly disables invoice linking; explicit allocations remain available. The repository checks an existing same-reference receipt before applying the current setting gate so a retry after a settings refresh remains idempotent.
- The Worker parity route suite passed **42/42** (`node --test worker/test/party-ledger-http.test.js`), including the setting gate and separate customer/vendor advance vectors. Android policy and Robolectric regression cases cover true/false/missing setting, allocated posting, and retry after setting change, but were not run because local Gradle remains prohibited. This safety correction is not counted as verified Android acceptance until those tests run.

### Slice 3 GST register parity correction (2026-12-23)

- Compared `LocalGstTransactionRegisterPolicy` with Worker reports. The GST Transaction Register returns saved credit-note amounts as positive and separately exposes `tax_adjusted`; the offline Android projection had negated them. The separate Sales Register intentionally negates credit-note amounts for its net totals, matching Worker `reportSalesRegister`. The local GST payload and its policy vectors now preserve positive stored values, while the Sales Register adapter applies its own report-specific sign. This does not change tax posting or determine filing eligibility.
- Verification: combined Worker report checks passed **31/31** (`node --test worker/test/reports.test.js worker/test/new-reports-http.test.js`), covering the Worker Sales Register's negative credit-note values and the GST transaction route's stored positive values; `node --check worker/src/reports.js` passed. Android policy assertions are in `LocalGstTransactionRegisterPolicyTest` and `LocalSalesRegisterPolicyTest`, but Android tests were not run because local Gradle remains prohibited. Exact Android test execution is still required before counting this as an acceptance gate.

### Slice 3 local split supplier payments (2026-12-23)

- Extended approved local supplier writers to split on-account payments across cash, bank, UPI, and card. Each mode posts its own credit settlement line against Dr Supplier Advances; cheque splits, invoice allocation, and discounts remain disallowed. A Worker comparison showed this matches the on-account branch only when invoice linking is disabled, so both the UI and posting policy now fail closed unless the cached company setting explicitly disables invoice linking. Existing same-reference retries are checked before the current setting gate. Room v30 stores immutable, tenant-scoped mode rows in the same posting transaction; retries compare the sorted exact breakdown. The Parties dialog and both local/combined party history render each component.
- Added Worker regression `a split supplier on-account payment debits Supplier Advances when invoice linking is disabled`; `node --test worker/test/party-ledger-http.test.js` passed **42/42** and confirms the exact local on-account vector. Test-first Room migration coverage: `node --test android/test/room-migration-v29-v30.test.mjs` failed before migration implementation, then the combined v27→28, v28→29, v29→30 contracts passed **3/3**. These SQLite tests cover migration guards, parent mode, total cap, mode constraints, immutability, and same client ref across companies. Updated party XML parsed successfully; scoped `git diff --check` passed with line-ending warnings only.
- Android policy/Robolectric tests were added but are unverified; no Gradle was run locally. Room schema 30 generation and exact-worktree Android CI are pending. Current flow-level audit is **2/9 complete gates (22%)**; earlier 63% implementation / 44% acceptance figures are historical because their denominator was undocumented.

### Slice 3 local split customer receipt implementation (2026-12-23)

- Added additive Android Room migration 28→29 with company-scoped, immutable per-mode receipt rows. SQLite guards require a split parent receipt, supported cash/bank/UPI/card modes, and cumulative child paise no greater than the parent amount. Existing receipt rows are preserved unchanged.
- Local receipt posting now stores settlement rows in the same Room transaction as ledger/source/allocation rows and compares a sorted breakdown on retry. The Parties receipt dialog exposes split mode entry to approved local customer writers, requires the mode amounts to equal the receipt, and displays breakdowns in both local and combined party history.
- Test-first evidence: `node --test android/test/room-migration-v28-v29.test.mjs` initially failed because migration 28→29 was absent; after implementation it passed **1/1**, exercising migration preservation, tenant-scoped same-reference rows, over-total guards, non-split rejection, and immutability. The existing v27→v28 contract test was updated for the current Room version and migration boundary. Combined command `node --test android/test/room-migration-v27-v28.test.mjs android/test/room-migration-v28-v29.test.mjs` passed **2/2**. Scoped `git diff --check` passed with only line-ending warnings.
- Android policy/Robolectric tests were added but not run; local Gradle is prohibited. CI requires generated Room schemas 29 and 30 and access to these exact changes, so Android build/runtime verification is still pending. Current flow-level audit is 2/9 complete gates (22%); CA-dependent GRN costing and ITC reversal remain blocked.

### Slice 4 local ledger trial-balance checkpoint (2026-12-23)

- Added a company/date-scoped Room projection joining local ledger lines to posted voucher headers and same-scope chart accounts. The integer-paise policy aggregates account debit/credit totals, verifies balance, rejects malformed/overflowing totals, and adapts its result to the existing Books presentation contract.
- Books Trial Balance now returns directly from Room before any report network request and labels the result “Local Book.” Added policy vectors and a Robolectric test for offline rendering and cross-company isolation. No schema or accounting/posting logic changed.
- Android verification is pending: C: was reported at 0 bytes free, and local Gradle was explicitly prohibited while the Slice 3 stock-in UI test was in flight. The last attempt preceded completion of this checkpoint and is not evidence for these final changes. Do not mark this checkpoint verified until exact-worktree Android tests pass.
- Slice 4 remains partial; Home, Dashboard, other Books calculations/registers, party statements, stock report UI, and derived-cache lifecycle are still open.

### Slice 4 local FIFO stock summary checkpoint (2026-12-23)

- Books Stock Summary and Stock by Category now bypass report HTTP and derive quantity from the active catalog plus company-scoped Room FIFO lots; stock value is the exact sum of remaining lot cost in integer paise. The policy rejects foreign-scope lots and cached stock quantities that do not reconcile to the scoped FIFO projection instead of rendering an unproven total. No schema or stock-posting behavior changed.
- Added policy tests for multi-lot quantities/value, category totals, foreign-company input, and quantity mismatch. `git diff --check` over the Trial Balance and stock-summary report paths passed with no whitespace errors (Git emitted only the existing BooksFragment LF-to-CRLF warning). Android test execution remains pending and was not attempted locally; local Gradle is prohibited and C: was reported full.
- This does not verify low-stock thresholds, stock movement/detail, godown breakdowns, or Dashboard stock metrics. These remain open because their required local data is incomplete or not represented in the current Room catalog snapshot.

### Slice 4 local dashboard calculation checkpoint (2026-12-23)

- Dashboard now calculates its available figures from local source documents and the posted ledger before trying any network/cache fallback: current/prior sales trend subtracts local credit notes using the same signed-document semantics as Worker `reportSalesTrend`; month profit and all-time cash/bank/debtor/creditor balances are integer-paise sums of balanced, company-scoped Room ledger rows; stock total uses the same FIFO reconciliation policy as Books. The local render is marked “Local Book” and does not show a refresh retry for fields that lack local sources.
- Added policy and Robolectric coverage for signed daily sales, ledger-derived profit/balances, and unconfigured-API dashboard rendering. Non-Gradle checks: `git diff --check` over all Slice 4 checkpoint paths passed with no whitespace errors; `node --test worker/test/reports.test.js` passed **18/18**, including sales-trend credit-note netting and report ledger reconciliations. The Worker suite is reference evidence only and does not verify the Android implementation. Android tests remain pending because local Gradle is prohibited and the exact dirty worktree has no CI submission route under the no-commit/no-push constraint.
- Purchases, opening party balances, loan accounts, full expense categories, bank account breakdown, open orders/invoices, low-stock thresholds and transaction queue counts still lack complete company-scoped Room source queries. They remain visibly unavailable in offline Dashboard; no values are guessed.

### Slice 4 local Home posted-activity feed checkpoint (2026-12-23)

- Home now reads recent posted company-scoped Room ledger vouchers (sale, credit note, expense, other income, customer receipt and supplier payment) before any remote report requests. It renders the source voucher reference/date/narration from those local records and marks party balances unavailable when local postings exist rather than showing stale cached balances. Cached parties remain available for navigation. No new query/schema was required.
- Added an unconfigured-API Robolectric regression that inserts a balanced scoped expense voucher and expects its reference/narration in Home. `git diff --check` is the only verification run for the new Android path; the Worker reports suite remains reference evidence only. Android tests are unverified because local Gradle is prohibited and this dirty worktree cannot be submitted to CI without violating no-commit/no-push.
- Home's party statement/balance calculations, local purchase/GRN rows, purchase returns, and non-ledger order source rows remain incomplete; local activity is not presented as a complete all-time company register.

### Slice 4 local Books sales and financial statements checkpoint (2026-12-23)

- Books Sales Register now projects local sale and credit-note source snapshots directly; it signs credit-note total/taxable amounts negative to match Worker Sales Register semantics. Trial Balance, period P&L, as-of Balance Sheet, Stock Summary/Category and GST Transaction Register all now have Room-first read paths. P&L uses the chart's income/expense account classification and established 4000/4100/5000 account codes; Balance Sheet is generated from the balanced trial balance and earnings-to-date and reports its computed reconciliation status rather than inserting a plug.
- Added local sales-register policy vectors and extended the Books offline UI test to exercise trial balance, P&L and balance sheet. Worker report reference remains `node --test worker/test/reports.test.js` **18/18**; no Android test was run. Scope/tab handoff docs updated. Android tests remain pending under the explicit no-local-Gradle constraint.
- Purchase Register, Day Book, Cash Book, Bank Register, expense-category source documents, bill-wise profit, stock detail/low-stock/godown, and GSTR filing reports remain open because current Room projections do not expose their complete source data or thresholds.

### Slice 4 ledger registers and stock reconciliation checkpoint (2026-12-23)

- Added a read-only company/date-scoped voucher-line projection to Room (no schema change) and local Day Book, Cash Book and Bank Register calculations. Day Book checks each voucher's debits equal credits; Cash Book carries exact integer-paise opening plus period receipts minus payments; Bank Register uses local bank control account `1010`. Stock Summary/Category and Dashboard now compare remaining FIFO cost to the same-scope stock-in-hand control account `1200` and reject drift. Catalogue reads verify the active company marker and monotonic company-switch generation before and after reading the globally replaceable Room product cache; reads fail closed if a scope transition overlaps, including an A→B→A transition.
- Home's local receipt/payment feed now retains source party identity and payment mode (including split modes) from scoped receipt/advance rows, with a Robolectric fixture for a split customer receipt.
- Added pure tests for voucher balance, cash carry-forward, bank movement and FIFO-vs-ledger value drift; Books offline UI coverage now includes Day Book/Cash Book in addition to Trial Balance/P&L/Balance Sheet. Non-Gradle checks remain scoped `git diff --check` and Worker report parity (**18/18**); Android tests are not run locally per explicit constraint.
- Purchase Register, expense/other-income item and category details, party statements/balances, bill-wise profit, stock detail/low-stock/godown, GSTR filing, and transactional report-snapshot invalidation remain open. Expense Summary and expense/other-income transaction registers now derive from posted local voucher lines.

### Slice 4 transactional report snapshot invalidation checkpoint (2026-12-23)

- `PosDao.insertLocalLedgerVoucher` now inserts the posted voucher and clears that company's report snapshots in the same Room transaction; a failed voucher insert cannot leave the cache cleared independently. Successful active-scope catalog replacement also clears only that company's report snapshots within its existing catalog transaction. Direct local report paths rebuild values from current source/ledger rows, while connected remote report refresh still repopulates derived snapshots.
- The Home Room regression now seeds a local and another-company report snapshot, posts a balanced voucher, and checks only the posting company's snapshot was invalidated. No schema change. Android tests remain unrun; scoped diff-check and Worker report/API reference tests (31/31) are the available evidence.
- Remaining invalidation/rebuild coverage includes non-ledger source changes (party/settings snapshots) and each unsupported cached report domain; Slice 4 still does not pass its gate.

### Slice 4 party-cache report invalidation checkpoint (2026-12-23)

- `replaceCompanyParties` and `replaceCustomerCache` now clear derived report snapshots for the same company inside their existing Room replacement transactions. A failed replacement therefore rolls back both the master refresh and invalidation; another company's cached reports are untouched.
- Added a Robolectric regression that seeds customer/party report snapshots for two companies, replaces the party cache and customer cache, and asserts only the refreshed company's derived report responses are invalidated. No schema, posting, tax, or numbering behavior changed.
- `git diff --check -- android/app/src/main/java/com/example/pos/data/Db.kt android/app/src/test/java/com/example/pos/ui/shell/HomeFragmentLocalLedgerFeedRobolectricTest.kt` passed. `node --test worker/test/reports.test.js worker/test/new-reports-http.test.js` passed **31/31** as Worker report reference evidence only. Android test execution was not run under the current no-local-Gradle constraint.
- Slice 4 remains blocked by missing local source domains and exact-worktree Android verification: party statements/balances, purchase register, expense/other-income item/category detail, stock detail/low-stock/location, unsupported dashboard domains, and complete cache rebuild/invalidation coverage remain open.

### Slice 3 Android split-receipt implementation checkpoint (2026-12-23)

- Added test-first policy cases for local split customer receipts. The policy maps cash/bank/UPI/card components to Worker-parity ledger accounts, requires unique supported modes and an exact safe-integer paise total, and rejects split cheques.
- Kilo confirmed `Db.kt` was free after its Slice 4 report query checkpoint. Room v29 settlement persistence, retry identity checks, split receipt UI, and local history display are now implemented. The Room migration contract passed 1/1; Android policy and Room test cases remain unverified because local Gradle is prohibited and the current dirty tree cannot be submitted to CI under the existing no-push checkpoint.
- At this earlier checkpoint the Worker full suite passed **872/872**; the newer current-resume-card run passed **875/875**. Keep Slice 3 at **63% implementation / 44% acceptance verified** until the denominator is reconciled. Android schema/build/test proof and remaining transaction gates are still open.

### Slice 3 Worker split-settlement checkpoint (2026-12-23)

- Added additive D1 migration `worker/migrations/0101_party_transaction_settlements.sql` for company-scoped, immutable per-mode breakdown rows and `settlement_kind` on party transactions. Worker receipt/payment routes validate unique supported modes and exact safe-integer paise totals, post each mode through `partyReceiptPaymentVoucherLines`, persist breakdowns atomically with the voucher, and compare sorted breakdowns on idempotent retries. Party ledger and invoice-balance report reads now return `mode: split` plus the exact breakdown. Cheque split and split plus vendor TDS are explicitly rejected because current instrument/TDS data models do not preserve per-split evidence.
- Verification: final `node --test worker/test/party-ledger-http.test.js` passed **41/41**, including migration preservation, direct D1 over-total guard, split ledger/report readback, and split-plus-TDS rejection. `node --test worker/test/party-transfer-http.test.js` passed **4/4** after its fixture applied migration `0101`. Final `npm run test:unit` passed pretest and **872/872** after all Worker readback changes. Two earlier full runs had one unrelated intermittent `offline-sale-verification-http.test.js` ECDSA route response mismatch; isolated reruns passed, and subsequent full runs were clean. No Android Gradle command was run.
- At this checkpoint, Android split settlement existed only as an unverified policy layer. This state was superseded by the Room v29/UI implementation checkpoint above; Android runtime/build verification remains pending. Keep the Slice 3 estimate at **63% implementation / 44% acceptance verified** until the planned gate denominator is reconciled. CA-dependent GRN and ITC gates remain blocked pending signed policy.

### Slice 3 stock-in UI wired; cloud Android verification still required (2026-12-23)

- Current worktree now connects the existing stock-adjustment dialog to local inbound posting for supported reasons, exact decimal milli-quantity and total cost in paise, persists retry direction/cost identity, and renders inbound direction/cost in local item history. The additive Room v27→v28 schema and atomic stock-in repository checkpoint are documented below. The code is present but this UI wiring has **not** been verified by an Android test run; local Gradle is disabled by the user, and C: was previously full. Do not treat the stock-in gate as complete until GitHub CI runs against these exact changes.
- Worker reference verification: `node --test worker/test/stock-adjustments-http.test.js` passed **15/15**, covering stock-in exact cost/lot behavior, outbound FIFO, idempotency, tenant scope, primary-writer fence, and refusal of ITC-reversal reasons. This does not verify Android parity.
- Refreshed verification: `node --test android/test/room-migration-v27-v28.test.mjs` passed **1/1**, and `npm run test:unit` in `worker/` passed pretest **14/14** plus Worker suite **866/866**. No Android/Gradle task was run in this refresh.
- `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md` remains an unsigned research draft. GRN cost/variance and damage/loss ITC remain held pending authoritative signed CA policy. Slice 3 remains at the last reconciled **63% implementation / 44% acceptance verified**; do not raise it from this Worker-only run.

### Slice 3 atomic local stock-in posting (2026-12-23)

- Extended the local stock-adjustment policy and Room transaction to accept supported inbound reasons (`found`, `recount_up`, `production_in`), a total input cost in safe-integer paise, and persisted inbound direction/cost identity. Posting adds a FIFO lot, increments cached quantity, writes Dr 1200 Stock / Cr 3100 Opening Stock Adjustment, and marks the source posted in one Room transaction. Outbound FIFO behavior remains covered; ITC-related reasons remain refused.
- Verification: focused `LocalStockAdjustmentRobolectricTest` and `LocalStockAdjustmentPolicyTest` passed **9/9** with Gradle 8.13; scoped `git diff --check` passed (Git reported only line-ending conversion warnings). Added coverage for retry/conflict, exact lines, stock/lot updates, company scoping, and rollback.
- Remaining for this branch at that checkpoint: connect the existing stock-adjustment UI to inbound local posting and verify offline history. The UI wiring has since been added, but remains Android-unverified as noted in the latest checkpoint above. Keep the Slice 3 percentage at 63% / 44% pending full gate reconciliation.

### Slice 3 stock-in schema foundation (2026-12-23)

- Added Room v27→v28 fields for local stock-adjustment direction and optional total input cost. Existing rows migrate as `direction='out'`; their `fifo_cost_paise` and other source values are preserved, and `input_cost_paise` remains null. Room KSP generated schema 28; no posting or UI behavior changed in this migration step.
- Verification: `node --test android/test/room-migration-v27-v28.test.mjs` passed **1/1**; focused Android `LocalStockAdjustmentRobolectricTest` passed **2/2** and `LocalStockAdjustmentPolicyTest` **4/4**; scoped `git diff --check` passed. Continue with a separate atomic local stock-in posting/UI step using these fields.
- This schema step does not complete the stock-adjustment gate. Keep Slice 3 at the last denominator-tracked 63% implementation / 44% verified pending reconciliation.

### Slice 3 offline sales credit-note UI and history (2026-12-23)

- Added a Robolectric regression through `ShellActivity`/`MoreFragment` for the existing offline Sale Return flow. It verifies local sale selection, cash commercial credit-note posting, a balanced Room voucher, the stored non-adjusted GST treatment, restored product/FIFO quantity and cost, and local history in a newly-created `ShellActivity` with the API unconfigured and an approved primary writer.
- Focused UI + Room regression passed **8/8**. Full Gradle 8.13 `:app:testDebugUnitTest` passed **632 tests, 0 failures, 0 errors, 3 skipped**. Scoped `git diff --check` passed. No production, schema, Worker/API, or dependency change was part of this UI regression.
- Tax-adjusted credit notes remain gated on signed CA policy; physical Android Keystore behavior remains outside Robolectric. Slice 3 stays at the last denominator-tracked 63% implementation / 44% verified until the planned gate denominator is reconciled.

### Slice 3 offline GST transaction register (2026-12-23)

- The Android GST Transaction Register now reads company/date-scoped local sale and commercial credit-note calculation snapshots from Room while offline. It sums stored per-line taxable and GST paise values, signs credit-note reversals, and labels the output “Local Book” so it is not mistaken for a complete server or filing report. No tax is recalculated; no schema, migration, Worker/API, or posting behavior changed.
- Added policy, Room-backed, and real `ShellActivity.openBookReport(GST_TRANSACTIONS)` UI tests for per-line aggregation, signed credit-note direction, date/company filtering, the “Local Book” source label, and rendered values. The first Room test attempt hit a Windows Robolectric temporary-path length limit; shortening the test name resolved it. The first full-suite UI attempt exposed a date-boundary fixture mismatch; aligning the seed to `ReportPeriod.thisMonth()` fixed it. Focused tests passed **47/47** (`BooksFragmentReportSnapshotRobolectricTest` 2/2, `LocalGstTransactionRegisterPolicyTest` 2/2, `BookReportPresentationTest` 43/43). Full Gradle 8.13 `:app:testDebugUnitTest` passed **631 tests, 0 failures, 0 errors, 3 skipped**. Scoped `git diff --check` passed.
- Purchase rows, full local GST history, and GSTR filing reports remain incomplete; GRN cost/variance and damage/loss ITC remain gated on signed CA policy. Keep the last denominator-tracked Slice 3 estimate at 63% implementation / 44% acceptance verified until the denominator is reconciled.

### Slice 3 local credit-note bank refund checkpoint (2026-12-22)

- Added the Bank option to the approved local primary-writer sales-return UI. It posts through the existing local credit-note repository and Worker-parity voucher policy to the Bank control account (1010); no schema, API, tax, numbering, or migration change. Added exact-paise balanced policy and Room-history regressions, including Dr Sales 100 / Cr Bank 100 and an atomic returned-stock scenario.
- Verification: Worker `node --test worker/test/credit-note-http.test.js` passed **19/19**. Focused Android `LocalCreditNotePolicyTest` and `LocalCreditNoteRobolectricTest` each passed **6/6**. Full Android `:app:testDebugUnitTest` passed **626 tests, 0 failures, 0 errors, 3 skipped** using Gradle 8.13 and an external build directory. The earlier Windows `native-platform.dll` startup failure did not recur.
- At this checkpoint, Slice 3 still had GRN costing/variance and damage/loss ITC gated on signed CA policy; local purchases/debit-note persistence and full GST reports/history remained open. Cheque refund instrumentation was closed in the following checkpoint. The last estimate remains 63% implementation / 44% acceptance verified pending denominator reconciliation.

### Slice 3 local cheque credit-note refund (2026-12-22)

- Kilo implemented cheque as a local primary-writer sales credit-note refund mode while preserving cash, bank, and party credit. The existing `ChequePayloadCipher` protects the cheque number in immutable Room source JSON; only last four digits, date and bank name are stored alongside it. Exact retries decrypt and compare the saved cheque payload so randomized ciphertext does not cause a false identity conflict. No schema, migration, API, Worker production code, tax policy, or dependency changed.

### Slice 3 credit-note Card/UPI chooser parity (2026-12-23)

- Added Card and UPI options to the local sales-return refund chooser. Both modes already existed in the Worker payment-mode set and local credit-note posting policy, where they credit bank control account 1010. Added policy vectors checking balanced posting and extended the local Robolectric history flow to choose Card and check persisted mode and settlement account.
- `git diff --check` passed for the touched Kotlin files. Android tests were not run in this environment, so this UI/policy change is not counted as verified acceptance. The Slice 3 estimate remains 63% implementation / 44% verified pending denominator reconciliation and exact-worktree Android CI.
- Verification follow-up: `cd worker && npm run test:unit` completed successfully on this worktree, **875/875 passed** (including its 4 transfer pretests and 10 migration/disposal pretests). This Worker result does not substitute for Android UI/Robolectric verification.
- Acceptance denominator reconciliation: `plan.md` §3 maps to nine flow groups in `info.md`; only Journals and Expenses/Income currently meet the complete implemented-path status. Slice 3 is therefore **2/9 full flow gates (22%)** at this flow-level measure. Seven flows remain partial/unimplemented/blocked. The earlier 63% implementation / 44% acceptance figures are retained as historical estimates because their denominator was never documented; they are not the current completion proof.
- Kilo added a separate `MoreFragmentLocalCreditNoteUpiRobolectricTest` that provisions an isolated approved local writer, runs the Sale Return chooser with API configuration absent, selects UPI, and asserts persisted mode, a balanced voucher, and the 590-paise refund to account 1010. Scoped diff checks show no whitespace errors. Android execution was not run, so the new regression is not yet verified and the Sales Returns flow remains partial.
- Current-source test counts now exceed the recorded Android full-run counts: customer receipt policy/Room are 11/7 versus 7/6 in the logged run; credit-note policy/Room are 8/7 versus 7/7, plus new separate Card and UPI UI regressions. Exact-worktree Android CI must rerun these latest tests before either flow can be counted complete.

### Slice 3 offline supplier payment UI regression (2026-12-23)

- Kilo added `PartiesFragmentLocalSupplierPaymentRobolectricTest`, exercising cash on-account supplier payment with an unconfigured API, approved local writer, and cached invoice-linking disabled. It asserts local history and Dr 1120 Supplier Advances / Cr 1000 Cash for 1,120 paise. Review fixed the suspend DAO call context and waits first for the saved Room row, then for the payment form to close and a distinct history dialog to render before asserting history text.
- `git diff --no-index --check -- NUL android/app/src/test/java/com/example/pos/ui/shell/PartiesFragmentLocalSupplierPaymentRobolectricTest.kt` passed with no whitespace errors. Android/Robolectric execution remains unverified, so the Cash/bank payments flow is still partial.

### Slice 3 offline customer receipt UI regression (2026-12-23)

- Kilo added `PartiesFragmentLocalCustomerReceiptRobolectricTest`, exercising a 1,000-paise cash on-account receipt with an unconfigured API, approved local writer, cached invoice linking disabled, and a company/FY RCV counter. Review then removed the hard-coded `26-27` fixture: the test now seeds the FY counter derived from the Asia/Kolkata business date and submits that same date, then checks the matching Payment-In number, local history row, and balanced Dr 1000 Cash / Cr 2010 Customer Advances voucher. Review aligned the offline history assertion with the actual Party Ledger dialog (the `Local customer receipts` label is only rendered in the connected combined-ledger view).
- Scoped no-index diff-check passed without whitespace errors. Android/Robolectric execution remains unverified; the Receipts flow is still partial.
- Verification: Android `LocalCreditNotePolicyTest` passed **7/7** and `LocalCreditNoteRobolectricTest` passed **7/7**, covering Cr Cheques Issued 1020, validation, source privacy, exact retry, changed-number conflict and rollback. Worker `node --test worker/test/credit-note-http.test.js` passed **19/19**. The latest full Android suite passed **628 tests, 0 failures, 0 errors, 3 skipped** with Gradle 8.13/JDK 17. Scoped `git diff --check` passed.
- The Robolectric cheque test uses a deterministic test protector; physical Android Keystore behavior remains unverified. GRN cost/variance and damage/loss ITC still need signed CA policy. Local purchase/debit-note persistence and complete local GST reports/history remain open; Slice 3 percentage stays unchanged pending denominator reconciliation.

### Slice 3 receipt allocation and current full-suite refresh (2026-12-22)

- Removed the unused `LocalCustomerReceiptPolicy.requireOnAccount` guard and stale tests that rejected invoice allocations. The production Room flow already resolves same-company cached open invoices and stores allocation rows atomically; the policy, repository, and UI remain aligned with that behavior. Existing discount rejection remains explicit.
- Verification: `LocalCustomerReceiptPolicyTest` passed **7/7** and `LocalReceiptRobolectricTest` passed **6/6**. The full Android suite, including the current purchase-debit-note parity class (**7/7**) and stock-adjustment repository/policy classes (**2/2** and **4/4**), passed **626 tests, 0 failures, 0 errors, 3 skipped** with Gradle 8.13/JDK 17. The worker-credit-note HTTP suite remains **19/19**.
- `info.md` gate matrix now reflects the verified outbound stock runtime and debit-note parity while keeping local purchase/debit-note persistence and CA-dependent GRN/damage policy gates open. Slice 3 percentage remains unchanged pending denominator reconciliation.

### Slice 3 gate matrix reconciliation (2026-12-21)

- Updated `info.md` with a per-flow matrix mapped to `plan.md` §3. The last denominator-tracked estimate remains 63% implementation / 44% acceptance verified; no percentage was raised from general suite results. Journals and expense/income are verified for their implemented paths; receipts, payments, stock adjustments, credit notes, debit notes, purchases and GST reports retain the partial or blocked gates listed in the matrix.
- Latest reported Worker verification passed pretest 14/14 and unit suite 866/866. A fresh Android full-suite attempt failed before project configuration while Gradle loaded `native-platform.dll`; 0 tests ran. Keep Android evidence for the latest parity vectors unverified until the startup issue is resolved.
- GRN cost/variance and damage/loss ITC posting remain disabled pending CA-signed policy. No posting logic, tax policy, migration, or schema changed in this checkpoint.

### Slice 3 additional Worker-parity vectors (2026-12-21)

- Added Android test vectors copied from existing Worker fixtures: supplier bank advance `PAY-LINK-SETTING-ONACCOUNT` (2,147,483,648 paise, Dr 1120 / Cr 1010); FIFO shrinkage of 4/10 units from a 5,000-paise lot (2,000-paise Dr 5100 / Cr 1200); a commercial sales credit note (300-paise refund, saved tax, 50-paise round-off, and 500-paise FIFO cost reversal); and purchase debit-note intra-state, IGST, non-creditable, and `333/334/333` partial-rounding vectors. The stock policy also asserts that damage, theft, free-sample, and expiry reasons remain rejected pending the required ITC-reversal policy. Updated Android GSTR-1 credit-note and GST Transaction Register presentation fixtures to Worker-authored saved values and response metadata. Android customer/supplier Room amount cases also use 2,147,483,648 paise.
- Test-only changes: `LocalSupplierAdvancePolicyTest.kt`, `LocalStockAdjustmentPolicyTest.kt`, `LocalCreditNotePolicyTest.kt`, and `BookReportPresentationTest.kt`. No Worker calculation, Android posting behavior, schema, migration, or tax policy changed. Existing manual-journal vector was confirmed to already match the Worker request exactly.
- A read-only arithmetic and fixture cross-check found the original supplier, stock, credit-note, and GSTR-1 vectors aligned to their cited Worker fixtures. The GST Transaction Register fixture was aligned directly with its Worker HTTP fixture afterward. The earlier commercial credit-note vector is balanced too: debits total 2,370 paise; refund credit 1,770 plus COGS credit 600 also total 2,370. Static checks are not a substitute for running the tests.
- Removed 32-bit paise narrowing from party transactions and ledgers: amount parsing and request serialization now retain Worker safe-integer `Long` values, unsafe request values are rejected, party-ledger response parsing uses `optLong`, and local supplier-advance/customer-receipt history is formatted without narrowing. Safe-integer parsing/serialization, server-ledger parsing, and Room/formatting regressions above `Int.MAX_VALUE` passed in the full Android cloud suite (620 tests, 0 failures, 3 skipped).
- Created `docs/CA_COMPLIANCE_QUESTIONS_SLICE3.md` as a CA-facing worksheet for GRN cost/invoice variance, damage/loss ITC and evidence, ordinary shrinkage, sales credit-note tax adjustment, and taxable-service advances. It records current implementation facts and requests decisions without assuming a tax/accounting answer.
- Latest GitHub Android verification run **50873902636** passed: **620 tests, 0 failures, 0 errors, 3 skipped**; `assembleRelease`, signer validation, and artifact upload also succeeded. It did not publish an OTA or release. The earlier 401 in `offline-sale-verification-http.test.js:338` was not reproducible in isolation; the latest full Worker run passed 866/866.
- Focused Worker parity run passed **106/106**, 0 failures: `party-ledger-http.test.js`, `gstr.test.js`, `new-reports-http.test.js`, `stock-adjustments-http.test.js`, and `credit-note-http.test.js`. The later full Android cloud suite separately verified the client side; the latest full Worker suite passed 866/866 and the earlier isolated 401 did not recur.
- After adding exact above-`Int.MAX_VALUE` customer receipt and supplier on-account vouchers, `node --test test/party-ledger-http.test.js` passed **35/35** with the 2,147,483,648-paise lines exact and balanced.
- `node --test test/debit-note-http.test.js` passed **6/6**, including intra-state, inter-state, non-creditable, and repeated-partial-return rounding fixtures; these complement the Android `LocalPurchaseDebitNotePolicyTest` in the 620-test cloud run.
- `docs/CA_COMPLIANCE_ANSWERS_SLICE3.md` is uploaded as a **researched draft for CA review and signature**, not a signed opinion or approval. Use its explicit decisions as draft policy input only; retain all `[CA TO CONFIRM]` holds and its implementation gate until the signing CA confirms. The percentage still needs mapping to the unchanged planned gate denominator; the full Android suite is verified. Android lint run **50876013627** was cancelled at its 45-minute timeout while still in `:app:lintDebug`; lint is not verified.
- Verification refresh (2026-12-21): `npm run test:unit` passed pretest **14/14** and Worker suite **866/866**. Focused Worker parity tests passed **106/106**, with party-ledger large-paise **35/35** and debit-note **6/6**. GitHub run **50873902636** passed Android `:app:testDebugUnitTest` (**620 tests, 0 failures, 0 errors, 3 skipped**) and signed `assembleRelease` plus artifact validation/upload. No OTA/GitHub release was published. The >Int party-ledger parser test runs under Robolectric. Party edit/bulk-import live Unauthorized diagnosis and device-backed behavior remain outside this run. Android lint run **50876013627** was cancelled at the 45-minute timeout while `:app:lintDebug` remained active; lint is not verified.
- Release correction and completion (2026-12-21): the branch verification artifact used version code `1001420`, above stable `v1.1.59` code `1001059`, while branch artifacts do not publish the OTA manifest. Stable tags now use a reserved range from `1,500,000,000`, and branch builds are capped below it. Signed release `v1.1.60` (commit `dd459a6f`) passed Android tests, package/signature validation, OTA publish, GitHub Release upload, and artifact upload in run `50876737804`. APK package/version: `com.hisab.pos` / `1.1.60`, code `1501001060`; SHA-256 `84b62bbd6b39366ea0897cef284d1dcebfdc64e6442cba4ee98b511cca4a76dc`. The OTA manifest reports this higher code. Live-device prompt behavior still needs checking with a signed-in app session.
- Stale-session load recovery (2026-12-21): the API origin and configured token returned HTTP 200 from GitHub Actions (`/items`; runs `50879256570` and `50881158335`). Android now retries a single HTTP 401 after rotating or observing the current session token, while stopping on a second 401 and never retrying 403. Full Android tests and signed branch build passed in `50881158335`. Signed `v1.1.61` release (commit `2ee2f0f2`) passed tests, package/signature validation, OTA publish, GitHub Release upload, and artifact upload in run `50882652937`. APK package/version: `com.hisab.pos` / `1.1.61`, code `1501001061`; SHA-256 `d34dfd8ab638968b6e65d6763576abed7c44d2bc374eac11bdb4220f84d5897c`. Live-device behavior still needs confirmation; session retry is one 401 only and leaves 403 unchanged.

### Slice 3 offline Other Income history snapshot (2026-12-21)

- Other Income now stores each successful server first page in the existing company-scoped Room report snapshot store, keyed separately for the all-dates view and each selected date range. On unavailable remote reads, the UI accepts only a valid snapshot no older than 24 hours and not future-dated, merges it with current company-scoped local Room rows, labels the saved snapshot time, and suppresses remote Load Older pagination. Successful empty server pages replace the prior snapshot.
- Added pure codec/policy coverage for encode/decode, date-range keys, the 24-hour boundary, future timestamps, remote-empty precedence, and malformed JSON. Posting and accounting paths are unchanged.
- Verification: the focused Other Income policy test passed **4/4**. After the final Expense submit-time freshness guard, the full Android unit suite passed **605 tests, 0 failures, 0 errors, 3 skipped** using Gradle 8.13/JDK 17 and an isolated external build directory. No posting or tax behavior changed.

### Slice 3 customer receipt Android/Worker parity (2026-12-21)

- Added an Android exact-line regression vector matching the Worker customer on-account receipt request: cash receipt of 100 paise with no allocations, discounts, or TDS posts Dr 1000 Cash 100 / Cr 2010 Customer Advances 100. The audit found no posting mismatch.
- Verification: `node --test worker/test/party-ledger-http.test.js` passed **34/34**; Gradle 8.13/JDK 17 `:app:testDebugUnitTest --tests com.example.pos.ledger.LocalCustomerReceiptPolicyTest -PbuildOut=C:\Users\swastika\tools\pos-build\slice3-customer-receipt-parity` passed **7/7**; scoped `git diff --check` passed. No API or accounting behavior changed.
- The scheduled Worker replay still covers offline sales only; this receipt is protected by cross-platform exact-line tests, not by a nightly receipt replay.
- Existing Expense parity was also confirmed against Worker `rent1`: 50000 paise cash posts Dr `exp:default:rent` / Cr `1000` in both. Worker `node --test worker/test/expenses-http.test.js` passed **17/17**; Android `LocalExpensePolicyTest` passed **4/4**. Added an Other Income vector matching Worker `inc1`: 15000 paise bank posts Dr `1010` / Cr `4200`; Android `LocalOtherIncomePolicyTest` passed **3/3**, and the same Worker suite passed **17/17**. These tests lock exact journal outputs; Worker nightly replay remains sales-only.
- Final Android `:app:testDebugUnitTest` after these parity vectors passed **608 tests, 0 failures, 0 errors, 3 skipped** using Gradle 8.13/JDK 17 and an isolated external build directory.

### Slice 3 service-receipt parity checkpoint (2026-12-21)

- Bound service-receipt retries to the existing `request_fingerprint` column (introduced by migration 0015 and preserved by 0063). Exact same-company retries return the original receipt; changed payloads return 409, including cheque-number changes with the same last four digits. Legacy rows without fingerprints compare persisted receipt fields and decrypt the saved cheque number for exact matching. The fingerprint stores only SHA-256, not cheque plaintext; no new migration was needed.
- Added the approved company-scoped legacy-writer fence for the entire `/service-receipts` route, including TDS receipts, plus migration `0100_local_primary_writer_service_receipt_fence.sql` for direct D1 inserts. Existing receipt rows are untouched; the trigger reads the immutable device-assignment history. The same-company service receipt key now checks its SHA-256 request fingerprint, while cross-company collisions still return 409.
- `node --check worker/src/index.js` passed; `node --test worker/test/service-receipt-http.test.js` passed **13/13**, covering exact/changed/legacy retry identity, encrypted cheque privacy, the route fence, direct SQL fence, and other-company allowance. `npm run test:unit` passed pretest **10/10** and main suite **865/865**. Focused customer-receipt allocation Robolectric passed **6/6**, including FIFO across two dated invoices, unapplied remainder, balanced posting, and exact retry. The supplier-advance Robolectric class passes **2/2**; the final full Android suite passes **605 tests, 0 failures, 0 errors, 3 skipped**. Kilo's reviews confirmed supplier retry isolation and identified/fixed the unbounded Expense category snapshot age. Room migration contract tests 19→27 pass **9/9** after correcting test extraction boundaries and stale schema-version assertions; production migrations were unchanged.
- **Last denominator-tracked Slice 3 estimate: 63% implementation / 44% acceptance gates verified.** Additional category-cache and GST snapshot checks are verified, but the original denominator has not been redefined. Migration 0100 is unapplied. No push or release occurred. Next: continue remaining unblocked Slice 3 gates. Purchases/GRN and damage ITC still lack sufficient policy/evidence.

### Slice 3 offline Expense category follow-up (2026-12-21)

- Expense category selection now falls back to a strictly decoded company-scoped Room snapshot when the Worker is unreachable. `ReportRefreshWorker` refreshes the snapshot for admins; it reuses `report_snapshots`, so no Room schema change was needed. Local posting still validates the saved category account against the cached chart.
- Verification: Expense category codec/selection + local Expense repository tests passed **5/5**; the loopback-configured worker bootstrap test passed **1/1** with its cached-category assertion; Room migration contracts 19→27 passed **9/9**. The posting regression covers exact debit/credit, balanced lines, exact retry, changed-payload conflict, and same-reference isolation across companies. No accounting/tax behavior changed.
- Kilo review found that category snapshots could be used without an age bound. Offline category selection now rejects snapshots older than 24 hours and future-dated snapshots, while any successful remote response, including empty, wins. A submit-time check also rejects an expired or changed category/account mapping from an open dialog. Focused tests cover both freshness checks and malformed cache handling; the final full Android suite passed **605 tests, 0 failures, 0 errors, 3 skipped**.
- Continue auditing unblocked report and local history parity. GRN cost/variance and damage ITC evidence remain unresolved and are not implemented by assumption.

### Slice 3 GST report snapshot contract follow-up (2026-12-21)

- Added a Robolectric contract test for GSTR-1 snapshot keying: the active filing month with `preflight=1` is exact, cached timestamps remain attached, the cached response is still parsed into a server-authored report presentation, and another company's scope returns no snapshot. No GST calculation or Books production behavior changed.
- Verification: focused test passed **1/1** with Gradle 8.13/JDK 17; the final full Android unit suite passed **605 tests, 0 failures, 0 errors, 3 skipped**, including the Expense freshness guard. The broader Books screen dialog path was not included because ShellActivity's foreground session refresh made that UI route unstable in this test harness; the cache/storage/presentation contract itself is covered.
- Next: continue the remaining local-first/report parity gates. GRN cost/variance and damage ITC still require evidence not available in app snapshots.

### Slice 3 credit-note retry identity checkpoint (2026-12-21)

- Fixed Worker credit-note idempotency: exact same-company payload retries return the saved note; changed refund mode, return lines, or cheque number return 409 before any second posting. New rows persist a SHA-256 request fingerprint only; cheque numbers are not stored in plaintext. Legacy unhashed rows compare saved header, source lines, voucher narration, and decrypted cheque details before treating a retry as duplicate.
- Added unapplied D1 migration `0099_credit_note_request_fingerprint.sql`. `node --check src/index.js` passed; `node --test test/credit-note-http.test.js` passed **19/19**, including current and legacy retry cases, cross-company collision protection, same-last-four changed cheque numbers, and no duplicate posting. Scoped `git diff --check` passed with line-ending warnings only. No migration was applied to persistent D1.
- **Slice 3: 61% implementation / 40% acceptance gates verified.** Android receipt-allocation Robolectric and the full Worker suite remain unverified; C: still has low free space. No push or release occurred.

### Slice 3 customer receipt allocation checkpoint (2026-12-21)

- Implemented approved local receipt allocations against company-scoped cached credit invoices: FIFO proposal plus existing manual editor, Room v26→27 immutable allocation rows, outstanding-balance deductions (including party-credit notes), exact retry identity, and balanced posting between settlement, Sundry Debtors, and Customer Advances. Added a Robolectric partial-allocation/retry/isolation test and a real SQLite Room migration contract test.
- `node --test android/test/room-migration-v26-v27.test.mjs` passed **2/2**, covering migration constraints and the exact DAO query's company/party/as-of behavior. Android Robolectric was not rerun because C: has only about **0.82 GiB** free after prior build attempts; compile and posting-flow acceptance remain unverified. No Codemagic remote build trigger is connected in this session.
- **Slice 3: 60% implementation / 39% acceptance gates verified.** Receipt-allocation implementation is present, with migration contract evidence only; worker full-suite and Android Robolectric gates remain. No live D1 migration, push, or release occurred.

### Slice 3 company-scoped voucher retry checkpoint (2026-12-21)

- Kilo's real Worker receipt regression showed that company-scoped route lookups conflicted with the global `(type, ref)` voucher index. User approved migration 0098; it replaces the global index with `(company_id, type, ref)` and keeps same-company/type idempotency. The approved migration is new and unapplied.
- Added migration contract coverage and same-reference two-company receipt regression; Kilo added expense, Other Income, and stock-adjustment retry/isolation coverage. Targeted Worker credit-note, receipt, service-WIP, service-receipt, and migration tests passed **68/68**; Kilo's expense/Other Income suite passed **17/17** and stock-adjustment suite passed **15/15**. `node --check worker/src/index.js` and scoped `git diff --check` passed. The Worker full suite still needs a rerun after the new regression files.
- **Slice 3: 59% implementation / 38% acceptance gates verified.** This checkpoint verifies company-scoped idempotency for receipts, expenses, Other Income, and stock adjustments. Other transaction families and Android full-suite acceptance remain. The focused Android suite passed **12/12**; the full suite's first run executed 589 tests with one stale menu expectation, corrected and rechecked. The next full Android run stopped before tests because the machine had only **0.73 GB** free. No live D1 migration, push, or release occurred.

### Slice 3 local credit-note source checkpoint (2026-12-20)

- Added Room v26 immutable, company-scoped credit-note source snapshots linked to an original local sale. Unique document numbering and tenant/original-sale/date lookup indexes are defined; SQL update/delete triggers protect posted sources. Worker `/credit-notes` is fenced for companies assigned a local primary writer by Kilo's additive migration 0097, which remains unapplied.
- The Room 23→24, 24→25, and 25→26 SQLite migration contract tests passed **3/3** for migration shape, unique document number, tenant-linked sale identity, and immutability. Node syntax checks and `git diff --check` passed. Android unit/Robolectric now runs locally with the discovered Windows JDK 17, Android SDK, Gradle 8.13, and project-external build output; the latest full run had one stale Add Transaction menu expectation failure, which is being corrected. Earlier references in historical checkpoints to a missing JDK/cloud runner are superseded by this result.
- Added a test-backed pure FIFO return planner in `LocalCreditNoteFifoReturnPolicy.kt`: it consumes original sale allocations in reverse order, rounds proportional cost like Worker `planReturn`, and takes each allocation's exact remaining cost on its final returned units. `LocalCreditNotePostingRepository` now uses it to restore original lots and item quantity in the same Room transaction as the voucher and source. Policy and Robolectric vectors cover staged partial returns, cost conservation, over-return rejection, cross-company lookup, and rollback; the latest full Android run executed these tests successfully, with one unrelated menu-policy assertion failure.
- Added `LocalCreditNoteReturnAmountsPolicy.kt` to match Worker `safePortion` and cumulative rounding: repeated partial portions round half-up from the remaining amount, while the full final portion consumes the exact remainder; the final credit note takes the original invoice's remaining total and round-off. Tests encode the Worker's 333/334/333 paise conservation and cumulative/final total behavior. Android execution remains pending cloud verification.
- Kilo's read-only schema audit found no Room v26 defect. The migration contract now also verifies the composite FK actions, PK order, Room Boolean affinity, and unique index columns; Room 23→24 through 25→26 tests pass **3/3**.
- Extended the admin-only `/offline/invoice-counter` response with the configured credit-note series and its next company/FY number, and wired Android counter parsing plus `ReportRefreshWorker` seeding/readiness. Worker route tests passed **5/5** for fiscal-year rollover, custom-series numbering, auth, and cross-company isolation. Android tests remain unverified on the cloud runner.
- **Slice 3 at this earlier checkpoint: 56% implementation / 35% acceptance gates verified.** Added the atomic local credit-note repository path with same-company posted-sale lookup, source-total/date/FY validation, returnable tax/quantity arithmetic, Worker-parity reverse FIFO, original-lot/catalog restoration, numbered immutable source, balanced posting, actor-bound idempotency, and locked-year rejection. The subsequent 2026-12-21 company-scoped voucher retry checkpoint is current. Overall end-to-end remains **3/8 (37.5%)**. No live migration, release, or push occurred.
- Kilo added local customer-receipt Robolectric cases for retry idempotency, shared-reference tenant isolation, and locked-FY rollback. Review found the receipt writer did not enforce the cached counter lock; `LocalLedgerRepository.postCustomerReceipt` now rejects a locked year before counter mutation. The latest full Android run executed these receipt cases successfully; the verified-gate percentage remains unchanged until the complete suite is green.
- Re-ran `npm run test:unit`: pretests passed **13/13**, main Worker unit suite passed **853/853**. `git diff --check`, the content-aware whitespace scan, `strings.xml` XML parsing, and `node --check worker/src/index.js` passed. Located JDK 17 and the Android SDK on Windows after that earlier failed toolchain probe; Android full-suite execution has now been attempted and a targeted rerun is in progress. No full green Android result is claimed yet.
- Kilo's read-only audit confirmed migration 0097's tenant-matched BEFORE INSERT fence and POST-route 409 occur before writes; other-company writes and admin detail/GSTR reads remain allowed. Worker credit-note HTTP tests passed **17/17** on the exact shared worktree.

**Next action:** finish Kilo's stock-adjustment test and rerun the full Worker unit suite. Android's focused tests pass, but full Android acceptance is blocked by low free disk; no Codemagic cloud runner connection or command is available in this session, and the exact dirty worktree has not been pushed. Continue remaining Phase 1/2 transactions and GST report parity. GRN/purchase accounting remains blocked on CA confirmation of receipt cost and invoice variance.

### Slice 6 acceptance completion checkpoint (2026-12-20)

- Committed the admin device-enrollment UI plus manifest/signature and device-registry tests in `38341ccc`; pushed only those five approved Slice 6 files to `feat/p5-local-ledger-foundation`. Unrelated dirty files remain untouched.
- GitHub Actions run `50603882199` passed `:app:testDebugUnitTest`, signed release APK assembly, API authentication check, APK package/signature validation, and artifact upload against exact commit `38341ccc`. This was a CI artifact build only; no OTA was published.
- Worker checks passed 55/55 for replay, device authorization, checkpoint, retry, malformed/oversized/out-of-order input, and transaction-table immutability; `test/auth-migration.test.js` passed 6/6. The Android-to-real-Worker integration also passed the 16:00/midnight replay, prefix retention, mismatch, and read-only assertions.
- **Slice 6: `[██████████] 100%` against planned automated acceptance gates. Overall: `[███░░░░░░] 3/8 (37.5%)` end-to-end slices complete.** Physical-device Keystore behavior and reboot-level WorkManager behavior remain outside this acceptance run.

- Robolectric exercises the real `MainActivity` through offline checkout, local Room posting, history selection, saved invoice preview, and print action. The checkout creates a balanced voucher and immutable local document with no configured API base. Home displays its company-scoped cached sales report offline.
- The focused Slice 2 Robolectric suite passed **58/58**. The 503-to-success outbox recovery test passed **1/1**; the Android-to-real-Worker integration passed signature, scope, 16:00/midnight replay, prefix retention, mismatch quarantine, and read-only transaction/FIFO checks. `BillPrinterRobolectricTest` executes Android's `PrintManager.print()` framework method against a test `IPrintManager` binder and verifies job name, application package, wrapped WebView adapter, and monochrome attributes.
- **Slice 2: 100% acceptance gates complete; overall end-to-end is 3/8 slices.** Robolectric confirms offline checkout, bill/history, cached report, idempotent posting, print-service API delegation, and verifier/recovery behavior. The test provider is not the production hardware Android Keystore and the fake binder does not prove a real print spooler accepted a job. Full local-ledger report calculations and archive/restore remain in their later planned slices.
- **Next action:** continue with Slice 3 from the plan.

### Slice 3 journal checkpoint (2026-12-20)

- `MoreFragment` reads the company-scoped Room chart and posts validated, balanced, immutable local journals with bootstrap readiness and cached approved primary-writer checks. Journal numbering uses a cached FY counter; actor identity and cached FY lock state are persisted. The Worker journal route is fenced after primary-writer assignment.
- Verification passed: focused Android journal suite **6/6**, Room 19→20 migration test **1/1**, Worker syntax check, and Worker journal HTTP suite **6/6**. Android uses Windows Gradle 8.13/JDK 17 with a project-external `-PbuildOut` directory; the prior WSL SDK/toolchain failure is no longer the blocker.
- **Slice 3 implementation: 15%; acceptance gates verified: 12%.** Remaining flows: purchases, returns, receipts/payments, expenses/income, stock adjustments, GST reports, and offline UI/history parity. No push or release was performed.

### Slice 3 Other Income checkpoint (2026-12-20)

- Approved local primary writers post cash, bank, and cheque Other Income in a single Room transaction with an immutable local ledger voucher and source snapshot. Cheque numbers use the existing AES/GCM Android Keystore cipher; the source stores ciphertext plus last four digits. Identical retries are idempotent; changed source data conflicts.
- Local Other Income history is company/date scoped and merged into the register; the legacy Worker POST route and direct D1 inserts are fenced after writer assignment. New Room migration 20→21 and Worker migration 0092 are additive and unapplied.
- Verification: focused Android Robolectric/Room/policy tests **4/4**; Room migration test **1/1**; `worker/test/expenses-http.test.js` **14/14**; `node --check worker/src/index.js` passed. Robolectric uses the project’s in-memory Android Keystore provider for writer enrollment and a test-only cipher protector; production still uses Android Keystore.
- **Slice 3 implementation: 20%; acceptance gates verified: 20%.** Remaining transaction families include purchases, returns, receipts/payments, expenses, stock adjustments, and GST reports. No push or release was performed.

### Slice 3 Expense checkpoint (2026-12-20)

- Approved primary writers now post Expense transactions locally through the balanced ledger repository. Room v22 stores immutable category/account, amount, mode, date, narration, optional item, actor, and encrypted cheque source snapshots; same-content retries are idempotent and changed-content retries conflict.
- The Expense category history combines company-scoped local rows with the existing Worker rows and displays local history offline. Worker legacy POST and D1 inserts are fenced after a company primary writer is assigned. Room migration 21→22 and D1 migration 0093 are additive and unapplied.
- Verification: focused Android policy/Room tests **3/3**; `android/test/room-migration-v21-v22.test.mjs` **1/1**; `worker/test/expenses-http.test.js` **15/15**; `node --check worker/src/index.js`; Graphify code-only refresh and clustering. Android build used Windows Gradle 8.13, JDK 17, and `-PbuildOut=C:\Users\swastika\tools\pos-build\slice3-expense`.
- **Slice 3 implementation: 25%; acceptance gates verified: 28%.** Purchases, returns, party receipts/payments, stock adjustments, GST report parity/history, and wider offline cases remain. No D1 migration was applied, and there was no push or release.

### Slice 3 supplier on-account checkpoint (2026-12-20)

- Approved primary writers now post supplier advances offline through `LocalLedgerRepository`: Dr 1120 Supplier Advances / Cr 1000 Cash, 1010 Bank/UPI/card, or 2040 Cheques Issued. Posting requires a supplier in the company-scoped Room party cache and the settlement accounts in the cached chart. Room v23 stores immutable source history with encrypted cheque number and last-four display; retries are idempotent and changed content under a reference conflicts.
- `PartiesFragment` provides local supplier on-account payment and advance history. Invoice allocations, discounts, and TDS remain excluded. Worker legacy payment HTTP and D1 insert paths are fenced after a company primary writer is assigned; customer receipt behavior is preserved.
- Verification passed: focused Android policy/Room tests **10/10**; Room 22→23 migration **1/1**; `worker/test/party-ledger-http.test.js` **30/30**; Worker syntax check. First Android run had an incorrect test expectation for cheque last four; corrected run passed. No live D1 migration, push, or release.
- **Slice 3 implementation: 30%; acceptance gates verified: 33%.** GRN/purchases, returns, customer receipts, stock adjustments, GST report parity/history, and broader offline UI flows remain. GRN cost basis and supplier invoice variance policy are open CA questions. Next: choose an independent non-GRN transaction family or report slice and split it into an approved checkpoint.

### Slice 3 local stock-out adjustment checkpoint (2026-12-20)

- Approved primary writers now have a local Room path for stock-out `recount_down` and `shrinkage`: it persists the company-scoped retry identity before posting, consumes local FIFO lots, decrements cached quantity, and posts a balanced immutable Dr 5100 Goods Written Off / Cr 1200 Stock voucher in one transaction. Item details expose company-scoped posted and pending history.
- Worker legacy stock-adjustment POST and direct D1 insert paths are fenced after primary-writer assignment in additive migration 0096. Checks passed: `node --check worker/src/index.js`; `worker/test/stock-adjustments-http.test.js` **14/14**; full Worker serverless unit suite **851/851**; `android/test/room-migration-v24-v25.test.mjs` **1/1**. No D1 migration was applied.
- Android Robolectric coverage was added for FIFO, ledger balance, idempotency after process restart, and tenant-scoped history, but no Android test ran. Cached Gradle 8.13 stopped because WSL Build Tools 35.0.0 lacks Linux `aapt`; GitHub Actions can test the exact dirty changes once they are available in a remote commit. No push or release has occurred.
- Kilo's focused Android compile also found two unresolved `appContext` references in `StockFragment.showAdjustDialog`. The dialog method now obtains its own application context; Android compilation has not yet been rerun. Follow-up verification passed `node --check worker/src/index.js`, Worker party-ledger + stock-adjustment suites **46/46**, and Room 24→25 migration test **1/1**.
- **Slice 3 implementation: 35%; acceptance gates verified: 34%.** Local primary-writer inbound adjustments and Android posting/history verification remain open.

### Slice 3 local customer on-account receipt checkpoint (2026-12-20)

- Approved primary writers now post customer on-account receipts through the local ledger UI. The flow posts Dr the selected settlement account / Cr 2010 Customer Advances, allocates a Payment-In number, stores company-scoped history, and retries the same reference idempotently. Invoice allocations and discounts are disabled/rejected locally; the on-account submit path skips invoice lookup and automatic FIFO allocation so network access is not required.
- Kilo added a focused Robolectric repository test for balanced posting, Payment-In numbering, retry idempotency, company-scoped history, and allocation/discount rejection, plus a policy test for bypassing invoice-document lookup. `git diff --check` passed. Android tests were not run: the cloud runner checks out remote commits and cannot see this dirty worktree; no push was authorized. The earlier local Gradle attempt stopped on two `StockFragment` `appContext` errors; `showAdjustDialog` now defines its own context, but Android compilation has not been rerun.
- Worker syntax and the party-ledger + stock-adjustment suites pass (**46/46**); Room 24→25 migration test passes (**1/1**). The Room 23→24 receipt migration contract test currently fails because its expected generated `24.json` fixture is absent; Kilo is correcting the test without hand-editing generated schema JSON. Customer receipt Robolectric gates remain unverified. GST handling for taxable service advances remains an open CA decision; see Open Compliance Questions.
- **Slice 3 implementation: 40%; acceptance gates verified: 34%.** Overall end-to-end progress remains **3/8 slices (37.5%)**.

### Slice 3 purchase / GRN design hold (2026-12-20)

- Spec §3.4 requires stock to enter at a GRN before the supplier invoice is approved. No GRN route/model exists; current Worker `recordPurchase` creates FIFO lots during invoice posting. Do not port that behavior locally until the conflict is resolved.
- User supplied CA confirmation for GRN contra account **2000 Sundry Creditors**. Still open: receipt-time FIFO lot cost source and treatment of supplier-invoice price differences. Input GST remains tied to the qualifying invoice/debit-note document plus receipt under CGST Act §16 ([CBIC source](https://cbic-gst.gov.in/pdf/CGST-Act-Updated-01082021.pdf#page=39)).
- Kilo Code completed a read-only design review and identified these same cost/variance decisions. Purchase/GRN posting remains blocked; no migration, code change, or deployment was made for this flow. Continue independent Slice 3 families while awaiting CA policy.

### Slice 2 acceptance completion checkpoint (2026-12-19)

- Extended `BillPrinterRobolectricTest` with a test-only `IPrintManager` Binder proxy. The test now runs the Android framework `PrintManager.print()` implementation, captures the print request, and checks its invoice job name, package scope, WebView adapter delegate, and monochrome print attributes. A test WebView shadow supplies an adapter because Robolectric WebView does not implement `createPrintDocumentAdapter`.
- Final verification: the focused Android sale-domain/offline UI suite passed 58/58; the isolated 503-to-success Worker recovery test passed 1/1; `worker/test/run-android-verifier-integration.mjs` passed against the actual Worker route with checkpoint, replay, mismatch, and read-only assertions.
- **Slice 2 is 100% complete against its planned automated acceptance gates; 2/8 end-to-end slices are complete.** Real hardware Keystore and print spooler behavior are outside the Robolectric acceptance run.

### Slice 2 offline report-path checkpoint (2026-12-19)

- Added `HomeOfflineReportRobolectricTest`: seeds the company-scoped cached sales-register response, launches the real shell/Home UI with no configured API endpoint, and verifies that the cached invoice remains visible. This verifies the Slice 2 offline report path without implementing the broader local-ledger report calculations planned for Slice 4.
- The cached report Robolectric test passed 1/1. Revalidation also passed the offline checkout/history Activity (1/1), local posting/idempotency and retry identity (5/5), the 503-to-success Android Worker recovery test (1/1), and the actual Android-to-Worker integration (real route, two checkpoints, prefix retention, mismatch quarantine, and read-only transaction/FIFO assertions).
- Robolectric boundary audit found no `ShadowPrintManager` in the installed Robolectric 4.18.1 shadows jar, and Android's `PrintManager` is final with a package-private constructor. The Activity test verifies bill preview/print-action wiring, but an OS print-job handoff cannot be observed in this Robolectric setup.
- **Slice 2 is now 92% implemented; overall end-to-end remains 1/8.** Android platform Keystore/device behavior and OS print-service handoff remain open. No emulator, release APK, or push was used.

### Slice 2 bill-renderer Robolectric checkpoint (2026-12-19)

- Added `BillPrinterRobolectricTest` to verify that the saved bill HTML reaches the isolated WebView, JavaScript remains disabled, and external navigation is refused. It passed 1/1 using the existing Robolectric dependency.
- This validates print rendering preparation only. The test-only PrintManager shadow attempt could not create a `PrintDocumentAdapter`; the system print-service handoff and production Android Keystore remain unverified.
- **Slice 2 is now 93% implemented; overall end-to-end remains 1/8.** No emulator, release APK, dependency, or push was used.

### Android-to-real-Worker verifier integration checkpoint (2026-12-19)

- The first real-route test exposed a contract defect masked by the earlier fake HTTP fixture: the Worker requires `company_id` in the signed request body, while Android omitted it. With approval, Android now includes the active Room/session company scope before signing; the Worker tenant check is unchanged. The 503 retry fixture also asserts that the scope is included.
- Added `worker/test/run-android-verifier-integration.mjs`, which starts the actual Worker module with an isolated in-memory SQLite schema, admin session, enrolled P-256 test writer, product/effective GST rate, and opening FIFO lot; it then runs the Android Robolectric Worker against the route.
- The real integration passed both checkpoints: Android signed one sale before 16:00; after adding a second post-cutoff sale, midnight replay retained the verified sequence-1 prefix and closed sequences 1–2. Worker verified signature/company/writer, calculation, GST, voucher, and FIFO evidence, stored both checkpoints, and left `sales`, `vouchers`, `voucher_lines`, and opening FIFO stock unchanged. `node --check worker/test/run-android-verifier-integration.mjs` passed.
- A third, deliberately mismatched next-day sale was returned by the real Worker as a calculation mismatch. Android recorded `mismatch` with `total_paise` as the reason, while the Worker stored no checkpoint for that day.
- Focused Android regressions passed: 18 tests across Room 17→18 and 18→19 runtime migration, Room posting/retry, bills, 101-entry manifest and sequence policy, IST scheduling, and the simulated 503 recovery path; one redundant integration method was assumption-skipped because the disposable runner executes it separately. The offline Activity checkout/history/preview test passed 1/1.
- **Slice 2 is now 90% implementation; overall end-to-end remains 1/8.** The disposable route uses a test-only software Keystore provider; the platform Android Keystore/device path and final full Slice 2 acceptance audit remain open. No APK release, push, emulator, or production service was used.

### Offline checkout and history Robolectric checkpoint (2026-12-19)

- Added `MainActivityLocalSaleRobolectricTest` with a scoped Room fixture, active approved writer identity, test-only in-memory AndroidKeyStore, and no API base. It clicks the actual checkout, history, and print controls; checks the invoice/outbox and balanced local voucher; selects the saved invoice; and verifies the immutable local invoice preview.
- Focused Activity run passed 1/1. The separate prior focused suite passed 16/16 across Android verifier retry/recovery, >100-sale Room/manifest coverage, local posting/retry, IST scheduling, and bill snapshot reconstruction. These prove local flows and simulated HTTP recovery; actual Android Keystore and live Worker execution remain unverified.
- The Activity test inspects the selected preview's WebView HTML and confirms it contains the saved item and sale-time footer.
- **Slice 2 is now 78% implementation; overall end-to-end remains 1/8.** No APK release or push was made.

### Slice 2 sale-domain acceptance audit (2026-12-19)

- `:app:testDebugUnitTest` passed **56/56** across invoice history/numbering, GST and round-off calculations, snapshot serialization, FIFO allocation, voucher construction, repository idempotency, device-bound retry identity, bill snapshot/rendering, scheduled checkpoint policy, large-day manifests, signature policy, and offline Activity checkout/history/preview.
- Together with the separate real-Worker run, valid 16:00 and midnight checkpoints, prefix retention, mismatch recording without checkpoint advancement, transaction-table immutability, and Worker 503 recovery are covered.
- Robolectric uses an in-memory test provider around a generated P-256 key; it verifies Android's signing/wire-format path but cannot prove Android Keystore hardware/service behavior. System printer handoff and local report screens were not exercised in this audit. Slice 2 remains **90%**, end-to-end remains **1/8**.

### Android verifier retry/recovery Robolectric checkpoint (2026-12-19)

- Added `LocalSaleVerificationWorkerRecoveryTest`: it invokes the real Android coroutine Worker and Room outbox against a local HTTP fixture. The fixture returns 503 on the first signed request, then a successful verification response; the test checks pending status plus attempt/error evidence after failure, then `verified` after retry.
- Robolectric does not provide Android Keystore, so the test supplies an in-memory test-only `AndroidKeyStore` provider with an ephemeral P-256 key generated at runtime. Production signing and Worker code are unchanged. The fixture checks that the signed body carries the expected manifest/device and sale ref; Worker cryptographic/device enforcement remains covered separately by the Worker HTTP suite.
- Focused Gradle run passed **16/16** across recovery, 101-entry manifest, sequence policy, IST scheduling, local Room posting/retry, and saved-bill reconstruction. This is Android-to-fixture recovery evidence, not an Android-to-live-Worker or airplane-mode UI run.
- **Slice 2 remains 77% implementation; overall end-to-end remains 1/8.** Airplane-mode checkout/print/history and the signed Android-to-real-Worker flow remain open.

### Slice 1 completion checkpoint (2026-12-19)

- Effective-dated product GST rates now flow through D1 migration/history triggers, the admin-only paged offline snapshot API, Room v19 cache and immutable merge, bootstrap readiness, IST-date local checkout calculation/source snapshot/posting, and Worker replay comparison against the company’s authoritative rate on the sale date. Ordinary counter-sale rule decision and source citations are documented above.
- Android verification: :app:testDebugUnitTest focused run passed with RoomMigrationV18V19Test 1/1, ProductGstRatePolicyTest 4/4, LocalBootstrapReadinessPolicyTest 5/5; the ReportRefreshWorkerBootstrapTest was intentionally rerun with -PapiBase=http://127.0.0.1:18765 and passed 1/1 (not skipped). Main Kotlin compilation passed.
- Worker verification: test:unit passes 841/841, including company-scoped GST history writes/snapshot and Worker replay mismatch checks. Graphify incremental refresh run after code update.
- **Slice 1: 100% implementation; end-to-end bootstrap and migration gates verified. Slice 2: 77% implementation. Overall end-to-end completion is 1/8.**

### Slice 1 GST snapshot checkpoint (2026-12-19)

- Researched CGST Act Section 14 and ICAI GST time-of-supply material. For this app’s ordinary counter sale, which captures supply and invoice together on the sale date, use the rate effective on the IST invoice/supply date. This decision is limited to that POS flow; advance invoices, delayed supply, reverse charge, and other Section 14 exceptions remain outside this decision. Sources: [CBIC CGST Act, Section 14](https://cbic-gst.gov.in/hindi/CGST-bill-e.html), [ICAI GST Backgrounder, Chapter 4](https://idtc-icai.s3.ap-southeast-1.amazonaws.com/download/pdf22/study_material/4-Revised%20GST%20Backgrounder%20Chapter%204.pdf).
- Added company-scoped D1 effective-rate history/backfill and admin-only paged offline GST-rate endpoint; Worker focused endpoint tests pass 2/2 and the Worker unit suite passes 839/839. Added Room v18→19 GST rate cache, immutable merge, date-selection policy, and bootstrap readiness requirement; updated the bootstrap Robolectric fixture to require the history snapshot.
- This earlier checkpoint recorded the then-open gaps; they were closed in the completion checkpoint above. Slice 1 is now 100% implementation and verified. Slice 2 is 77%; program-level E2E completion remains 1/8 while Slices 2–8 are open.

### Slice progress estimates recorded (2026-12-19)

- A repository-wide search of progress, plan, and handoff notes found no explicit prior percentages for Slices 4–6. The following are current implementation estimates from the code and recorded gates, not recovered historical numbers:
  - Slice 4 — **20%**: Room-first stock/catalog reads exist; most registers, reports, balances, and dashboard calculations remain server-backed or unverified.
  - Slice 5 — **65%**: Durable 16:00 and 00:00 IST WorkManager scheduling and checkpoint policies exist; reboot, missed-window, retry, and device-level behavior remain unverified.
  - Slice 6 — **75%**: signed manifests, sequence continuity, company/device writer fencing, Worker replay, and immutable verification evidence exist; Android-to-Worker runtime recovery and migration/operational checks remain.
- All three slices remain partial. Overall end-to-end completion remains **1/8**; implementation percentages are not end-to-end acceptance.

### Android Slice 2 verification checkpoint (2026-12-19)

- Resumed the local sale migration and verified the persisted test reports from the Windows Gradle 8.13/JDK 17 run (build output outside the checkout). LocalSalePostingRepositoryTest passed 1/1. The focused local sale policy set passed 25/25 across invoice numbering, bill rendering, calculation, retry identity, voucher construction, counter readiness, and sequence manifest.
- This validates Room posting/retry and focused calculation policies, but is not an airplane-mode UI checkout/print/history test or an Android-to-Worker recovery run. The day outbox and twice-daily verifier are present; runtime retry/recovery remains a gate.
- **Slice 2 remains 72% implementation; 0/8 end-to-end slices complete.** No implementation percentage increase is claimed from test verification alone.

## Current resume card — Phase 5 local ledger and scheduled backup (2026-12-16)

### Latest checkpoint — Slice 2 local sales numbering fence (2026-12-18)

- Worker `POST /sales` now returns `409 local_primary_writer_owns_sales` after any audited primary-writer assignment for that company. The lock stays in effect after revocation because locally allocated invoice numbers may never have reached D1; companies with no local writer history retain the legacy route.
- Added additive migration `0089_local_primary_writer_sales_fence.sql` with a D1 `BEFORE INSERT` trigger on `sales`, closing the race between writer assignment and a simultaneous Worker sale insert. No prior migration was edited or applied.
- Test-first evidence: the new HTTP regression first failed with `400` instead of the expected `409`; after the route guard and trigger, focused tests pass 2/2, including company isolation and the database race guard. Registered this test in `worker/package.json`.
- The compatibility case for a pre-device-registry D1 schema is also covered; with that migration absent, legacy sales remain available. `node --check src/index.js` and `node --check src/offline-devices.js` passed; `npm run test:unit -- --test-concurrency=1` passes 837/837. Graphify refreshed to 4,887 nodes / 13,629 edges; semantic extraction skipped 556 non-code files because no LLM backend is configured.
- **Slice 2 progress: 72% implementation.** Remaining gates include durable local outbox recovery and complete Android/Worker offline checkout recovery. Overall end-to-end completion remains 0/8.

### Latest checkpoint — Slice 1 opening-state hydration implemented (2026-12-18)

- Android now fetches the bounded, company-checked `/offline/opening-vouchers` pages and imports each saved party-opening/opening-stock voucher through `LocalLedgerRepository`; the repository validates balance and preserves immutable/idempotent local posting.
- Fresh bootstrap readiness now requires a successfully fetched opening-voucher snapshot. Existing complete caches remain usable if a later refresh cannot fetch the snapshot. Added party and inventory opening-voucher checks to `ReportRefreshWorkerBootstrapTest` and a missing-snapshot readiness regression.
- Added the opening-voucher HTTP regression to `worker/package.json`'s `test:unit` script. Focused Worker tests pass 3/3. Registered suite passes 834/834 with `npm run test:unit -- --test-concurrency=1`; parallel execution intermittently flakes an existing offline-sale auth assertion, while that file passes 17/17 in isolation.
- Graphify code-only update completed: 4,881 nodes / 13,615 edges. Semantic extraction skipped 556 non-code files because no LLM backend is configured.
- Android runtime tests now pass using the cached Windows Gradle 8.13/JDK 17 toolchain and external `buildOut`: `ReportRefreshWorkerBootstrapTest` plus `LocalBootstrapReadinessPolicyTest` (5/5), including repeated hydration. The standard wrapper is absent; the test ran through the installed Gradle launcher.
- **Slice 1 progress: 94% implementation; Worker history endpoint and suite verified, Android runtime verification pending.** Overall end-to-end completion remains 0/8. Effective-dated product GST behavior remains open pending a CA decision on Section 14 time-of-supply treatment.

### Latest checkpoint — Slice 1 bootstrap and Room migration verification (2026-12-18)

- `ReportRefreshWorker` now replaces the company-scoped account chart before local ledger posting, removing stale accounts; it preserves the cached chart once local vouchers exist. This closes the refresh path that previously updated account types after posting and retained accounts removed by the Worker.
- Test-first evidence: `LocalCompanyBookTest` first failed compilation because `replaceLocalLedgerAccountsWhenPostingHasNotStarted` did not exist. After implementing the Room transaction and wiring the worker, Robolectric verified exact replacement before posting, preservation after posting, and isolation from another company's chart.
- Added `RoomMigrationV17V18Test`, which creates the checked-in v17 schema and opens it through `PosDb`/Room's migration runner. It verifies legacy sale fields survive, v18 device/sequence columns remain null, and unsequenced pending outbox rows are quarantined. Focused Android run passed 8/8: `LocalCompanyBookTest` 3, migration 1, and bootstrap readiness 4.
- Added an actual Robolectric integration test that invokes `ReportRefreshWorker` against a local HTTP fixture and checks persisted shop settings, items, full account chart, FIFO lots, current invoice counter, parties, and bootstrap-ready state. Its targeted run passed. The Room migration/runtime and bootstrap worker tests therefore both execute through Room/Worker, not only SQL or policy harnesses.
- Worker baseline `npm run test:unit` passed 831/831 before these Android-only changes. Graphify code-only update and cluster naming completed: 4,863 nodes / 13,537 edges. Semantic update skipped because 556 non-code files changed and no Graphify semantic backend was configured; SQL parser coverage remains incomplete.
- **Prior checkpoint: Slice 1 progress was 87% implementation** before opening-voucher hydration was added. Overall end-to-end completion remains 0/8.
- Added admin-only `GET /offline/opening-vouchers` in `worker/src/index.js`. It returns company-scoped party opening and opening-stock vouchers in bounded keyset pages with their saved journal lines. `node --test test/offline-opening-vouchers-http.test.js` passes 3/3 for tenant isolation, authorization, cursor validation, line grouping, and paging. Android hydration is the next step; no D1 or Room schema change was added.
- **Slice 1 tax-history audit (2026-12-18):** Android bootstrap copies each product's current `gst_rate_bps` into Room, and Worker `replayLocalSaleCalculation` recalculates from that submitted snapshot instead of resolving a rate by the invoice date. The existing `service_gst_rate_history` is used by the service workflow; the offline `/items` bootstrap does not send product GST history. This leaves rate changes and backdated local invoices unverified against the rate valid on the document date. The spec requires date-effective GST history. **Open CA question:** confirm the effective-date and backdated-invoice treatment before enabling a product-rate history flow. Closing this gap would cross D1/Room schema, Worker bootstrap API, local calculation, and verifier behavior; get explicit approval before those changes. Slice 1 remains at **85% implementation**, and 0/8 end-to-end slices are complete.
- **Slice 1 opening-state audit (2026-12-18; implementation addressed):** party opening and opening-stock vouchers are now fetched from Worker and posted through the local ledger service, with integration assertions for their saved lines and balanced totals. The Android integration test has not been run in this environment, so local trial-balance hydration remains runtime-unverified until Android tests execute.

### Slice 2 continuation — offline sale atomicity test added (2026-12-18)

- Added `LocalSalePostingRepositoryTest` to exercise offline posting through Room: immutable invoice, balanced ledger voucher, FIFO/stock consumption, counter advancement, verification outbox, same-device idempotent retry, conflict on changed content, and persistence after DB reopen.
- KSP failure was resolved for this run by disabling KSP incremental processing with `-Pksp.incremental=false` and placing Gradle output on the local C: drive outside OneDrive. The targeted command `:app:testDebugUnitTest --tests com.example.pos.ledger.LocalSalePostingRepositoryTest` then passed. No repository Gradle configuration or dependency was changed; `android/local.properties` was restored to its original Windows SDK path.
- Graphify refreshed after the test addition: 4,869 nodes / 13,564 edges. `git diff --check` passed for the sale repository test.

### Latest checkpoint — Slice 1 migration regression (2026-12-17)

- Strengthened `android/test/room-migration-v17-v18.test.mjs` to assert that the migration preserves every original local sale document field and leaves newly introduced device/sequence fields null for legacy rows. `node --test android/test/room-migration-v17-v18.test.mjs` passes 1/1.
- Graphify code-only update completed: 4,782 nodes / 13,346 edges. Full semantic update was unavailable because no LLM backend is configured; SQL AST extraction remains unavailable because `tree_sitter_sql` is not installed.
- This is migration regression coverage, not proof that Room's Android migration runner executes successfully. Windows has no `java`/`adb`; WSL has Java 17 but no Gradle. Slice 1 remains partial; overall end-to-end completion remains 0/8.

### Transaction settings continuation — same-SKU promotional free quantity (2026-12-17)

- The local sale path now carries `free_qty` through cart restoration, immutable source snapshots, local sale calculations, local stock decrement/FIFO COGS quantity, and local bill rendering. Taxable consideration and GST still use paid `qty`; delivered stock quantity uses `qty + free_qty`. Invalid, negative, unsafe, and over-limit totals are rejected. The setting and cashier editor remain unavailable until the server sale route and full user flow are wired.
- Test-first evidence: `LocalSaleCalculationPolicyTest` initially failed compilation because `CartLine.freeQty` did not exist. Then Worker replay was extended to verify paid-unit tax against total delivered-unit FIFO quantity. `node --test worker/test/sale-quantity.test.js worker/test/local-verification.test.js` passed 9/9. Android `:app:testDebugUnitTest --tests com.example.pos.ledger.LocalSaleCalculationPolicyTest --tests com.example.pos.ledger.LocalSaleSnapshotPolicyTest --tests com.example.pos.ledger.LocalSaleBillRendererTest` passed 14/14; this excludes `LocalSaleBillSnapshotPolicyTest`, which currently fails local JVM `org.json` stubs in the full suite. `git diff --check` passed for changed source/test paths.
- Screenshot settings audit remains 21/37 confirmed (57%), 13 awaiting Android CI verification, and 3 unavailable. This does not complete Free Item quantity: sample/gift treatment, general multi-item bundle handling, server `/sales`, a settings toggle, the cashier editor, return behavior, and UI/runtime checks remain. Additional Charges and Reverse Charge remain open; CA checks are still required for RCM.
- Graphify code-only refresh: 4,782 nodes / 13,346 edges; SQL extraction remains incomplete for 81 files because `tree_sitter_sql` is unavailable.

## Transaction settings continuation — promotional free-quantity foundation (2026-12-17)

- Followed the saved decision in `question_answered.md`: the first Free Item quantity step is a paid/free same-SKU promotion; sample/gift handling remains a separate later step pending CA confirmation.
- Added `worker/src/sale-quantity.js` and `worker/test/sale-quantity.test.js`. The policy distinguishes paid quantity (consideration) from total delivered quantity (stock/COGS) and rejects invalid or over-limit totals. The test was first run and failed because the policy module was absent; after implementation, `node --test test/sale-quantity.test.js` passed 3/3 and `node --check src/sale-quantity.js` passed.
- This remains partial: the Worker online `/sales` route, settings toggle, cashier editor, and return behavior do not yet consume the policy. Local ledger calculation/snapshot/bill and the offline verifier now do. Free Item quantity, Additional Charges, and Reverse Charge remain unavailable; this does not change the 21 confirmed / 13 awaiting Android CI / 3 unimplemented audit counts.
- Full Android unit baseline on this checkout: 510 tests, 505 passed and 5 failed. `AddTransactionMenuPolicyTest` fails because three unsupported actions are currently marked supported. Four party/local-bill snapshot tests fail in local JVM JSON handling. Focused `TransactionSettingsCatalogTest` and `SaleDiscountPolicyTest` passed. Graphify code-only refreshed to 4,778 nodes / 13,328 edges; 81 SQL sources remain unparsed because `tree_sitter_sql` is missing.

### Latest continuation — sync rejection catalog guard (2026-12-17)

- `SyncWorker` previously replaced the entire catalog after a permanently rejected sale, bypassing the Room guard and potentially restoring stale stock over local sale projections. It now refreshes through `replaceCatalogWhenLocalSalesAreClear` using the active company scope.
- Focused Android verification passed: `CatalogScopePolicyTest` 5/5, `LocalBootstrapReadinessPolicyTest` 4/4, and `CatalogLoadPolicyTest` 2/2; Gradle compiled main and test sources. `git diff --check` passed. This closes the catalog replacement bypass found in the worker; it does not complete offline bootstrap. Slice 1 remains partial; overall remains 0/8.
- Graphify code-only update: 4,775 nodes / 13,323 edges.

### Latest continuation — Stock catalog read verified (2026-12-17)

- Reviewed the existing Stock screen change: it renders the scoped Room catalog before asynchronous refresh and sends refresh through the guarded catalog replacement path. The current-worktree focused `CatalogLoadPolicyTest` run passed 2/2 after the Android main/test compilation from the preceding focused run. No device UI check was possible because `adb devices` listed no attached device; Slice 4 remains partial.

### Latest continuation — guarded catalog refresh verified (2026-12-17)

- `MainActivity` now uses the Room catalog replacement guard for an empty cart and retains cached stock for existing products during an active cart refresh. The DAO refuses a server catalog snapshot when a pending sale or local ledger voucher could make its stock stale.
- Focused Android verification: `:app:testDebugUnitTest --tests com.example.pos.CatalogScopePolicyTest --tests com.example.pos.sync.LocalBootstrapReadinessPolicyTest` passed (9/9; 0 failures), including Kotlin/Java compilation. `git diff --check` passed for the guard files. This does not establish an airplane-mode bootstrap or end-to-end sale flow; Slice 1 remains partial and overall completion remains 0/8.
- Graphify code-only refresh after the source edit: 4,755 nodes / 13,287 edges. Document semantic extraction was unavailable without an LLM backend; code relationships were refreshed.

### Latest continuation — bootstrap chart completeness (2026-12-17)

- Bootstrap readiness now checks the canonical account codes and types required by the offline sale voucher builder, instead of accepting any non-empty chart. This prevents an incomplete or misclassified chart snapshot from being treated as ready and later distorting ledger reports.
- Test-first evidence: the new readiness regression initially failed compilation because the account-completeness policy was missing; after implementation, `:app:testDebugUnitTest --tests com.example.pos.sync.LocalBootstrapReadinessPolicyTest` passed. Android main/test compilation passed.
- A repeatable migration regression now runs with `node --test android/test/room-migration-v17-v18.test.mjs` (1/1 passed). It checks generated v17 table definitions against the exact v17→v18 SQL and exported v18 columns/indexes, pending-row quarantine, preserved verification rows, and sequence uniqueness. It does not run Room’s Android migration runner. Full airplane-mode bootstrap remains unverified; Slice 1 remains partial. Graphify refreshed to 4,737 nodes / 13,371 edges.


### Latest continuation — independent IST checkpoint scheduling (2026-12-17)

- Each checkpoint now has a stable company-scoped WorkManager name keyed by SHA-256 company digest and planned timestamp. The scheduler queues the next two checkpoints at app startup and after each worker starts, so 16:00 and midnight are both present even if the first is network-blocked or later fails. A failed run no longer chains or delays the following run.
- Focused Android test: `:app:testDebugUnitTest --tests com.example.pos.sync.DailyVerificationSchedulePolicyTest` passed (5/5); Kotlin main/test compilation passed. `git diff --check` passed for the scheduler files. This does not verify reboot or offline execution on a device; Slice 5 remains partial.
- Graphify after this edit: 4,712 nodes / 13,321 edges. Ponytail full/default; no dependency added.


**Active work: Slice 1 bootstrap completeness. Overall remains 0/8 end-to-end slices.** Do not deploy, push, apply D1 migrations to production, or create a release as part of this work. Preserve the dirty worktree and unrelated files.

### Latest continuation — Slice 6 sequence/checkpoint verification (2026-12-16)

- Implemented per-device Room sequence allocation within sale posting; Room v17→v18 adds device/sequence columns, a uniqueness index, and quarantines unsequenced legacy outbox rows. Android signs ordered manifests with count, sequence range, and digest; Worker validates device, cutoff, count, continuity, digest, and the signed 16:00 prefix at midnight. Company/device/user writer approval is bound together. Android rejects ambiguous tab/newline sale references.
- Verification: Android targeted signer/sequence tests pass 5/5; the manifest-policy test rerun after the delimiter fix passes (3 tests). Worker verifier HTTP suite passes 12/12 and `npm run test:unit` passes 824/824. Room 17→18 migration SQL was exercised against the exported v17 schema with SQLite: fields were added, legacy pending outbox was quarantined, and schema indexes were created. This does not replace a Room runtime migration test; `adb devices` reported no attached device/emulator.
- Latest Graphify refresh: 4,680 nodes, 13,245 edges (root `graphify-out/`; 81 SQL files skipped because `tree_sitter_sql` is unavailable). Ponytail remains full/default: smallest pattern-matching change, no new dependency.
- Slice 6 remains partial pending Android/Worker runtime flow, a real Room migration exercise, and operational recovery checks. Slices 7–8 and local-first bootstrap/transaction/report work remain open. The plan and handoff are authoritative for slice gates; no slice is complete yet.
- Next: resume Slice 1 bootstrap per `plan.md`, while preserving the safe Slice 6 batch ceiling and unsequenced-row quarantine.
- Slice 1 readiness fix: a counter from a different company, series, or financial year, or above JavaScript's safe-integer range, no longer marks bootstrap ready. Added `LocalVoucherCounterReadinessPolicy`; the focused Android set covers 6 tests. Graphify after these code changes: 4,687 nodes, 13,262 edges. Runtime Room migration and end-to-end bootstrap remain open.
- Full local verification: Android `:app:testDebugUnitTest` ran 492 tests; 488 passed and 4 failed at local JVM `org.json` platform stubs in party-tax-state and local-bill snapshot tests. `:app:assembleDebug` passed. `:app:lintDebug` reached `:app:lintAnalyzeDebug` but produced no completion/result within the 4-minute tool window and was stopped because its Gradle daemon used about 1.4 GB RAM; lint is unverified. No emulator is attached (`adb devices` empty).
- Slice 2 retry correction (2026-12-17): local sale idempotency now binds an existing client reference to its original device and exact company/date/amount/payment/party/source/calculation inputs. Legacy rows without device identity cannot be treated as a verified retry. Android focused test: `LocalSaleRetryIdentityPolicyTest`, 3/3. Graphify refreshed to 4,698 nodes / 13,286 edges. Invoice-history browsing, global numbering collision handling, and end-to-end offline checkout remain open.
- Slice 2 history (2026-12-17): added a bounded company-scoped Room query for the most recent 100 local invoices and a checkout list that reprints the saved immutable bill. Integer-paise Indian amount formatting is tested (2/2); Android DAO/UI compilation and resource processing passed in the focused Gradle run. Global invoice-number collision handling and outbox recovery remain open. Graphify: 4,709 nodes / 13,312 edges.

## Latest continuation — Graphify CLI and Slice 6 Android signer (2026-12-16)

- Made `graphify` runnable in this environment at `/home/Saikat2521/.local/bin/graphify`. Installed uv; full `uv tool install graphifyy` could not finish because C: is nearly full, so a small launcher uses the 166-MB isolated uv wheel cache. `uv tool update-shell` reports the executable directory is on PATH. Do not clear `/home/Saikat2521/.cache/uv/archive-v0/` unless the full Graphify install is completed first.
- Refreshed the code-only graph after the latest Worker and Android signing-policy source edits: 5,092 nodes, 13,758 clustered edges, 273 communities and 487 supported code files. Graphify skipped 554 non-code files and could not classify 138 files. It remains a source-navigation aid.
- Added `OfflineDeviceSignaturePolicy.kt` and its JVM test, but PosApi and `LocalSaleVerificationWorker` do not yet call it. The Android KeyStore provider, device enrollment/assignment UI, and verifier request integration are still the next Slice 6 work. Worker signature tests and suite are recorded above; Android verification for these new files has not yet run.
- Disk cleanup: removed only the regenerable Gradle cache for versions 8.9 and 9.7.1 (this project’s prescribed Gradle version is 8.13) and cleared npm’s regenerable cache. C: still has under 200 MB free; preserve the remaining build caches and project data.

## Latest continuation — Slice 6 backend device registry (2026-12-16)

- Added additive D1 migration `0086_offline_sync_devices.sql` for tenant-scoped enrolled devices, a partial unique index enforcing one active posting device per company, and append-only assignment audit events.
- Added admin named-session APIs to enroll a P-256 public key, list devices, and update user-matched device roles/status/writer assignment. Device IDs must equal SHA-256 of canonical SPKI bytes; legacy admin tokens are refused for enrollment.
- Tests: `node --test test/auth-migration.test.js test/auth-session-http.test.js` passed 36/36; `npm run test:unit` passed 819/819; `node --check src/index.js` and `node --check src/offline-devices.js` passed. Graphify refreshed: 5,075 nodes, 13,720 clustered edges, 262 communities.
- This does not complete Slice 6: Android KeyStore enrollment/signatures, per-sale sequence and complete-day manifest, and the Sync Share device UI are not implemented. Worker signature enforcement was added in the next continuation below. The migration is not applied to production; no deploy/push occurred.

## Latest continuation — Slice 6 signed verifier fence (2026-12-16)

- `POST /offline/verify-sales` now requires a named admin session and a valid P-256 ECDSA signature from the same user's active company primary-writer device. It verifies the exact unsigned request bytes and rejects legacy admin/till tokens, altered payloads, invalid signatures, and a device after writer privileges are removed. Device public keys remain public; no raw request payload is stored and the verifier remains read-only over sales/stock tables.
- Test-first evidence: the focused HTTP test initially failed because legacy admin authorization still reached the verifier. After the fence, `node --test test/offline-sale-verification-http.test.js` passed 8/8. The full `npm run test:unit` passed 820/820 before the final altered-payload and revoked-device assertions were added; focused verification is being rerun. `node --check` and `git diff --check` are pending.
- Compatibility boundary: Android now has Keystore enrollment/signing and attaches a signature; per-sale sequence continuity and signed complete-day proof remain absent, so the current app verifier worker will be rejected by this new Worker route. Do not deploy the Worker change until the matching Android enrollment/signing flow is complete. Per-sale sequence continuity, complete-day proof, and archive creation remain open; the overall count stays 0/8.
- Graphify refresh was attempted but the `graphify` executable and skill file are unavailable in this environment. `docs/codebase-graph/graphify-out/` remains the previous 5,075-node, 13,720-edge graph and is documented as stale.

## Latest continuation — Slice 4 test and cloud-runner check (2026-12-16)

- Android `:app:testDebugUnitTest --tests com.example.pos.CatalogLoadPolicyTest` passed locally with Gradle 8.13/JDK 17. `:app:clean` passed afterward; the debug APK remains separately at the repository root.
- The repo's PR workflow runs tests, `assembleDebug`, and `lintDebug`, but targets PRs to `main`; this local feature branch is 477 commits ahead of `origin/main`. The manual `android-verify.yml` dispatch signs and uploads a release APK. No remote run or push was started while approval is pending.
- Graphify query loaded 5,047 nodes; its saved report says 5,049. The graph may be stale and needs a successful refresh after the next source edit.

- **Latest verifier milestone (2026-12-16):** Admin-only `POST /offline/verify-sales` accepts a max-4-MiB batch of up to 100 same-business-date sales at the 16:00 or midnight IST cutoff. Worker independently loads company-scoped products and opening FIFO lots from D1, replays sales in stable chronological order with shared FIFO/GST/discount/voucher functions, and rejects client-supplied lot, cost, calculation, or journal mismatches. It makes no D1 transaction or stock writes and does not persist request bodies. Android sends sale timestamps, replays the whole local day at both checkpoints, and refuses to split a day into independently replayed chunks; days above the 100-sale/3.5-MB bound remain pending. Focused verifier tests pass 11/11; the Worker unit suite passes 815/815. Android `compileDebugKotlin` and `assembleDebug` pass; a local debug APK was built at `C:\Users\swastika\tools\pos-build\local-verifier-run\app\outputs\apk\debug\app-debug.apk` (package `com.hisab.pos.debug`, Android debug certificate; not an update-compatible release). Full Android tests ran 487 tests with 4 failures because JVM tests call stubbed platform `org.json`; targeted sale/schedule policy tests passed. First `lintDebug` attempt failed on DNS; a retry reached `:app:lintAnalyzeDebug` and was interrupted when the parallel stock-screen edit began. Lint remains unverified. No end-to-end slice is complete; client batch completeness, device fencing, encrypted archive/restore, remaining local-first flows, and full Android verification remain open. Graphify: 5,049 nodes, 13,658 clustered edges, 255 communities, 481 code files.

- **Latest slice status:** local bill renderer is direct Kotlin-compiled and its harness checks pass; local checkout writes through the Room sale repository for ready companies. `MainActivity.bill()` reprints the saved local invoice. A history browser remains missing. The admin-only Worker replay endpoint and WorkManager 16:00/midnight IST delivery are now wired in source, but Android compilation/runtime is unverified. The Worker has no enrolled-device fence, FIFO/journal replay, encrypted archive, or restore flow. No end-to-end slice has passed its full gate; do not count policy files as completed slices.
- Repository Graphify map (2026-12-15): persistent code-only graph at `docs/codebase-graph/graphify-out/` has 5,049 nodes, 13,658 clustered edges, and 255 communities across 481 supported code files. Graphify confirms Worker and Android source relationships; the graph skips docs/media and unsupported manifests/configs, and the HTML view aggregates communities above 5,000 nodes. It is a navigation aid, not proof of coverage. Refresh it after each code change with the documented Graphify command.
- Phase 5 calculation-replay core (2026-12-15): added a pure Worker replay for Android sale source/calculation JSON using the shared Worker GST, invoice-discount and round-off functions; validates split-payment totals and returns mismatch fields without D1 writes. Focused replay tests pass 3/3, and `npm --prefix worker run test:unit` passes 806/806. Android source snapshots now include the required `round_off_enabled` input. This is not a complete verifier: HTTP batching, FIFO opening-state replay, ledger comparison, device fence, and archive workflow remain unimplemented. Android Gradle verification is not complete: offline AGP 8.12.0 resolution failed; the online attempt stalled during dependency resolution and was interrupted.
- Phase 5 replay correction (2026-12-15): fixed the replay fallback when `place_of_supply` is absent. GST now uses the seller state while the comparison preserves the original `null` place-of-supply field, matching Android snapshot semantics. The focused replay suite passes 4/4; `npm --prefix worker run test:unit` passes 807/807; `node --check worker/src/local-verification.js` and `git diff --check` pass. Graphify was refreshed in `docs/codebase-graph/graphify-out/`. No end-to-end slice is complete.
- Phase 5 local checkout and bill wiring (2026-12-15): `MainActivity.charge()` posts to `LocalSalePostingRepository` when the active company bootstrap is ready, snapshots source/calculation JSON, resolves cached party state, and validates local totals against the till before posting; non-ready companies continue through the legacy queue. `MainActivity.bill()` reconstructs, prints, and shares a local invoice from immutable Room snapshots; the seller print settings are captured into each sale so later company setting changes cannot rewrite prior invoices. Graphify finds both local posting and local bill rendering from checkout. Android Gradle unit/build verification is pending: offline resolution lacks AGP 8.12.0 and Kotlin 2.3.20; online dependency resolution produced no progress and was stopped. Invoice-history browsing and scheduled outbox delivery remain unimplemented. Slice 2 and the overall 0/8 end-to-end count remain incomplete.
- User approved Android-only local-first migration, with one admin-designated offline posting device at a time. Admin device management and role assignment will be added in a later slice. Preserve the Worker source as the accounting behavior reference while porting each flow to Kotlin/Room.
- Target sync: upload the current IST day's raw transaction inputs at **16:00 IST** as an interim checkpoint and again at **00:00 IST** as the completed day; the Worker replays the same calculations and rejects mismatches, then creates an encrypted ZIP backup. Keep only the latest complete logical backup: store archive bytes in R2 when needed and keep its current object key/metadata in D1; remove the old archive only after the replacement is durable.
- Approved first slice, active on `feat/p5-local-ledger-foundation`: Room v12 company-scoped local accounts, voucher headers, and integer-paise lines; a transaction-scoped repository; parity with Worker `buildVoucher`; database checks/triggers for balanced totals and immutability. Existing screens and Worker posting paths are not switched in this slice.
- Slice 1 bootstrap work: the existing cache refresh hydrates items and parties and downloads the Worker-owned journal account chart, costed FIFO lots, and invoice counter. `GET /offline/stock-lots` and `GET /offline/invoice-counter` are admin-only and company-scoped; lot pages use stable-ID keyset paging (500 rows/page, capped at 100,000 lots per bootstrap), and the counter uses the requested IST business date and Worker financial-year logic. Room v13 stores FIFO; v14 stores safe scoped `/shop` settings, including seller state code; v16 stores bootstrap readiness; v17 stores party opening-balance amount, direction, and as-on date. `PartyOpeningBalancePolicy` validates integer-paise fields and Room triggers protect amount/direction consistency. Invoice-counter refresh is monotonic and stops after local sales exist. `LocalBootstrapReadinessPolicy` requires valid settings, catalog, a non-empty chart, FIFO availability, party data, and a current invoice counter. Slice 1 is still incomplete: Room runtime migration and end-to-end offline bootstrap checks remain open.
- Slice 1 continuation (2026-12-15): the invoice-counter response now includes the Worker-configured `fy_start`; Android validates it and enriches the existing company-scoped shop JSON with the fiscal start and invoice series, without a Room schema change. `LocalInvoiceNumberPolicy` now derives a fiscal-year label from the IST business date and that configured boundary, with custom-boundary and April-boundary unit cases. This is needed for offline number selection across customized fiscal-year boundaries. Worker syntax and `node --test worker/test/offline-invoice-counter.test.js` pass (3/3), including a custom 1 July fiscal-year boundary; `npm --prefix worker run test:unit` passes 803/803. The Android Gradle suite remains blocked: WSL DNS could not resolve Google Maven/Maven Central, and the offline cache lacks current AndroidX, Room 2.8.5, and Play Services Location artifacts. As a fallback, Kotlin 2.0.20 directly compiled and executed `LocalInvoiceNumberPolicy` (5 checks) and `LocalShopSnapshotPolicy` (4 checks); the full Android test task and Room runtime migration tests remain open.
- Verification update (2026-12-15): the Android full unit suite and `:app:assembleDebug` passed from a disposable project copy using `--offline --no-daemon --max-workers=1 --no-configuration-cache -Pksp.incremental=false`. The first attempt caught an invalid six-character invoice test series; the fixture was corrected to the Worker's five-character limit. Worker checks passed: `node --check worker/src/index.js` and `node --test worker/test/offline-invoice-counter.test.js` (2/2). KSP incremental still fails with `Cannot allocate memory`, so nonincremental KSP is used. An earlier `:app:lintAnalyzeDebug` run on stale source remained CPU-active without output for 27 minutes and was stopped; lint and Room runtime migration/offline bootstrap tests remain open. `git diff --check` passes with existing LF/CRLF warnings.
- Slice 1 progress (2026-12-15): added `LocalShopSnapshotEntity`, policy, migration 13→14, and cache-first application of its values in `MainActivity`. `/shop` returns seller `state_code` but withholds GSTIN, invoice series, and composition rate; the new admin-only invoice-counter endpoint supplies the current series, FY, and next number. `ReportRefreshWorker` hydrates settings, company chart, FIFO lots, invoice counters, catalog, and parties; Room v16 readiness now includes a current invoice counter. Room v17 and `PartyOpeningBalancePolicy` preserve party opening-balance amount, direction, and date. Company changes invalidate readiness because the product cache is an active-company projection. Slice 1 remains incomplete: Room runtime migration and end-to-end offline bootstrap tests are still open.
- Slice 5 groundwork (2026-12-15): added `DailyVerificationSchedulePolicy` for the fixed 16:00 and 00:00 `Asia/Kolkata` checkpoints; midnight is assigned to the previous IST date. Its unit cases pass with the Android full unit suite. It is not wired to WorkManager because the current `SyncWorker` still posts individual sales and must not be mistaken for the calculation-only verifier.
- Slice 2 progress (2026-12-15): added `LocalSaleVoucherPolicy`, `LocalFifoConsumePolicy`, `LocalSaleCalculationPolicy`, and an atomic `LocalSalePostingRepository`. The repository writes sale source, FIFO reductions/allocations, a balanced local voucher, and verifier outbox together; identical client-reference retries are idempotent. Invoice numbers match Worker `series/YY-YY/NNNN`; the admin bootstrap now seeds the exact current next number, and local allocation refuses to run without it. Repository compilation, Android unit tests, and debug APK assembly pass. The repository remains unwired from checkout, and local sales are not yet replacing the legacy per-sale Worker queue; sale parity and returns remain open.
- Estimate: 8 reviewable slices — (1) local ledger plus Day-1 bootstrap, (2) local sale posting and returns, (3) remaining Phase 1/2 transaction flows, (4) local reads and reports, (5) twice-daily IST scheduling, (6) Worker calculation-only verification, (7) encrypted complete snapshot creation/replacement, and (8) restore and controlled rollout. Each flow must pass its own parity, migration, and recovery checks before switching authority.
- Verification baseline: `npm --prefix worker run test:unit` previously passed 803/803. Java 17 and Gradle 8.13 are available under WSL. The Android full unit suite and debug APK assembly passed from a disposable project copy with KSP incremental processing disabled. Room runtime migration verification, offline bootstrap/device validation, and lint remain outstanding. Preserve user-owned and unrelated worktree files.
- Scheduling constraint: Android may defer background work, so a configured daily hour is best effort rather than an exact guarantee. No D1 production migration, deployment, or release tag is part of the current slice.
- User clarified the desired cadence: all routine app data should be handled locally first, with background sync when there is data in a 4–7 hour interval. `SyncWorker` now uses a seven-hour periodic request with a three-hour flex window, network constraint, and an empty-outbox fast exit; sale completion schedules this routine work instead of starting an immediate upload. Explicit failed-sale retry remains immediate. This changes only the existing sale outbox schedule: sales are still not posted to the local ledger, other transaction flows remain Worker-backed, and the Worker still receives individual sales rather than a verified batch/archive. Do not describe the app as fully local-first yet. Android build/tests remain unavailable locally; no CI verification has been run for this scheduler change.

## Previous resume card — Screenshot transaction settings (2026-12-14)

### Add Journal and transaction windows (2026-12-14)
- Home Add Transaction and More Options now open full-screen animated windows. The Add Journal form also opens full-screen, shows live debit/credit totals, blocks repeated ledger accounts, and submits debit lines before credit lines. Transaction Settings already used a full-height window; it now uses the same transition animation.
- Audited Home for `BottomSheetDialog`: Add Transaction, More Options, and Party Network now all open full-screen windows; no Home bottom-sheet flow remains. Native Android uses XML resources for styling/animations rather than web CSS.
- Verification: `git diff --check` passed and new XML resources parsed. Android compile/build not run because Java and Gradle are unavailable and this checkout has no wrapper. No tests added/run, Worker posting rules unchanged, no migration applied, and no push/release.

### Settlement discount verification (2026-12-14)
- Discount during Payment is implemented in the existing worktree: a settlement discount posts through `partyReceiptPaymentVoucherLines()` to Discount Allowed/Discount Received, requires explicit invoice allocations that settle every allocated invoice in full, and cannot leave on-account value. Original invoice GST remains unchanged. Vendor TDS combinations return 409 pending CA confirmation.
- Verification: `node --test test/party-ledger-http.test.js` passes 27/27; `npm run test:unit` passes 801/801 (including pretest checks). Android CI remains pending; local Java/Gradle/wrapper are unavailable. No migration, deployment, push, or release was performed in this verification step.
- Remaining unimplemented screenshot settings: Free Item quantity, Additional Charges, and Reverse Charge. Discount during Payment joins the 13 implemented slices awaiting Android CI.

### User goal and status
- Goal: implement the settings shown in `Screenshot_2026-12-13-13-12-03-589_in.android.vyapar.jpg` in Hisab. This remains active and is not complete.
- Catalog audit: 39 rows include a `Firm` section label; 38 are actual settings. Transaction-wise Tax is intentionally omitted per the user's accounting decision, leaving 37 in-scope settings. **21 are confirmed working, 13 have implementation in the worktree awaiting Android CI verification, and three remain unimplemented** (about 57% confirmed complete). Passcode for edit/delete is represented by the current role/immutable-voucher policy. Discount during Payment is implemented through the Android payment flow and Worker ledger; its focused Worker coverage passes, while Android CI verification is pending.
- Implemented but awaiting Android CI: Count (display-only optional value with company-configurable label); Transaction-wise Discount (integer-paise allocation, GST recomputation, totals, offline queue metadata); Credit Note prefix; Sale Order, Purchase Order, Estimate, Proforma Invoice, Delivery Challan, Sale FA, and Payment-In prefixes; Show Profit while making Sale Invoice; and Link Payments to Invoices (editable FIFO proposal saved with each receipt/payout; unmatched value remains on-account). Business-order numbering uses additive unapplied migration `0080_business_order_numbering.sql`; Payment-In numbering uses additive unapplied migration `0081_party_receipt_numbering.sql`. Show Profit is admin-only, setting-gated, company-scoped, FIFO-costed, estimate-only, and does not post or mutate stock; service cost is excluded. Payment-In numbers are immutable, company/FY scoped, idempotent, and visible in the party ledger/report.
- Three settings remain unimplemented: Free Item quantity, Additional Charges, and Reverse Charge. Link Payments to Invoices has a Worker/API and Android form implementation in the worktree, pending Android CI. User-approved rule: propose FIFO for customer receipts and supplier payouts, allow edits, persist the selected mapping, and keep unallocated amounts on-account. Migration `0082_party_transaction_allocations.sql` is additive and unapplied; allocation rows are included in company export/restore, and legacy snapshots without the new dataset remain accepted. Several involve posting or tax behavior; follow `question_answered.md` and keep CA-dependent RCM rules/rates gated rather than guessing.
- **Open Compliance Question — Reverse Charge:** Confirm the current notified categories, statutory basis, effective dates, and applicability with a CA before seeding or enabling the RCM config. CBIC Circular 55th GSTC Services says commercial-property rent from an unregistered supplier to a registered recipient entered RCM from 10 Oct 2024 under Notification 09/2024-CTR, then composition taxpayers were excluded by Notification 07/2025-CTR. Reconcile this with the RCM list and Section 9(4) note in `question_answered.md`, and verify the 2026 notification entries there against current official notifications. [CBIC Circular 55th GSTC Services](https://cbic-gst.gov.in/pdf/Circular-55thGSTC-Services.pdf#page=6).
- Verification: `node --check worker/src/index.js` passed; focused ledger, party-ledger, and Worker-load suites passed **66/66**; full `npm run test:unit` passed **801/801**, including pretest checks (the first full run had one transient auth-legacy test-file load failure; its standalone rerun passed **15/15**, and the second full run passed); `git diff --check` passed; Android XML parsing passed. Server-backed `npm test` was attempted but failed because the local D1 schema is stale/inconsistent (`purchase_price_paise` missing); `npm run migrate:local` fails with `no such column: company_id`. Android tests/build cannot run locally because Java/Gradle are absent and the Android folder has no wrapper. Worker changes are uncommitted and not deployed; migrations `0080`, `0081`, `0082`, and `0083` are not applied.
- Current branch: `feat/p6-secure-onboarding`, HEAD `a680c57`; work is uncommitted and not pushed/released. Count label, discount toggles, and numbering prefixes use company settings. Migrations `0080`–`0083` are additive and unapplied; new document numbers apply to new business orders and receipts, while settlement allocation and discount evidence is stored beside new party transactions. Worker deploy and reviewed migration application are required before these changes work in production.
- Preserve all unrelated user artifacts and `instructions`; stage only explicitly reviewed files. The three remaining settings must be implemented and verified before closing this goal.

### Completed prior goal
- Home Add Transaction workflows: all 17 actions were implemented, verified, pushed, and released as Hisab `v1.1.54` on `feat/p6-secure-onboarding`.
- Verification for that release: Worker unit suite 792/792; Android CI run `49272817040` passed tests, signed APK assembly and artifact upload; release workflow `49273819838` passed signing, OTA publication and GitHub Release upload. Prior production state and release remain historical evidence, not completion of the current settings goal.

- Android release recovery: fixed the Kotlin shortcut/settings compile errors and corrected the active settings order to match its regression test. GitHub Android CI run 49149111809 passed unit tests, signed Release assembly, APK signing validation, and artifact upload. Stable release `v1.1.53` completed successfully in run 49149672207; the signed APK was published to GitHub Releases and OTA.
- Latest implementation slice: Worker sales now accept an optional pre/at-supply `invoice_discount_paise` and per-item `discount_paise`, allocate invoice discounts by taxable value with largest remainder, recompute GST per line before posting, and persist/print a display-only `display_count` with its optional label. New additive migration `0073_sale_line_display_and_discount.sql`; existing stock qty/FIFO still uses only `qty`. Regression checks: `node --check src/index.js`, `node --check src/gst.js`, `node --check src/bill.js`; focused API/GST checks passed 50/50; `npm run test:unit` passed 785/785. Android sale composer does not yet send these fields, so this is not end-to-end in the app. Other requested groups (promotional bundles, payment discounts, invoice payment allocation, charge lines, profit preview, RCM) remain incomplete; CA-check RCM rates/reporting and round-off treatment remain gated. No deploy/push/release.
- User answered `question.md` in `question_answered.md` (2026-12-13). First decisions applied in Android settings UI: removed the Transaction-wise Tax toggle (GST remains per line), and changed Passcode for edit/delete to explanatory Role-based status (no extra PIN; posted vouchers remain immutable). Added a catalog regression test. Full answer still needs implementation across bundle/free-item, Count, invoice discounts, settlement discounts, persisted invoice allocations, additional-charge lines, FIFO profit preview, and effective-dated RCM. Do not claim the four categories complete. The Worker baseline before these changes passed 779/779; Android unit tests/build cannot run locally (no Java/Gradle). No push/release.
- Follow-up action (2026-12-13): the pending options in Items Table, Taxes/Discount/Total, More Features, and GST now show a per-option explanation instead of a generic “Not available” message. Added a regression test for the accounting caveats. This is UI guidance only; no transaction/tax behavior changed. Android unit tests and build remain unrun because this machine has neither Java nor Gradle installed.
- Accounting research decision (2026-12-13): reviewed `Indian_Accounting_Guide_Navi.pdf` plus CBIC CGST Act section 15, Circular 92/11/2019-GST (including BOGO), Rule 138 e-way rules, and ICAI Ind AS 115 educational material. Decision for the four pending groups: retain GST as item/charge-line tax (no invoice-wide tax override); permit an invoice discount to affect taxable value only when it is a pre/at-supply discount recorded on that invoice, while post-supply discounts need a separate credit-note/ITC-reversal compliant flow; do not implement a generic free-item toggle because promotional bundles and no-consideration samples have different GST/ITC outcomes; do not guess what “Count” counts; treat additional charges as separately classified charge lines only after charge/account/tax mapping is defined; do not add a generic RCM switch because liability is notified-supply-specific and date/party dependent; payment-stage discount must not silently rewrite invoice GST; invoice allocation must remain ledger-backed (not a display-only toggle). No policy in the supplied guide establishes these missing account mappings/rounding/allocation details, and several changes affect posting, so these stay gated pending CA/product rules. Safe next work is limited to non-posting presentation/security features (for example, role-gated FIFO profit preview and descriptive transaction numbering), each checked against the existing server/ledger implementation first. Research sources: CBIC section 15 (https://cbic-gst.gov.in/hindi/CGST-bill-e.html), CBIC Circular 92/11/2019-GST (https://cbic-gst.gov.in/pdf/circular-cgst-92.pdf), E-Way Rule 138 (https://docs.ewaybillgst.gov.in/documents/EWBRules.pdf), ICAI Ind AS 115 educational material (https://www.icai.org/post/educational-material-on-indian-accounting-standard-ind-as-115-revenue-from-contracts-with-customers-17-08-2018). This is a recorded decision, not implementation of the four financial-setting groups.
- Latest transaction-settings batch contains six working settings: customer PO number, party credit terms/due-date snapshot, additional invoice notes, transportation notes, printed place of supply (using the already saved value), and optional externally issued e-way bill number. These are invoice metadata/display settings; no GST, stock, sale total, or voucher posting logic changed. D1 migrations `0071_sale_document_details.sql` and `0072_sale_eway_bill_number.sql` are drafted and unapplied; Android Room stores this metadata inside the existing offline-sale JSON field. `npm --prefix worker run test:unit` passes 779/779, including tenant/settings/bill regressions. Android compilation cannot run in this checkout: no Java runtime or Gradle wrapper. This is one six-setting batch; the user’s request for six batches remains incomplete. The next requested four groups are Items Table, Taxes/Discount/Total, More Transaction Features, and GST. Re-reviewed the only project accounting PDF at the user's request: it contains general double-entry, place-of-supply, reverse-charge, and e-way-threshold summaries, but no specific discount/free-item/additional-charge policy or effective-dated reverse-charge configuration. The guide itself directs readers to confirm current GST rules with a CA. “Count” semantics are also unspecified. No push, Worker deploy, or APK release performed.
- Transaction Settings follow-up batch (2026-12-13): implemented four additional non-posting settings: party name on printed bills; India-time timestamps on Home sales when enabled; company-scoped last-five sale-price lookup shown in item details; and HTML/plain-text bill sharing. Added API validation and preference round-trip assertions, bill rendering checks, recent-price route tests including cross-company denial, and updated the architecture map. `npm --prefix worker run test:unit` passes 776/776; `node --check worker/src/index.js`, `node --check worker/src/bill.js`, and targeted Worker tests pass. Android compilation could not run because this checkout has no Java runtime or Gradle wrapper. No migration, push, deployment, or APK release performed. Remaining screenshot options are still pending separate accounting/product decisions.

- Active follow-up (2026-12-13): user supplied a Vyapar transaction-settings screenshot and approved staged implementation. The full-height category screen lists all 40 options. Twenty-one are active: invoice numbering, inclusive/exclusive item rates, round-off, purchase-price visibility, camera barcode scanning, invoice time display, Terms & Conditions enable/disable, custom bill-footer text, cash-default behavior, full-screen invoice preview, party name on bills, Home transaction timestamps, last-five item sale prices, HTML/plain-text bill sharing, customer PO number, party payment terms/due date, additional invoice notes, transportation notes, printed saved place of supply, and e-way bill number capture/printing. `/shop` and `/settings` persist preferences; invoice metadata uses unapplied D1 migrations `0071` and `0072`, while offline Android sales already carry it in Room's metadata JSON. Nineteen screenshot options remain unavailable. Several need CA-approved accounting/tax behavior; the supplied guide says GST rates/rules change and asks readers to confirm against current notifications or a CA. Worker unit suite passes 779/779. Android compilation could not run: this checkout has no Gradle wrapper and Java is not installed. User asked for six batches; only one six-setting batch is completed so far. No push, Worker deployment, or release performed.

- Active user request (2026-12-13): replace Home Add Transaction's Sale-only redirect with a categorized chooser for 17 requested actions. Read `Indian_Accounting_Guide_Navi.pdf`: estimates/proformas/orders are non-posting; invoices/payments/returns post; asset sales remove book value and book gain/loss; P2P debits one party and credits another. Implemented the chooser and connected Sale Invoice, Pay In/Payout, Sale/Purchase Orders, Purchase Invoice, Purchase Return, Purchase Asset, Expense, and Other Income. Purchase invoices use selected supplier state and the existing GST engine, post stock/ledger atomically, have retry protection, and map credit purchases to Sundry Creditors. Purchase returns use the existing source-linked debit-note/FIFO posting route. Migration `0070_purchase_idempotency.sql` is drafted and unapplied. Remaining requested flows (sale return, delivery challan, estimate, proforma invoice, sale asset, journal and P2P) are visibly unavailable because the app/Worker lack those full routes; sale-return tax adjustment is explicitly guarded until original-sale GST evidence exists. Worker unit suite passed 771/771 and `node --check`/`git diff --check` pass. Android build could not run because Java is not installed in this environment. Migration not applied; no Worker deployment, push or release performed.

- Stable release: commit 4c77440 passed GitHub Android verification run 49015633279. Tag v1.1.48 completed signed APK build, GitHub Release, and OTA publish successfully in run 49016280855.
- A1 auth/report/Stock UI commit `1d73e34`, compile fix `957623d`, and release version commit `90887b7` are pushed to `feat/p6-secure-onboarding`. Android verification run #326 (`49023026630`) passed. Stable tag `v1.1.49` completed signed APK build, APK validation, GitHub Release publication, and OTA publication successfully in run `49023946644`. APK: `hisab-v1.1.49-release.apk`. Current user follow-up centers full-page login and 2FA content and adds a visible OTP convergence + verified-stamp animation. `git diff --check` and auth resource XML validation pass; GitHub Android verification run `49026719425` passed for commit `785c4c6`. Stable tag `v1.1.50` passed signed APK build, APK validation, GitHub Release publication, and OTA publication in workflow run `49027290136`. The published asset is `hisab-v1.1.50-release.apk`: https://github.com/saikatx21/hisab/releases/tag/v1.1.50. Preserve unrelated dirty and untracked workspace files.

- Scope update (2026-12-12): user marked F-01, F-02, F-40, F-50, and F-60 Not Needed. `docs/AI_IMPLEMENTATION_AUDIT.md` now records 36 Exists, 25 Partial, 0 Missing, and 5 Not Needed; historical entries below retain their original counts from the time they were recorded.

- Approved long-idle session recovery (2026-12-12): commit `da61820` is pushed to `feat/p6-secure-onboarding`. Migration 0069 stores only hashes of rotating refresh credentials; the Worker issues them on named-user sessions and `POST /auth/token/refresh` rotates access/refresh tokens with active-user, revoked-session, expiry and 60-second lost-response-grace checks. Android stores the refresh credential inside the Keystore-encrypted session and rotates after device unlock/foreground; still-valid legacy sessions obtain their first refresh credential from `/auth/refresh`. Auth regressions pass 89/89 and the full Worker suite passes 770/770. GitHub Android verification run #320 (`48985440122`) failed with only the generic annotation “Process completed with exit code 1”; the run logs endpoint returns HTTP 403 (admin rights required), so the cause is unknown. Migration has not been applied remotely; production deployment is not authorized. A session already expired before refresh credentials were issued needs one sign-in after the updated Worker/app are available.

- F-97 Stock adjustment exception recovery (2026-12-12): commit `c4d3d54` is pushed. An unexpected exception from `PosApi.addStockAdjustment` now enters the existing uncertain-network retry path and retains the idempotency key; cancellation still propagates. Added regression tests for both. `git diff --check` passes. GitHub Android run #321 (`48986288583`) also failed with the generic exit-code annotation; its detailed log download requires repository-owner authentication. Local Java/Gradle are unavailable. Keep this unverified until the current Android error is diagnosed and CI passes.

- Earlier CI archive clarification (2026-12-12): logs_128980376710.zip belongs to the v1.1.43 release tag (Dec 6), not the latest branch build. It reports old Kotlin errors that are absent from the current source. Latest branch run 48967520704 remains failed with a generic annotation; its detailed log endpoint returns HTTP 403. Do not guess at a fix from the old archive.

- Inactive stock items (2026-12-12): explicit `DELETE /items/:id` soft-inactivation now allows positive FIFO stock. The sellable catalogue omits it; admin `/items?all=1` and `/reports/stock` retain quantity and carrying value. Focused in-memory Worker HTTP regression and full `npm run test:unit` pass (768/768). It also rejects direct sale by inactive item ID. No ledger/schema changes. The legacy `api.test.js` suite could not initialize because local D1 is unmigrated. Commit `39be09b` was verified on `origin/feat/p6-secure-onboarding`.

- F-97 bulk item availability partial-failure recovery (2026-12-12): added `BulkItemMutationPolicy` and used it for batches of activate/deactivate/delete writes. An ordinary exception from one item now becomes that row's failed outcome; sibling outcomes are still collected and the UI can report partial completion. Coroutine cancellation still propagates. `BulkItemMutationPolicyTest` covers sibling success after one thrown mutation and cancellation propagation. No API, ledger, or schema change. Android unit test/build verification is pending; local Gradle/wrapper is unavailable.

- Verification of commit `4ad5a8e`: GitHub Android workflow run `48965991499` failed in its combined Android test/release-build step. The public check annotation is generic; fetching the detailed log requires repository-owner authentication. The artifact is 106 KB, not a usable APK. Asked the user for the run log; diagnose before treating this commit as verified.

- F-97 created-item photo upload recovery (2026-12-12): image decoding and upload exceptions are converted into the existing visible failure message without crashing the fragment. After R2 accepts the image, a Room image-key write failure offers indefinite Retry for the local write only, avoiding another upload. `ItemPhotoCachePolicyTest` covers success, recoverable failure, and cancellation propagation. No API, ledger, or schema change. Android verification pending.

- Open defect: concurrent duplicate item imports can each compute the same stale stock delta. Reproduction in `worker/test/bulk-import-http.test.js` expects target 5 but observed 8 after two 2→5 imports; test fixture serializes `DB.batch()` transactions to model D1 writes. Fix requires ledger-posting concurrency control and additive D1 schema; approval pending. The race was reproduced with a serialized-batch test harness; the failing draft is not left in the default suite while approval is pending. Restore focused coverage when the fix is approved.

- Bulk item import retry audit (2026-12-12): `worker/test/bulk-import-http.test.js` now simulates losing the response after an existing-item stock reconciliation commits and uploading the same sheet again. The retry reports unchanged, keeps the target quantity, adds no second adjustment, and leaves voucher debits equal to credits. Targeted Worker test passes 37/37. This proves sequential retries; concurrent duplicate imports and Android process-death recovery remain unverified. No code behavior changed; audit remains 36 Exists / 29 Partial / 1 Missing.

- Stock adjustment retry safety (2026-12-12): an ambiguous network result retains the original adjustment request/key by company, signed-in session and item in the Stock fragment; reopening the dialog restores the original details, changed details are blocked, and the Post button is disabled while a request is in flight. The Worker returns the prior adjustment for the same `client_ref`. Added `StockAdjustmentRetryPolicyTest`. Worker `stock-adjustments-http.test.js` passed 11/11. Commit `3ab8ab5` initially failed Android CI `48961087527` due to a missing brace in the `NetworkError` `when` branch; follow-up `e0fe961` fixed it. Android CI `48961707770` passed unit tests, signed Release assembly, API-token and APK-signature checks, and artifact upload (`hisab-315-signed-release`, 3,688,482 bytes). This is a branch verification artifact, not a stable production release or OTA publication. `git diff --check` and Android string XML parse pass. Local WSL has Java 17 but no Gradle installation or Android wrapper. Retry details remain in-memory and do not survive Android process death.
- F-97 retry recovery after dialog reopen (2026-12-12): commit `91f9cc2` retains an ambiguous stock-adjustment request by company/session/item for the Stock fragment lifetime and restores its original direction, quantity, reason, and cost when the dialog is reopened. Android CI `48962408141` passed unit tests, signed Release assembly, API-token/APK-signature checks and artifact upload (`hisab-316-signed-release`, 3,688,921 bytes). Branch artifact only; retry data remains in-memory and is lost if Android kills the process. No schema, Worker, or journal behavior changed.
- Long-idle fingerprint renewal remains open: foreground/device-unlock refresh can extend only an unexpired 30-day access session. Supporting expiry-safe renewal requires a rotating refresh credential and additive D1 migration; no such change is made pending the explicit auth-storage/schema approval requested from the user.

- F-97 Item photo upload scope and cache recovery (2026-12-12): commit `d2e353f` carries the company/login identity from picker launch through image processing, server upload and local image-key caching, then discards stale results after a tenant/session switch. If the R2 upload succeeds but the Room key write fails, the app reports the partial success and offers Retry for the local cache write without uploading the image again. `ItemDetailsPolicyTest` covers company/session invalidation. GitHub Android CI run `48959630792` passed unit tests, signed Release assembly, API-token and APK-signature checks, and artifact upload (`hisab-313-signed-release`, 3,686,201 bytes). Branch verification artifact only; no stable release/OTA or schema/API change.

- F-97 Dashboard report snapshot integrity (2026-12-12): commit `4a71de2` validates each Dashboard endpoint payload before Room replacement or rendering. Invalid snapshots are ignored, a malformed refresh preserves valid cached data and exposes Retry, and valid empty report arrays remain accepted. `DashboardReportPayloadPolicyTest` covers required fields, malformed rows, safe integer values, optional feeds, empty data, and unknown routes; Worker response shapes were reviewed in `reports.js` and `index.js`. GitHub Android CI run `48957082376` passed unit tests, signed Release assembly, API-token and APK signature checks, and artifact upload (`hisab-310-signed-release`, 3,684,601 bytes). This is a branch verification artifact, not a stable production release or OTA publication. No ledger, Worker, schema, or posting change. Audit remains 36 Exists / 29 Partial / 1 Missing.

- F-97 Item Details location guard (2026-12-12): commit `a81d952` treats unreadable or invalid local pending-sale counts as unavailable before opening the godown picker, with persistent Retry; a readable non-empty queue still blocks location switching. `ItemDetailsPolicyTest` covers clear, pending, missing and invalid queue counts. GitHub Android CI run `48957958107` passed unit tests, signed Release assembly, API-token/APK validation and artifact upload (`hisab-311-signed-release`, 3,685,515 bytes). Branch verification artifact only; no stable release/OTA. No accounting, Worker or schema change.
- F-97 Stock godown queue recovery (2026-12-12): commit `cbd407c` now fails closed with a persistent Retry when Room cannot confirm the offline-sale queue before showing location stock; the background location refresh also reports a retry action if its queue/snapshot read fails. Existing pending-sale guard remains. `StockCatalogRefreshPolicyTest` covers clear, pending, unavailable and invalid counts. GitHub Android CI run `48958569804` passed unit tests, signed Release assembly, API-token/APK validation and artifact upload (`hisab-312-signed-release`, 3,685,878 bytes). Branch artifact only; no stable release/OTA. No accounting, Worker or schema change.
- F-97 Home debtor/creditor payload integrity (2026-12-12): commit `7beb073` rejects incomplete, duplicate-ID, non-integer, or unsafe balance rows instead of turning them into zero or caching partial data. Negative balances and a valid empty party list remain accepted. Failed reads retain the valid paired cache and expose Retry. `HomePartyBalancePayloadPolicyTest` covers incomplete/duplicate/invalid IDs, negative values, empty rows, and exact safe JSON integers. Android CI `48955144579` passed unit tests, signed Release assembly, token/API validation, APK signature validation, and artifact upload (`hisab-309-signed-release`). Branch verification artifact only; the audit remains 36 Exists / 29 Partial / 1 Missing with no stable release.

- **Next action:** Diagnose and correct the Android CI failure for `4ad5a8e` from the user-provided run log, then verify both Stock recovery changes in CI. Continue the remaining F-97 Stock mutation audit afterward. Audit totals remain 36 Exists / 29 Partial / 1 Missing; defer stable production release until the full 66-feature audit is complete.

- F-97 Home transaction feeds (2026-12-12): commit `5d5cf14` validates each Home report envelope, retains valid cached feeds per endpoint, avoids overwriting snapshots with malformed payloads, and shows Retry when any source refresh fails; valid empty arrays remain successful. Worker response shapes were checked against `worker/src/reports.js` and `worker/src/index.js`. Android CI run `48954316584` passed unit tests, signed Release assembly, API-token validation, APK signature validation, and artifact upload. Branch artifact only; full audit remains 36 Exists / 29 Partial / 1 Missing, no stable release.

- F-97 Home transaction refresh handling (2026-12-12): malformed Sales Register payloads are distinct from a valid empty result; failed refreshes retain loaded rows and offer Retry. Commits 54cb67f and 99fc9c1 passed Android CI #303 and #304. Commit b2804a1 added cached-party retention and retry feedback; CI #305 exposed an incorrect generic type in its exception fallback. Commit 7df1a11 corrected that type and directly refreshes the active Worker session after a successful device-credential result in both MainActivity and ShellActivity. GitHub Android CI run 48951786080 passed unit tests, signed Release assembly, API-token authentication, APK signature validation and artifact upload. Local Android Gradle tests remain blocked by Windows failing to delete its Kotlin compile cache. Session refresh extends the existing bearer session by 30 days; expired/revoked sessions still require sign-in. Audit remains 36 Exists / 29 Partial / 1 Missing; no ledger/API/schema behavior changed, and this branch artifact is not a stable release.

- F-07 Books report refresh recovery (2026-12-12): `BooksFragment` now parses a server report before saving/rendering it. Malformed refresh data preserves the valid cached report and shows Retry. Commit 947730b passed GitHub Android CI run 48952525620, including unit tests, signed branch build, token/signature validation, and artifact upload. F-07 remains Partial pending the remaining screen-by-screen recovery audit; no ledger/API changes.

- Session renewal foreground follow-up: Android now attempts `/auth/refresh` when the app resumes, which also covers the device-level fingerprint unlock path where Hisab receives no biometric activity result. Successful refreshes are throttled to 12 hours; failed attempts retry after one minute. Expired/revoked sessions still require sign-in. Added `SessionRefreshPolicyTest`; Worker auth tests pass 26/26; GitHub Android verification run 302 passed for commit `c8dfe88`. No schema or auth lifetime change.
- F-97 Home sync status follow-up (2026-12-12): the Home queue icon now visibly distinguishes clear, waiting, rejected, and unreadable local queue states using existing theme-aware semantic colors; its accessibility label announces the same state and count. Added `HomeSyncStatusPolicyTest` for null/invalid reads and the state precedence/count rules. `git diff --check` passes. Local Android compilation/tests cannot run here (no Java or Gradle); queue CI verification is the next gate. No Worker, ledger, schema, or migration change.

- Worker authentication was expiring every login after 12 hours. `worker/src/userauth.js` now issues 30-day sessions; a regression test proves validity at day 20 and expiry after day 30. Focused auth tests pass 24/24; Worker unit suite passes 765/765; syntax and scoped whitespace checks pass. No migration or response-shape change.
- Commit `a686b5d` is pushed to `feat/p6-secure-onboarding`. Wrangler dry-run passed; production `pos-api` deployment version `06e05f39-f2df-42b0-bcbe-df9c706d7c00` is live. Anonymous `/auth/me` correctly returns 401. No migration or APK update.
- Old sessions retain their stored 12-hour expiration, so sign in once after deployment to receive a new session. New sessions expire 30 days after sign-in, whether active or idle.
- Device-unlock renewal follow-up (2026-12-12): successful Android device credential unlock now triggers `POST /auth/refresh`; the Worker extends the still-valid named-user session by 30 days, with no token or schema change. Expired, revoked, disabled-user, and legacy sessions are rejected. Focused auth tests pass 26/26; full Worker unit suite passes 767/767; both Worker syntax checks and `git diff --check` pass. Commit `c3a1280` is pushed to `feat/p6-secure-onboarding`. Wrangler dry-run passed; production `pos-api` deploy version `03255920-ef0f-463f-aecc-d2ccdda5c61c` is live, and anonymous `POST /auth/refresh` returned expected 401. Authenticated live refresh cannot be checked without a user session token. Android CI run `48872280855` passed Android tests, signed branch APK assembly/signature validation and artifact upload. Artifact `hisab-300-signed-release` is 3.5 MB, SHA-256 `35b22176c52de61298fe63c400fab51d6bd70351d1d7d4b1b36059262e57e63f`; it is not a stable release or OTA publication. Local Java/Gradle/wrapper are unavailable. The Home debit-note slice was separately committed as `662bb5e`; CI run `48869831636` also passed.
- Branch is `feat/p6-secure-onboarding`; preserve unrelated user files and stage only reviewed paths.
- Full audit remains 36 Exists / 29 Partial / 1 Missing. Stable release remains deferred until all 66 prompt items are implemented and verified.

- F-14 open sale-order Home feed (commit `5f1de64`, nullable-status fix `cade094`, docs `2f0c16a`, 2026-12-10): Home fetches/caches company-scoped open sale orders, displays `SO : Open · Pre-Tax`, and opens the Order Transaction Report. Android CI run `48538928070` passed. Payout/payin remain unrepresented because saved party-level receipts/payments are not reliably attributable to individual documents; a status/allocation-rule clarification has been requested. F-14 stays Partial.
- F-14 Home invoice status follow-up (commit 2086907, 2026-12-10): Home distinguishes unpaid, partially paid, partially credited, fully credited and paid sales invoices. Receipts remain separate from debtor-crediting credit notes. Focused party-ledger tests pass 21/21; Worker unit tests pass 762/762. Android verification #260 (48535668670) passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload. Local Android build is unavailable without Java. F-14 stays Partial.
- F-13 invoice settlement status (commit aec6762, 2026-12-10): added company-scoped GET /reports/party-invoice-balances with India business-date filtering, source-linked debtor-credit-note handling, and FIFO receipt allocation. Home fetches and caches the report beside the Sales Register and labels credit sales Paid, Credited, Outstanding, or unavailable. Focused party-ledger tests pass 21/21; Worker unit tests pass 762/762. Android verification run #259 (48533850958) passed unit tests, signed Release assembly, API-token check, APK signature validation, and artifact upload. Local Android build remains unavailable (Java is not installed). No posting logic or schema changed; F-13 remains Partial.
- Party balance credit-note reconciliation (commit `2d5f1b4`, 2026-12-10): party ledger and `/reports/party-balances` now include credit notes whose saved refund mode posts against Sundry Debtors; cash/bank refunds are excluded. Added a regression test that checks the ledger and report, rejects cross-company impact, and verifies cash refunds do not reduce receivables. Focused party ledger tests pass 20/20; `npm run test:unit` passes 761/761. Android CI #258 (`48530136819`) passed unit tests, signed Release assembly, token validation, APK signature validation and artifact upload. No migration or journal posting changed.
- F-13 transaction-card status slice (commit `fafbf3f`, 2026-12-10): Home presents saved non-credit payment modes as `Paid At Sale` and credit sales as `Credit Sale · Receipt Status Unavailable`; receipt allocation and invoice balances are not inferred. `HomeTransactionActionPolicyTest` covers supported modes, unknown modes, and non-sale documents. `git diff --check` and duplicate Android string-ID scan pass. Android CI run `48526541353` (#257) passed unit tests, signed Release assembly, token validation, APK signature validation, and artifact upload. Local Android execution remains unavailable because Java/Gradle are not installed.
- Current verification and deployment state (2026-12-10): `npm run test:unit` passes 762/762 from `worker/`. Read-only `wrangler d1 migrations list pos --remote` reports 0054–0068 unapplied. No production migrations were applied; D1-backed feature rows remain Partial until the reviewed migrations are deployed and the live paths are verified.
- F-95 Title Case audit completed: reviewed all five Android string-resource XML files, 104 Android XML files for inline `text`/`hint`/`contentDescription`/`title`, and direct Kotlin UI-text calls. No nonconforming static labels remain beyond brand/shorthand; server-owned auth/company-delete messages are normalized and regression tested. Party/item master names and import details retain original spelling. CI #256 passed unit tests and signed Release checks; F-95 status is now Exists.
- Android CI run 48519734376 (#255, commit 2b0a252) passed after importing `com.example.pos.net.PosApi` in `SuspendFallbackPolicyTest.kt`; unit tests, signed Release assembly, API-token validation, APK signature validation, and artifact upload all succeeded. Local Gradle execution remains unavailable (no wrapper, Java, or Android SDK).
- F-97 More profile-read follow-up (commit aaece15): a null company profile response now exposes the existing Retry action, matching thrown-read behavior. Android CI run 48514251001 (#253) passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- F-97 More company profile/contact recovery (commit 81d575d): profile and contact reads now fail independently, stale company/login/session responses are discarded, and a failed read exposes Retry while retaining any successful sibling value. `SuspendFallbackPolicyTest` covers the profile-failure/contact-success path and cancellation behavior. Android CI run 48513065391 (#252) passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- F-95 authentication status copy: sign-in, signup and verification server-owned validation messages use the shared Title Case formatter at five UI surfaces; added acronym/digit regression assertions. Party/item names and import details are unchanged. `git diff --check` passes; local Android tests cannot run because Java/Gradle are unavailable. Android CI run #251 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- Worker suite verification (2026-12-10, HEAD ef41e0a): `npm run test:unit` passed 760/760 locally. Android run 48508708725 passed unit tests, signed Release assembly, API-token validation, APK signature validation, and artifact upload.
- F-55 cheque regression sweep (2026-12-10): `cd worker; node --test test/ledger.test.js test/cheques.test.js test/cheques-http.test.js` passed 40/40, including the prior failing cheque control-account case, tenant isolation, source-writer coverage, encryption, and one-time clearing. Android branch CI 48506951852 also passed signed Release assembly and unit tests. Production D1 migrations and on-device verification remain pending.
- F-95 dynamic display audit: source review confirmed the company profile name is already passed through `displayName()` before display and the saved default location uses `displayName()` in its existing fallback chain; no additional normalization was needed. An attempted duplicate call was reverted in commit c849967. The broader dynamic status/error copy audit remains open.
- F-95 cheque bank-name input (commit 74c7b0c): apply the shared Title Case-on-blur formatter and preserve common Indian bank acronyms (SBI, HDFC, ICICI, IDFC, RBI); added a formatter regression test. This closes the cheque bank-name input gap only; the app-wide F-95 copy audit remains open. `git diff --check` passed; Android CI run 48506951852 passed unit tests, signed Release assembly, API-token check, APK signature validation, and artifact upload.
# POS Hybrid — Development Progress Tracker

- F-97 bank-account list recovery (2026-12-10): account and payment-link reads run independently; the directory remains visible if only the optional UPI/card-link read fails. CI runs 48490866884 and 48492437977 exposed two assertions requiring exact CancellationException object identity; 312 other Android tests passed each time. Commit 358d7ae changed the tests to assert CancellationException propagation rather than object identity. Android run 48493050887 passed all 314 unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending; no local Java/Gradle/wrapper is available.

## Current resume card — AI implementation prompt feature audit and rollout — 2026-12-12

- F-97 cancellation sweep (2026-12-12): reviewed Android production `Exception` handlers across POS, sync workers, Shell/list loaders and support policies. Coroutine handlers rethrow cancellation directly or through a tested policy. Remaining broad catches are synchronous crypto/intent code or OkHttp callback error delivery, not coroutine cancellation handlers. No additional code change was indicated. F-97 remains Partial pending full screen-state and on-device review.
- Latest verified F-97 slice: POS server-catalogue refresh now propagates lifecycle cancellation instead of displaying a false offline failure. `CatalogLoadFailurePolicyTest` covers cancellation propagation. Commit `6b9d886`; GitHub Android CI run `48859033934` passed unit tests, signed branch APK assembly, API-token check, APK validation and artifact upload. Branch artifact only; no production release/OTA. No ledger/API/schema change; audit remains 36 Exists / 29 Partial / 1 Missing.
- Verified F-97 slice: UPI/card bank-payment-link updates are gated to the active admin/company/login captured with the account list; stale scope is checked before dispatch and after response. `BankAccountDisplayPolicyTest` covers role, company and session changes. Commit `6d193fe`; GitHub Android CI run `48857479973` passed. Branch artifact only; no production release/OTA. No accounting or schema change; audit remains 36 Exists / 29 Partial / 1 Missing.
- Latest verified F-97 slice: Recycle Bin party restores now require the active admin company/login captured when the list loaded. The action rechecks before sending and discards stale outcomes. `CustomerLookupPolicyTest` covers signed-out, non-admin, company-switch and login-switch cases. Commit `85ff2ca`; GitHub Android CI run `48855849435` passed unit tests, signed branch APK assembly, API-token check, APK validation and artifact upload. This is not a production release or OTA update. No ledger/API/schema change; audit remains 36 Exists / 29 Partial / 1 Missing.
- Latest verified F-97 slice: Company Backup export now treats unreadable local queued/failed-sale counts as an explicit blocking error with Retry; a failed Room read cannot crash the export flow or be mistaken for an empty queue. The cancellation-safe capture preserves lifecycle cancellation. `CompanyExportPolicyTest` covers unavailable counts. Commit `b83e626`; GitHub Android CI run `48854280097` passed unit tests, signed branch APK assembly, API-token check, APK signature validation and artifact upload. Branch artifact only; no production release or OTA update. Existing export eligibility rules unchanged; audit remains 36 Exists / 29 Partial / 1 Missing.
- Latest verified F-97 slice: Bank account directory responses are fenced to the company and login captured before loading; stale account/payment-link results are discarded and the directory reloads if either scope changes in flight. `BankAccountDisplayPolicyTest` covers matching scope and company/login switches. Commit `a4394f0`; GitHub Android CI run `48852977912` passed unit tests, signed branch APK assembly, API-token check, APK signature validation and artifact upload. This is a branch artifact only, not a production release or OTA update. No API, schema, ledger or posting change; audit remains 36 Exists / 29 Partial / 1 Missing.
- Latest verified F-97 slice: Local Sales Queue pending/failed reads recover independently, showing persistent Refresh feedback on an ordinary failure without changing queue rows; cancellation propagates. `SyncQueueLoadPolicyTest` covers success and both failure directions. Commit `2dba8d0` fixes explicit Kotlin result types in those tests; GitHub Android CI run `48844800298` passed unit tests and signed Release assembly in 4m20s and uploaded one branch artifact. This is not a stable release or OTA publication. No ledger or schema change.
- Next: continue the F-97 empty/loading/error and scope-safety audit on the remaining Android lists/actions. Inspect the next concrete path, add a focused regression test, and verify with Android CI. Keep the audit at 36 Exists / 29 Partial / 1 Missing until feature-level criteria are met; defer stable production release until the complete 66-feature objective is satisfied.

- F-97 POS local catalogue recovery (commit `fb67625`, 2026-12-11): ordinary Room/scope-read failures now clear any prior-scope in-memory catalogue, preserve cart lines, disable charging until a server refresh, and show a visible Refresh retry message; cancellation propagates. `CatalogLoadFailurePolicyTest` covers ordinary failure and cancellation. GitHub Android CI run `48837570570` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload (`hisab-290-signed-release`, 3,665,237 bytes). Branch artifact only; stable release/OTA is not created. No posting or schema changes; audit remains 36 Exists / 29 Partial / 1 Missing.

- F-97 background-worker recovery (commit `e22ec9a`, 2026-12-11): `SyncWorker` and `ReportRefreshWorker` share a cancellation-safe retry policy. Unexpected ordinary database/cache failures request WorkManager retry, while cancellation propagates and existing API retry/permanent-rejection behavior remains unchanged. `WorkerRetryPolicyTest` covers success, ordinary failure and cancellation. GitHub Android CI run `48835117031` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload (`hisab-289-signed-release`, 3,663,802 bytes). Branch artifact only; no stable release or OTA publication. No ledger posting, API or schema changes; audit remains 36 Exists / 29 Partial / 1 Missing.


- F-97 periodic report-refresh recovery (commit `8e8eea5`, 2026-12-11): unexpected database/cache exceptions request WorkManager retry while `CancellationException` propagates; existing HTTP fetch retry behavior remains unchanged. `ReportRefreshWorkPolicyTest` covers success, ordinary failure and cancellation. GitHub Android CI run `48833146722` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload (`hisab-288-signed-release`, 3,663,591 bytes). This is a branch artifact only, not a stable GitHub Release or OTA publication. No API, schema or accounting changes; audit remains 36 Exists / 29 Partial / 1 Missing.
- F-13 Home Other Income cards (commit `3ddf3ac`, 2026-12-10): Home fetches/caches the existing company-scoped Other Income register beside Expenses and other transactions, presents saved date/amount/mode/narration/reference, and opens the existing register. Action-policy regression coverage added. No Worker/API, schema, accounting or posting changes. `git diff --check` passed; GitHub Android CI run `48651082562` passed unit tests, signed Release assembly, API-token check, signature validation and artifact upload. F-13 remains Partial; total remains 36 Exists / 29 Partial / 1 Missing.
- F-13 Home expense cards (commit `2409f3a`, 2026-12-10): Home fetches/caches the existing company-scoped expense register beside its other Home requests, presents saved category/date/amount/payment mode, and opens Expense Transactions. Action policy regression coverage added. No API, schema, accounting or posting change. `git diff --check` passed; GitHub Android run `48647593607` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload (`hisab-285-signed-release`, 3,660,022 bytes). Local Java/Gradle are unavailable. F-13 remains Partial; total remains 36 Exists / 29 Partial / 1 Missing.
- Latest verified slice: Home credit-purchase status clarity (commit `f759636`). Credit purchases with missing FIFO allocation/status now say Settlement Unavailable and do not display an inferred balance. Android CI run `48632379686` passed Android unit tests and signed branch build. No ledger, report API or posting behavior changed; F-14 remains Partial because unlinked payouts cannot safely settle unlinked credit purchases.
- Previous verified slice: Home transaction amount clarity (commit `e3a3f91`). Cards label Total and show Balance or Unused only when a saved status/report provides a reliable value; unknown amounts remain hidden. Android CI run `48628571513` passed Android unit tests and signed branch build. F-13 remains Partial because not every transaction type has a complete source-linked Home card/action.
- Next action: continue from the supported Partial/Missing rows in `docs/AI_IMPLEMENTATION_AUDIT.md`. Keep Android as the only client scope; preserve app core logic and all approved behavior. Do not publish a stable APK until the full prompt audit is complete and rechecked. Audit remains 36 Exists / 29 Partial / 1 Missing.
- Previous verified slice: item edit responsiveness and scope safety (commit `3121b14`). The item detail read is reused to open Edit Item without a second API round trip when its company/login snapshot is still current; item edit and active-state results are discarded after a scope change. Android CI run `48611871204` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload; PR-only debug assembly was skipped for this branch event.
- Previous verified slice: party write-flow company/login fencing (commit `9872074`). Party import preview, confirmation, result and cache refresh remain bound to the initiating company/login; receipt/payment results are ignored after a scope change. CI run `48609150619` passed.
- Previous verified slice: party editor responsiveness and scope safety (commit `6b50f33`); the editor opens before optional group choices load, and edit/deactivate results are discarded after dialog dismissal or company/login change. CI run `48607321203` passed.
- Earlier verified slice: party editor response-time improvement (commit `96b8cd0`); immediate dialog and asynchronous optional group lookup. Android CI run `48603382594` passed.
- Previous verified slice: F-07 Stock refresh responsiveness (commit `8b894ee`); All Godowns renders the catalogue before optional location stock completes, while a selected godown waits for fresh location quantities. Run `48600712003` had successful steps but its run summary stayed `in_progress`.
- Release/OTA note: stable `v1.1.47` is published. Tag workflow `48648856507` passed Android unit tests, signed APK assembly/signature validation, OTA publication, GitHub Release upload and artifact upload. APK: https://github.com/saikatx21/hisab/releases/download/v1.1.47/hisab-v1.1.47-release.apk (5,056,912 bytes; SHA-256 `252f918202e1222327b4d9934cb06f7b000c395656f46b501f5296db4b793b2a`). This release includes the Home expense-card slice from `2409f3a`. Branch verification artifacts do not create releases or update OTA. The Android app prompts only when the authenticated Worker manifest version code exceeds the installed version. Preserve unrelated worktree changes.

- F-14 supplier payout FIFO and Home purchase statuses (commit ab8a905, compile fix 9b41285): customer receipt and supplier payout usage is reported FIFO against eligible linked invoices/purchases; Home shows purchase settlement status and due where supported. node --check worker/src/reports.js, focused Worker tests 22/22, and full Worker unit suite 763/763 passed. Android CI run 48551802228 exposed nullable purchase rows in Home sorting; 9b41285 filters invalid rows, and run 48553524933 passed Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. F-14 remains Partial because unlinked credit purchases cannot be safely attributed to a party payout. The next dashboard slice is recorded below.


- **Resumed F-14 FIFO settlement continuation (2026-12-10):** the user resumed the paused 66-feature Android goal and asked to keep pace. The Worker party-invoice-balance report now exposes supplier payout usage against linked credit purchases FIFO, including partly used and unused overpayments; Home combines purchase-register rows with server settlement status. Verification: `node --check src/reports.js`; `cd worker && node --test test/party-ledger-http.test.js` (22/22); `cd worker && npm run test:unit` (763/763); targeted `git diff --check` passed. Android verification remains pending because `android/gradlew` and system Gradle are absent. F-14 remains Partial because unlinked credit purchases cannot be safely matched to payouts. No Worker deploy, migration, stable release, commit or push in this continuation yet.

- F-97 Item Details recovery/scope (2026-12-10): thrown live inventory reads now reach the existing Retry feedback; live inventory and stock movement reports are discarded if company/login changes. Android run 48504494506 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 Party balance drill-down scope (2026-12-10): balance report responses are now fenced by captured company and login IDs; the existing retry state remains unchanged. Android run 48503179322 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 Party Details statement scope (2026-12-10): the server ledger response is now fenced by captured company and login IDs with the existing CustomerLookupPolicy; thrown errors still use the visible retry state. Android run 48502246609 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 Global Search party scope (2026-12-10): party cache is invalidated when company/login scope changes, and stale success/error responses are discarded through the existing tested CustomerLookupPolicy. Android run 48501081278 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 party directory refresh (2026-12-10): thrown API reads now use the cached-party failure state; response application is fenced by company cache scope and login. Existing `SuspendFallbackPolicyTest` and `CustomerLookupPolicyTest` cover failure/cancellation and tenant/login comparisons. Android run 48499769728 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 Books report refresh (2026-12-10): thrown report-fetch failures now enter the existing cached-snapshot/Retry path instead of escaping the coroutine; lifecycle cancellation remains propagated by `SuspendFallbackPolicy`. Android run 48498004260 passed Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.

- F-97 Books PDF profile read (2026-12-10): optional company-profile fetch for PDF attribution now maps thrown failures to the existing no-company-name fallback, propagates cancellation, and discards responses if the company/login scope changed. Android run 48497378233 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 bank-account transaction history (2026-12-10): thrown read failures now map to the existing visible Retry state; cancellation still propagates, and the loading guard resets in `finally`. `BankAccountTransactionsLoadPolicyTest` covers successful rows, empty rows, thrown failures, and cancellation. Android CI run 48494753360 failed during test compilation because the empty-list test lambda lacked an explicit String type. The test now specifies `emptyList<String>()`; Android run 48496083304 passed Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification remains pending.

- F-97 bank-account list recovery (2026-12-10): account and payment-link reads now run independently through `SuspendFallbackPolicy.captureBoth`; an ordinary UPI/card-link failure leaves the account list visible and offers the existing Retry row. Regression tests cover the sibling failure and cancellation. Android verification is pending.

- F-97 cheque register independent read recovery (2026-12-10): cheque-list and bank-account reads now fail independently, keeping loaded cheques visible if only the bank lookup fails. Added policy tests for both failure directions and cancellation. Source review is complete and `git diff --check` passes. Android run `48489577805` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. It is a branch verification artifact; on-device runtime verification remains pending.

- F-97 cheque-clear write recovery (2026-12-10): added a cancellation-safe request policy so an unexpected thrown error from cheque clearance reaches the existing network-error feedback. The write is not automatically retried. Added tests for one-call failure mapping and cancellation propagation; source diff check passes. Android run `48399420824` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- F-95 inline dialog buttons (2026-12-10): moved Apply, Clear and Continue into Title Case resources and switched the dialogs to those IDs; Cancel now uses the shared resource. All Android values XML files parse with no duplicate string IDs, the focused hardcoded-button scan is clean, and git diff --check passes. Android run `48397920151` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.

- F-95 resource coverage follow-up (2026-12-10): 138 Dashboard/Party/Services resources were moved to Title Case; placeholders and saved party/item spellings are preserved. XML/duplicate-ID scans and diff check pass; LLP acronym regression is covered. Android run 48396766230 passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. Dynamic/form copy audit remains open.
- F-51 Cash In-Hand menu destination (2026-12-10): More now opens the existing Cash Book report directly from the Cash, Bank & Assets section, using the same signed-in admin visibility as the adjacent finance entries. Android run `48395630232` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. On-device verification and live D1 migrations remain pending.
- F-95 static fallback copy (2026-12-10): the company-switch rejection fallback now uses Title Case. A Kotlin UI-literal scan found no other static text beyond this fallback; other matches were dynamic values or string-resource references. `git diff --check` passes; Android run `48393833547` passed unit tests and signed Release assembly.
- F-95 title-case exception corrections (2026-12-10): the pin action remains “Pin Report” and plural markers stay lowercase in `Sale(s)`; XML parsing and exact resource assertions pass. Android run `48392823232` passed unit tests and signed Release assembly.
- F-95 Android string-resource pass (2026-12-10): 308 English resources now use Title Case; format placeholders, acronyms and mixed-case brands are preserved, and party/item placeholder values retain exact spelling. `strings.xml` parses, the conversion is idempotent, 102 formatted resources retain their placeholders, and `git diff --check` passes. The initial two-label slice passed Android run `48390738697`; the broader pass passed unit tests and signed Release assembly in run `48391678981`.
- F-44/F-97 stock CSV export recovery (2026-12-10): thrown report fetch or parse failures now return through visible export error feedback with Retry, and the action is re-enabled after success, failure, or cancellation. Added policy tests for success, missing response, ordinary failure, and cancellation; `git diff --check` passes. Android run `48388995241` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- F-97 party-import customer-cache recovery (2026-12-10): a thrown `fetchCustomers()` error after a successful import now skips only the best-effort cache refresh instead of escaping the child coroutine; lifecycle cancellation still propagates. Android run `48387173544` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.
- F-95 preserve typed master-name spelling (2026-12-10): item-name and party-name fields now request plain text input from Android’s keyboard, so it does not automatically capitalize each word while typing. Category, location and other non-master-name fields retain their existing input behavior. Targeted XML parse/input-type checks passed; existing `DisplayTextTest` and Android build passed run 48385753422.
- F-97 admin business-card profile recovery (2026-12-10): thrown profile reads now render the existing unavailable state and expose its Retry control; lifecycle cancellation still propagates by `SuspendFallbackPolicy`. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48384154121.
- F-97 non-admin Company Details recovery (2026-12-10): thrown company-profile reads now use the existing unavailable state and session-scoped Retry action, with lifecycle cancellation still propagated by `SuspendFallbackPolicy`. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48383133278.
- F-97 Business Order Register read recovery (2026-12-10): thrown order-list fetch failures now flow into the existing unavailable state and Retry action through the tested cancellation-safe order-read policy; lifecycle cancellation still propagates. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48382021921.
- F-97 Home Party Network/reminder recovery (2026-12-10): reminder preference reads and saves, invite-party selection reads, and invite-accept party reads now route ordinary thrown failures through existing error feedback; reminder settings and invite selection retain Retry actions. Lifecycle cancellation still propagates through SuspendFallbackPolicy. diff check passes; Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48375004562.
- F-97 composite Home/Dashboard read isolation (2026-12-10): each concurrent profile, party, balance, sales and Dashboard report fetch now converts ordinary exceptions to its per-section null/failure state without canceling successful sibling reads. Lifecycle cancellation propagates through SuspendFallbackPolicy. SuspendFallbackPolicyTest covers sibling-read recovery; diff check passes. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48376195930.
- F-97 Party Details thrown-read retry (2026-12-10): an ordinary exception from the party-ledger read now becomes the existing visible failure and Retry row instead of leaving the initial loading placeholder. SuspendFallbackPolicy continues to propagate lifecycle cancellation; diff check passes. Android unit tests, signed Release assembly, APK validation and artifact upload passed run 48377706554.
- F-97 Loan statements and payment history (2026-12-10): thrown exceptions from the loan register and both initial/paged payment reads now reach the existing Retry/error feedback instead of leaving stale loading UI. Cancellation still propagates. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48378566477.
- F-97 Party Network write feedback (2026-12-10): thrown revoke, create-invitation and accept-invitation failures now map to the existing failure feedback while lifecycle cancellation still propagates. Writes are not automatically retried, avoiding duplicate invitations after an ambiguous response. Android unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload passed run 48380151257.
- Gradle performance settings (2026-12-09): enabled project-level parallel execution; build cache, configuration cache and Kotlin incremental compilation were already enabled. Android run 48373611557 passed unit tests, signed Release assembly, APK signature validation and artifact upload. This verifies compatibility, not a speedup; the single app module limits expected parallel gain, and local timing is unavailable because Java/Gradle/wrapper are absent.
- F-97 All Parties report parallel-read recovery (2026-12-09): party, customer-balance and supplier-balance requests now turn ordinary thrown failures into the existing visible Retry state independently; cancellation still propagates. Added a regression test proving one failed read does not discard successful sibling results. `git diff --check` passes; Android unit tests, signed Release assembly, APK signature validation and artifact upload passed run 48372327629. Local Java/Gradle/wrapper remain unavailable.
- F-97 party-ledger thrown-fetch retry (2026-12-09): `PartiesFragment.showLedger` now sends ordinary fetch exceptions through the existing null-result Retry dialog and propagates lifecycle cancellation. Extended `SuspendFallbackPolicyTest` to assert exceptions yield the null fallback while preserving the failure and cancellation behavior. Android run `48370836968` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload; local Java/Gradle/wrapper are unavailable.
- F-97 service workspace endpoint isolation (2026-12-09): service master, rate-card, project and timesheet reads now convert ordinary endpoint exceptions into per-section failure states with Retry, while propagating coroutine cancellation. Added `ServiceWorkspacePolicyTest` coverage for success, failure and cancellation. Android run `48369527414` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload; local Java/Gradle/wrapper are unavailable.
- F-97 optional finance item-picker retry (2026-12-09): Other Income and Expense forms now show an explicit Retry action after the optional item catalogue fails, retain the Unassigned path, and keep company/session validation and cancellation propagation. `OptionalItemPickerPolicyTest` covers failure, empty and successful catalogue states and preserves saved item spelling. Android run `48367931454` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. Local Java/Gradle/wrapper are unavailable.
- F-72 GST Transaction Register (2026-12-09): added admin/report-permission-gated `GET /reports/gst-transactions` and a searchable Books entry with date filtering, 500-row paging, and saved header values for sales, purchases, credit notes and supplier debit notes. Preserves saved credit-note tax-adjustment and purchase/debit-note ITC flags; no tax calculation or posting, with a clear not-for-filing notice. Fixed the Load Older handler allowlist during review. `node --test test/reports.test.js test/report-recovery.test.js test/new-reports-http.test.js` passes 54/54; the `test:unit` script passes 760/760. Android run `48365251701` passed unit tests, signed Release assembly, API-token validation, APK signature validation, and artifact upload (branch verification artifact only). No D1 migration was needed; filing forms remain incomplete.

- F-97 item report cancellation (2026-12-09): the item movement report dialog now uses `SuspendFallbackPolicy.capture` around its suspend read, so lifecycle cancellation propagates and ordinary read failures still reach the existing Retry state. Existing `SuspendFallbackPolicyTest` covers success, ordinary failure and cancellation. `git diff --check` passes; local Android test/build cannot run because Java, Gradle and `android/gradlew` are unavailable. Android verification run `48361291729` passed tests, signed Release assembly, API-token validation, APK signature validation and artifact upload.

- F-97 party-import cache cancellation (2026-12-09): the best-effort Room customer-cache write after a party import now uses `SuspendFallbackPolicy.capture`, preserving the existing behavior for ordinary cache errors while propagating cancellation. Run `48355080712` passed unit tests and signed Release assembly; local Android execution is unavailable because Java, Gradle and the wrapper are absent.
- F-97 bill request cancellation (2026-12-09): bill printing/sharing now uses OkHttp's async callback API bridged by `CancellableRequestAwaiter`, which cancels the underlying call when its lifecycle coroutine is cancelled. `CancellableRequestAwaiterTest` covers success, failure and cancellation. Android verification run `48359019280` passed in 2m57s (unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload); local Gradle execution remains unavailable.
- Android Gradle performance (2026-12-09): Android verification run `48293245831` passed tests, signed Release assembly, API-token validation, APK signature validation and upload in 4m16s. The parallel lint run `48293245791` reached `:app:lintAnalyzeDebug` then produced no further task progress and was canceled at its 45-minute timeout. To avoid a 45-minute job on each feature push, full lint now runs on PRs to `main` or by manual dispatch. Gradle Configuration Cache, build cache and Kotlin incremental compilation remain enabled; local repeated-build speed and configuration-cache compatibility still need verification.
- F-97 order catalogue cancellation (2026-12-09): order creation now rethrows coroutine cancellation from party/product reads instead of converting it into the unavailable-catalogue error path. Ordinary read exceptions still use the existing unavailable fallback. Added `OrderCatalogLoadPolicyTest` for both paths. Local targeted JUnit could not start because `gradle` is not installed; Android run `48350716078` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload in 3m06s.
- F-97 suspend-cache cancellation (2026-12-09): added `SuspendFallbackPolicy.capture` and applied it to Home, Dashboard, Books and Parties suspend cache reads/writes. Ordinary failures retain their existing fallbacks; coroutine cancellation now propagates. `SuspendFallbackPolicyTest` covers success, ordinary failure and cancellation. Android run `48352550359` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload in 3m29s.
- Remote D1 migration audit (2026-12-09): read-only `npx wrangler d1 migrations list pos --remote` reports migrations `0054`–`0068` unapplied, including bank attribution, party network/reminders, cheque support, orders, restore audit events, and expense/other-income attribution. No migration was applied. Their dependent features remain Partial until the reviewed migrations are applied through the approved production process.
- F-97 checkout catalogue cancellation (2026-12-09): `MainActivity.loadCatalog()` now preserves coroutine cancellation instead of converting it to an offline/API error; the focused policy test also covers the existing 401/403/offline messages. `npm run test:unit` passes 760/760. Android tests/build cannot run locally because this checkout has no Gradle executable or wrapper; Android verification is pending.
- F-97 offline sale queue save cancellation (2026-12-09): cancellation while persisting a queued sale now propagates instead of being shown as an ordinary sale rejection; ordinary persistence errors retain their existing message/fallback. Added `QueueSaveFailurePolicyTest` for cancellation identity and both ordinary error paths. Local Android execution is unavailable because Java and Gradle are absent; Android CI verification is pending.
- F-97 item-location retry and tenant guard (2026-12-09): item detail godown selection now rejects results and selections after a company/session switch, and offers Retry for failed location snapshots and all-godowns live detail reads. Added `ItemDetailsPolicyTest` coverage for same-session acceptance and stale/null/blank scopes. Android verification run `48274379109` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload for `a33528d`. Full lint run for this commit is pending; F-97 remains Partial because other list and background-sync paths still need a complete audit.
- Android build recovery (2026-12-09): CI isolated the F-76 compile failure to a missing `itemName` field on `PosApi.ExpenseTransaction`; the JSON parser and expense transaction UI already used that field. Added the nullable model field and removed an unnecessary generic annotation. Android verification run `48271446470` passed unit tests, signed Release assembly, API-token check, APK signature validation and artifact upload for `47409c5`. Full lint run `48271446176` is still running. This is a branch artifact, not a public release.

- F-78 Other Income reports (2026-12-09): added optional active same-company item attribution with a saved name snapshot, plus an optional category label. Books now has paged date-filtered item and category reports with Unassigned totals; item rows group by stable ID across renames. Android adds the item picker and category input. Voucher lines and amounts are unchanged. Focused Worker tests pass 32/32 and `npm run test:unit` passes 760/760. Android CI is pending; local Android checks could not run because Java is unavailable. Migrations `0067`–`0068` remain unapplied.
- F-76 Expense Item Report (2026-12-09): added optional same-company active-item attribution to expense records, with a saved item-name snapshot and a date-filtered, company-scoped paginated report grouped into items plus Unassigned. Android exposes item selection when recording an expense and the report under Books → Expenses. The report groups by stable item ID across name changes and presents a saved name snapshot. Voucher construction/posting is unchanged. Focused Worker tests pass 30/30 and the full Worker unit suite passes 760/760. Android run `48397920151` passed unit tests, signed Release assembly, API-token validation, APK signature validation and artifact upload. Migration `0066` is new and has not been applied to production D1; do not deploy the Worker before its reviewed migration is applied.
- F-07 cheque register refresh fix (2026-12-09): Cheques already had the shared pull-to-refresh wrapper, but its loader never stopped the refresh indicator. Added a generation-guarded `finally` cleanup so it stops after success, failure, or cancellation; no cheque data or ledger behavior changed. `git diff --check` passes. Android run `48254702472` passed unit tests, signed Release assembly, API-token validation, APK validation and artifact upload; this branch artifact is not a public OTA release.
- Worker verification (2026-12-09): `npm run test:unit` passes 760/760. Plain `npm test` on the existing local D1 fails because its schema is stale (`purchase_price_paise` is missing). A fresh isolated Wrangler D1 exposed the `0006`/`0046` legacy `audit_log` shape collision; without editing either migration, a test-only SQL shim added the three columns expected by `0046`, all migrations through `0065` then applied, and the full HTTP/integration suite passed 874/874. The shim was kept under ignored `.wrangler/` state and is not a product migration.
- F-95 wording slice (2026-12-09): cheque register and company-restore titles/actions/status copy, plus invoice-numbering retry text, use Title Case. Kotlin UI source scan found no remaining hardcoded user-facing copy beyond the brand mark and generated quantity text; the resource-label scan now flags only dynamic placeholders and complete sentences. `strings.xml` parses. Android CI run `48251774369` passed Android tests, signed Release assembly, API-token check, APK validation and artifact upload for commit `2895015`; full lint run `48251774322` remains active, and the invoice retry wording change awaits Android CI.

- F-52 restore API/UI slice (2026-12-09): added admin-only `POST /company/restore` for same-company JSON snapshots and an Android file picker, preview, confirmation, and result flow. The Worker validates format/allowlist/tenant rows and linked company references, rejects same-identity conflicts, preserves current rows with different identities, appends missing rows only, and re-encrypts sensitive exported party GSTIN, bank account and settings values. Successful restore audit events commit in the same D1 batch. Focused SQLite/export tests pass 17/17 and `npm run test:unit` passes 760/760. Android tests, signed Release assembly, API-token validation, APK validation and upload passed run `48153568008`; full lint run `48153568198` is still running. Migration `0065` is not applied; F-52 remains Partial pending live D1 verification.

- F-52 backup snapshot coverage (2026-12-09): the company JSON/XLS allowlist includes reminder settings, cheques, FY locks, e-invoice records and sale/purchase orders; e-invoice child rows use tenant-scoped parent joins. The 17 focused tests include real in-memory SQLite restore, rollback after a database constraint failure, preserved newer vouchers, encryption contexts and immutable audit events. Current Worker suite passes 760/760. Restore semantics: append missing records, keep newer non-conflicting rows, reject identity conflicts, and never update or delete posted vouchers.

- F-52 company phone access slice (2026-12-09): added company-scoped `GET /company/contact`, returning only the saved phone to app roles with `company.contact.read`; the legacy till token cannot call it. Sync & Share now uses this endpoint for signed-in staff while retaining its company/login stale-response guard. Regression covers minimal response, staff access, and till/anonymous denial. Focused Worker tests pass 34/34; full `npm run test:unit` passes 750/750; `node --check src/index.js`, `node --check src/userauth.js` and `git diff --check` pass. Android run `48148758650` passed Android tests, signed Release assembly, API-token validation, APK validation and artifact upload; full lint run `48148758697` is in progress. F-52 remains Partial because company backup restore/import is not implemented.

- F-90 reminder discoverability slice (2026-12-09): admin users can now search “reminder” or “schedule” in Menu Settings and open the existing company-scoped preference editor through Home. The editor continues to save preferences only; it does not send messages. Added search-policy coverage. Android unit tests, signed Release assembly, API-token validation, APK validation and artifact upload passed run `48143127439` for `b914031`.

- F-52 menu grouping slice (2026-12-09): added accessible collapsible Backup & Restore and Utilities groups in More; current company backup export is inside the admin Backup group, and connection/device status is inside Utilities. No company-backup restore/import API exists, so F-52 remains Partial. `git diff --check` and strings XML validation passed. CI run `48137492012` found a compile error because the Sync & Share row read `phone` from the company identity model; it now loads the saved phone through the admin business-card profile path with a company/login scope guard. Android verification passed in run `48139028810` for `4f5764b`, including unit tests, signed Release assembly, API-token validation, APK validation and artifact upload. Full lint run `48139028838` was canceled by the later feature push; full lint run `48143127623` is active.

- User follow-up: confirms v1.1.45 is already installed. Transaction SMS preference design for F-16/F-90 is deferred (“do this later”); leave both gaps open and do not add preferences or message delivery until the user specifies the options. Online Store (F-40), Loyalty (F-25) and licensing (F-60) are also deferred. At that checkpoint the audit was 35 Exists / 30 Partial / 1 Missing; F-20/F-23 were rechecked against the company-scoped Worker tests and Android CI run `48075745918` and are now Exists.

- F-52 Sync & Share slice (2026-12-09): More now shows the saved company phone and an On/Off badge derived from signed-in state and API configuration, with a dialog routing to the existing sales queue and company profile. It does not claim live network connectivity. Added policy tests for the status condition and phone fallback. Backup & Restore and Utilities are now collapsible groups; company backup export is available, but company restore/import remains unsupported. Android CI verification is pending; F-52 stays Partial.

- F-51/F-55 loan repayment entry slice (2026-12-08): More now offers repayment entry for active loans, with cash/bank/cheque options. Android validates positive exact-paise amounts, ISO dates, supported modes and cheque-detail consistency; the request uses a stable client reference, and Worker remains responsible for principal/interest calculation and ledger posting. Added policy tests and included the existing loan HTTP suite in `test:unit`; `npm run test:unit` passes 749/749. Android run `48125298815` exposed the compile failure at `MoreFragment.kt:2642`: the loan-payment note referenced `R.style.TextAppearance.Hisab.Body` instead of generated `R.style.TextAppearance_Hisab_Body`. Fixed in commit `8aa5fdc`; Android verification run `#176` passed in 4m 30s, including signed Release APK assembly, API-token validation, APK validation and artifact upload. Full lint run `#17` is still running. Local Java/Gradle/wrapper are unavailable. No schema or Worker posting logic changed.

- F-75 GST Rate Summary slice (2026-12-08): added company-scoped `GET /reports/gst-rate-summary` and a searchable Books destination. It groups saved sales invoice line rates and tax, nets tax-adjusted credit notes in the note-date period, and explicitly states that it excludes purchases/input tax and is not a filing payload. No tax calculation, posting, or migration changed. Focused Worker report/route tests pass 41/41; the complete Worker unit suite passes 730/730; `node --check` passes for `reports.js` and `index.js`. Android unit tests, signed Release assembly, API-token check, APK validation and artifact upload passed run `48082569587`; full debug lint run `48082569581` was cancelled before completion. Local Java/Gradle/wrapper are absent.

- F-78 Other Income report slice (2026-12-08): added a company-scoped, `reports.view`-protected `GET /reports/other-income-transactions` endpoint and a searchable Books entry with strict saved-paise parsing, date bounds and Load Older paging. It reads existing ledger-backed transactions; no posting, tax or schema changes. `node --test test/expenses-http.test.js` passes 11/11, including paging, date filters, invalid pagination, auth and tenant isolation. `npm run test:unit` passes 730/730, rerun in this continuation. GitHub run `48086595758` passed Android tests, signed Release APK assembly, API-token validation, APK validation and artifact upload. Full lint run `48086595746` was cancelled before completion. The branch APK is a verification artifact, not a public release. Category and item reports remain absent because those dimensions are not captured by the transaction contract. Java, Gradle and `android/gradlew.bat` are unavailable locally.
- F-75 TDS Receivable report slice (2026-12-08): added company-scoped `GET /reports/tds-receivable` and an Android Books report that displays existing TDS receipt allocations using saved event date, section, paise values and reconciliation status; it does not recalculate TDS or alter journal entries. Worker regression tests cover the period, company scope, invalid pagination and till-token rejection. `node --test test/service-tds-receipt-http.test.js` passes 10/10, the full `npm run test:unit` suite passes 731/731, and `node --check src/reports.js` / `src/index.js` pass. Android build/test verification is pending because Java, Gradle and `android/gradlew.bat` are unavailable locally. Form 27EQ and other GST reports remain incomplete; TCS Receivable and TDS Payable are now implemented.

- F-75 TDS Payable report slice (2026-12-08): added company-scoped `GET /reports/tds-payable` plus the searchable, paged Android Books view. It reads saved `vendor_tds_deductions` and the linked supplier payment date/name, presents stored gross/withheld/net paise values, and leaves tax resolution and ledger posting unchanged. The focused HTTP test passes 9/9; the Worker unit suite at that checkpoint passed 740/740. Android verification passed in run `48113483724` on `7162ba8`; full Android lint run `48113483718` was cancelled before completion. The focused test fixture includes migration `0049_import_template_fields.sql`, required by current party creation code. Form 27EQ and GSTR-2/9 remain incomplete.
- F-75 TCS Receivable report slice (2026-12-08): added company-scoped `GET /reports/tcs-receivable` and the searchable, paged Books view. It lists saved `party_tcs_collections` values against the linked invoice date; it does not recalculate tax or change postings. Focused Worker coverage passes 10/10 and the full Worker unit suite passes 741/741; syntax checks pass. Android unit tests, signed Release assembly, package/API validation and artifact upload passed run `48116261625` for commit `9a68f32`; full Android lint run `48116261548` was cancelled by the next branch push after 14m06. Form 27EQ and GSTR-2/9 remain incomplete.
- F-01/F-02 shared business header slice (2026-12-08): root tabs now share a company identity header with an initial mark, the existing company name from `/shop`, a Business Profile shortcut and a Settings shortcut. The name response is fenced by current company/login scope, saved spelling is displayed as returned, and profile edits refresh the header. No API/schema or accounting behavior changed. The premium destination is deferred with licensing; notifications remain absent until backed by a notification source. Android unit tests, signed Release assembly, API-token validation, APK validation and artifact upload passed run `48119038719` on `71a153d`; full lint run `48119038898` remains in progress.
- F-70 Bill Wise Profit slice (2026-12-08): added a company-scoped, reports.view-protected Worker report and searchable Books/Home Show All destinations. It uses saved goods taxable values and recorded line COGS, signs credit notes negative on their issue date, and marks documents without saved goods lines unavailable. It discloses exclusions for service margin, overhead and zero-cost stock; no ledger, tax or stock posting changes. `npm run test:unit` passes 729/729; `node --check worker/src/reports.js`, `node --check worker/src/index.js`, and `git diff --check` pass. Android tests, signed Release assembly, API-token check, APK validation and artifact upload passed GitHub run `48075745918` after the first run exposed a Kotlin metric type mismatch; full debug lint run `48075745981` remains in progress. The latest source checkpoint is `c16988b` on `feat/p6-secure-onboarding`. Java/Gradle/wrapper are unavailable locally. F-70 stays Partial because Cashflow is not implemented.

- Stable signed Android release artifact: GitHub Actions run `48039380250` on `4bcb60a` passed Android unit tests, Release assembly, package/signature validation, and artifact upload. Downloaded `hisab-162-release.apk` to the ignored build output directory; local SHA-256 `bcb55f9d6a487a786edc358e48f0452352b93493ab859df8c0d50f681c9e8b36` matches the CI checksum. Full debug lint run `48039380214` remains in progress; do not report lint as passed until it completes.
- App-update popup root cause and resolution: branch verification builds create signed APK artifacts but do not publish `releases/latest.json`; the app only prompts when the authenticated Worker returns a newer release version code. Tagged release `v1.1.45` run `48040717337` passed Android tests, APK signing/validation, OTA publication and GitHub Release upload. Version code `2001045` supersedes `v1.1.44` (`2001044`) and branch build codes. Downloaded the public APK to the ignored build output directory and verified its SHA-256 `174d3518575f2cca0c09b0c7f24ccb50debb80641fabe956dc3384feed5c655e` matches both the OTA manifest and the GitHub Release asset. Full debug lint run `48039380214` remains in progress. The user now confirms v1.1.45 is installed, resolving the reported missing-update concern.
- F-95 saved-name follow-up: removed the remaining Title Case formatting from the names shown in Stock Summary, Low Stock and Stock Detail. Regression coverage checks `iPhone case` stays exactly cased across all three. GitHub Actions run `48038017290` passed Android unit tests and signed Release assembly.
- F-97 Cheques retry follow-up: when a pending cheque cannot be cleared because the company bank-account lookup failed, the dialog now offers Retry and reloads the register/account data. Android signed Release run `48039380250` passed compile, unit tests, APK validation and upload; full debug lint remains pending.
- F-97 Cheques fetch-error follow-up: the register now uses the same visible Retry state for null responses and thrown list-fetch exceptions, preserving coroutine cancellation and the existing company scope. Android run `48042478196` passed unit tests, signed Release assembly, package/signature validation and artifact upload. Full debug lint remains pending.

- F-72 report slice: Books now exposes a dedicated monthly Sales by HSN/SAC view backed by the existing company-scoped GSTR-1 HSN rows. It presents saved quantities, units, rates, taxable value and GST components; the existing Worker calculation nets tax-adjusted credit notes. Worker baseline passed 727/727. Android CI run `47909797517` compiled the changes but one regression expected sub-paise GST values to be rejected; the parser now enforces two-decimal rupee precision. Rerun `47911189303` was cancelled after release assemble and release lint completed, while `lintAnalyzeDebug` remained in progress; this is not a passing run. Java, Gradle and `android/gradlew` are unavailable locally.
- F-38 Dashboard slice: added a company-scoped open-sale-order card backed by the existing order transaction report. It displays up to five open sale orders and their exact saved pre-tax subtotals, links to the order report, and does not present the amounts as unpaid invoices. Invoice-level receipt allocation remains absent, so F-38 moves from Missing to Partial. Android run `47917761539` exposed and fixed a missing `IndianDatePolicy` import; run `48028550598` exposed and fixed local-JVM test failures from Android's unmocked `JSONObject` methods. Run `48029913372` then passed unit tests, release lint-vital checks and `assembleRelease`, but full `lintAnalyzeDebug` ran from 09:32:47 to the 09:59:38 workflow timeout before APK validation/upload. Full debug lint is now isolated in `.github/workflows/android-lint.yml`; the signed-release workflow will upload after tests, release assembly and package/signature validation. Fresh workflows are pending.
- Latest user-requested cleanup (2026-12-08): removed the duplicated “Item By Party” report shortcut (commit `808d082`); party/item names now retain saved spelling in Android entry, list, search and report views, while other display labels keep Title Case. Worker party/item imports now batch existing-name reads instead of querying once per row; duplicate names inside one import are reported instead of silently updating a prior row. Worker unit suite: 727/727 passed; ledger suite: 28/28 passed; `node --check worker/src/index.js` and `git diff --check` passed. This does not merge or delete existing master records: same-name parties/items can be legitimate and must be reviewed with their linked transaction history. Android build remains pending the signed cloud workflow.
- Latest UI follow-up (2026-12-08): removed repeated Books report entries from More’s Cash/Bank/Assets menu and removed the second Bank Accounts entry from Settings search; Books remains the single report destination. Stock’s duplicate three-dot action is hidden, its redundant refresh icon is removed (pull-to-refresh remains), and the bottom Add New Item action is enlarged and spaced from the edge. The named Home, Stock and More page headlines are hidden. Home’s existing 180 ms tab transition is retained. Stable APK base version is prepared as 1.1.45; branch push and signed Android build are pending.
- F-55 current slice: Worker cheque instrument metadata is encrypted and committed in the same D1 batch for sales, purchases, party receipts/payments, expenses/other income, credit-note refunds, loan disbursements/payments, fixed-asset purchases, and service advance/TDS receipts. Company-scoped GET /cheques and one-time ledger-backed clearance are covered. Android provides POS sale checkout with Keystore-encrypted offline metadata, an admin Cheques register, and party, loan, fixed-asset, Other Income and Expense cheque entry forms. Android runtime verification remains. The complete Worker test script passed 852/852 against an isolated local Wrangler/D1 setup; its test migration directory excluded protected migration 0006. The existing default local D1 state was not changed. Java, Gradle, and android/gradlew are unavailable, so Android tasks could not run. Migrations 0057–0063 remain unapplied to default/remote D1.
- F-55 Android continuation (2026-12-07): party receipt and supplier payment dialogs now offer Cheque mode, reveal instrument number/bank/date fields only for that mode, validate them client-side, and include the details in the existing tenant-scoped transaction request; the Worker validates and encrypts the instrument before persistence. Added policy tests for valid/invalid cheque details and request serialization. Android build/tests remain unrun because Java, Gradle, and the wrapper are absent; do not count F-55 complete. `git diff --check` is the available follow-up check.
- F-55 continuation (2026-12-07): More → Add Loan and Add Fixed Asset now offer cheque settlement and collect/validate instrument number, issuing bank, and instrument date only when cheque is selected. `PosApi` includes the cheque object on `/loan-accounts` and `/fixed-assets` writes and refuses missing/mismatched details client-side; Worker validates and encrypts details with the ledger transaction. F-55 remains Partial pending expense/other-income forms and Android verification. Worker unit tests pass 720/720; Android Gradle tasks cannot run because Java, Gradle, and the wrapper are unavailable.
- F-78/F-55 continuation (2026-12-07): the existing Other Income register now exposes “Record Other Income.” Its admin-only dialog captures amount/date/narration, uses cash/bank/cheque modes, validates cheque instrument details conditionally, and writes through the existing idempotent ledger-backed POST `/other-income`. A successful write refreshes the register only if the original company/login scope remains active. Category/item report dimensions remain absent. Android build/unit tests remain unavailable due missing Java, Gradle, Kotlin compiler, and wrapper; Worker request contract and route coverage already exist.
- F-55/F-76 continuation (2026-12-07): More → Expense Categories now offers per-category Record Expense and View Transactions actions. Admin expense writes use the existing idempotent `/expense-categories/:id/transactions` ledger API, with exact paise input, transaction date, narration, and cash/bank/cheque modes; cheque instrument details are collected and validated only when selected. Successful writes recheck company/login/admin scope before opening the refreshed category history. Worker expense/cheque coverage exists; Android compile/unit verification remains unavailable locally.
- F-77 orders continuation (2026-12-08): added the additive non-posting order schema and company-scoped Worker create/list/detail/cancel plus date/type/status-filtered, paginated transaction and item reports. Android now has an admin order register/create flow, multi-line exact-quantity/paise inputs, audited open-order cancellation, Books order reports with Load Older, and Home Show All shortcuts. Order amounts are disclosed as pre-tax; order writes do not touch GST, stock, or ledger. Migration `0064_business_orders.sql` remains unapplied. Focused Worker/purge tests pass 7/7; reran `npm run test:unit` on 2026-12-08 after the final purge-fixture change: 725/725 passed. Android build/tests remain unavailable locally because Java, Gradle and wrapper files are absent. Delivery progress and invoice conversion remain outside this slice pending explicit transition design.

### Active medium-step plan — F-77 order entry and reports

- **Goal:** let an admin create and track sale/purchase orders, cancel open orders, and read date-filtered order transaction/item reports without posting until invoicing.
- **Phase / spec:** Android prompt F-77; functional spec Sections 3.3/3.4; Phase 6 audit. User selected adding an order model and entry flow; additive D1/API changes were approved.
- **Integrity:** integer paise and milli-quantity; same-company active customer/supplier and goods validation; unique client reference and immutable create/cancel events; no GST, stock, or ledger writes.
- **Done checks:** order API and report pagination/isolation tests; company-purge coverage; Android draft and presentation tests; Android build/lint/runtime verification; audit/map/progress update. Delivery tracking and invoice conversion need an explicit design before implementation.

### Prior medium-step plan — F-55 cheque support

- **Goal:** record cheque receipts/issues through existing ledger writers and show them in the Cheques register; clearing transfers the pending amount to/from a selected company bank account.
- **Phase / spec:** Android prompt F-51/F-55; payment-mode and PDC guidance in functional spec Section 6; ledger constraints in Section 8. The user authorized additive D1/API and cheque posting support, and selected Cheques in Hand/Issued on transaction date followed by a separate bank-clearing action.
- **Assumptions:** existing cash/bank flows stay unchanged; all amounts remain integer paise; instrument numbers use current field encryption and display masked; no cheque metadata is written outside the same batch as its transaction/voucher. Begin with a Worker ledger/accounting slice, then cover all cheque-capable source transactions, clearing, and Android UI/offline persistence.
- **Journal entries:** receipt: Dr Cheques in Hand / Cr receivable, income, advance, or loan as appropriate; issue: Dr payable/expense/asset / Cr Cheques Issued. Clearing: received Dr Bank / Cr Cheques in Hand; issued Dr Cheques Issued / Cr Bank. Tax and stock lines remain from existing voucher builders.
- **Writer inventory:** sales (single/split), purchases, party receipts/payments, credit-note refunds, expense and other-income transactions, loan disbursement/payment, fixed-asset purchase, and service advance/TDS receipts.
  Each writer needs instrument metadata and its instrument row in the same D1 batch as the source transaction and voucher. The tenant-scoped register lists instruments; clearing creates its bank-register entry and voucher atomically. Worker support and regression cases cover sales, purchases, party receipts/payments, expenses/other income, credit-note refunds, loans, fixed assets, and service receipt flows. Android cheque entry now covers POS sale checkout, party receipts/payments, loan disbursement, and fixed-asset purchase; other Android entry forms and Android build/runtime verification remain.
- **Offline Android contract:** SaleEntity.paymentsJson is already durable for split allocations. Extend that JSON for cheque metadata and serialize a single cheque as a one-entry allocation, so retry cannot drop instrument details. Collect cheque metadata only after the cashier confirms the payment mode, then encrypt it into the existing paymentsJson queue field before Room persistence. The saved draft keeps only payment mode and paise allocations; it never contains cheque metadata, so rotation during the entry dialog requires re-entry rather than saving plaintext. A distinct Android Keystore AES-GCM key protects the payload at rest; SyncWorker decrypts immediately before HTTPS upload. This avoids a Room table migration.
- **Steps:** (1) ledger regression first; add account constants and reserved chart accounts; (2) instrument schema, encrypted instrument data and atomic writes for each supported payment source; (3) company-scoped authorized list and idempotent clearance API with bank register entries; (4) Android payment inputs, offline queue preservation and Cheques screen; (5) Worker/Android verification, audit map and feature tracker. No migration apply, deploy, commit, or push before reviewed verification.
- **Risks / edges:** split payments, refunds, service receipts, issue vs receipt account direction, stale/inactive bank accounts, duplicate retries, bad/expired dates, tenant isolation, missing encryption secret and offline queue migration. Only actual clearing may move the bank account. Bounced-cheque reversal/PDC alerts are excluded from this F-55 implementation slice pending separate design.
- **Out of scope:** changing existing cash/bank accounting, GST/numbering, financial-year policy, or triggering message delivery.


- F-71 item-by-party filter: Party Details now opens the existing Item by Party report filtered server-side by its saved party ID. Worker filters sales, sales returns, purchases and purchase returns using bound parameters alongside the company filter; malformed, non-positive or non-safe party IDs are rejected at the route. Added multi-tenant SQLite report behavior, Worker HTTP route validation/authorization, and Android path regression tests. No posting, schema or tax behavior changed. Verification has not run; use the separate console commands below.

- Verification update (user-provided output): 23 Worker tests passed with 0 failures, including party reminder settings validation/audit, expired invite behavior, party profitability route permissions, and report calculations. Android tasks were not in that output. The company-purge test was added afterward and remains unrun.
- F-25 tenant purge follow-up: extended `company-purge.test.js` to apply migration `0056`, seed each company's reminder preferences, and assert that purging one company deletes only its settings. Test has not been run yet.
- F-25 party profitability slice: added a company-scoped, read-only report for customer gross margin from saved taxable item lines less recorded FIFO COGS, reversing credit notes by note date, and supplier purchase volume from the existing purchase report. The report explicitly excludes service income, overhead and supplier discounts; it is not full party net P&L. Added Worker calculation/route and Android presentation/PDF layout coverage. Verification remains pending in the separate console.
- F-25 reminder settings slice: added company-scoped, disabled-by-default preferences for first overdue and repeat intervals, with 1–365 day validation and before/after audit logging. Home Party Show All opens the editor; copy states automatic SMS/WhatsApp/email delivery is not enabled. Added Worker route coverage and Android policy tests. Migration `0056_party_reminder_settings.sql` is not applied; Worker and Android verification remain pending in the separate console.
- F-71 party trade report: added a company-scoped, date-filtered Worker report and wired it into Books and Party Show All. Sales/purchases group by saved `party_id`; credit/debit notes reduce net totals in their note period; unlinked documents remain in explicit unnamed buckets. Sales/purchase group rollups use saved company-scoped party-group IDs and include a No Party Group bucket. No supplier-name matching, journal changes or schema changes. Added Worker calculation/tenant tests and Android presentation/PDF tests; verification remains pending in the separate console.
- F-53 shortcut: More now exposes Rate This App and opens the public release listing (`com.hisab.pos`) through Play Store, falling back to the web listing when no market handler is installed. Added `AppStoreListingPolicyTest`; Android build/tests remain for the separate console. Plans, desktop and other product destinations remain incomplete.
- F-95 resource audit: changed the Home sale hint, Other Income subtitle and shared report-empty message to Title Case. Their destinations and report behavior are unchanged; the broader app-wide audit remains open. Build/lint were not run in the separate console yet.
- F-97 device snapshot scope guard: More now captures the company and non-secret login identity before its local cache/queue read, queries the captured company scope, and reloads rather than rendering a result or error after a company/login switch. Added nullable-scope regression cases to `CustomerLookupPolicyTest`. Android tests/build were not run per the separate-console instruction.
- F-95 copy follow-up: moved MainActivity’s “No Sale To Print” feedback from an inline literal into `home_no_sale_to_print` in `strings.xml`. Printing behavior is unchanged; Android build/tests were not run per the separate-console instruction.
- F-20/F-23/F-25 Party Network implementation: added additive D1 migration `0055_party_network_invites.sql`, admin-only issue/list/accept/revoke Worker routes using hashed one-time codes, company-scoped local party markers, Android Home Network/Invite/Accept flows, and Worker HTTP coverage. SQLite triggers append create/accept/revoke events to the existing audit log. User chose invite-only directory; no contacts, statements or ledger data are shared. Seven-day expiration is the implementation default. Migration is not applied; Worker/Android checks are pending in the separate console. Party Network HTTP coverage now includes expired-code rejection in addition to one-time acceptance, revocation, tenant isolation and till denial.
- F-95 label copy: corrected the remaining observed sentence-case settings descriptions, loan statement loading label, loan/asset subtitles, Home cache/sync hints and item-photo hint to Title Case. No behavior changed. Not built or tested; run in the separate verification console.
- F-20/F-23/F-25 Party Network design resolved: user chose an invite-only directory. Implementation uses a one-time share code; after acceptance each company sees only its own linked party row/name and marker. Contacts, statements and ledger data remain private. Additive migration/API implementation is in progress; no migration has been applied to D1.
- F-97 party-ledger scope guard: party ledger responses are now displayed only if both the company and login session still match the values captured before the request. Added `CustomerLookupPolicy.isCurrentScope` and a regression test; no ledger query, balance calculation, or posting behavior changed. Verification is pending because the user asked to run build/test commands through their separate AI console.
- F-95 short-label pass: corrected `58 Mm`/`80 Mm` printer labels to `58mm`/`80mm` and `6-digit Code` to `6-Digit Code`. The app-wide static/dynamic Title Case audit remains partial; verification is pending.
- F-78 Other Income register: added company-scoped inclusive date filters and validated `limit`/`offset` pagination to the backwards-compatible Worker list route; Android now has a date-range picker, refresh, and Load Older. Added Worker coverage for date boundaries, pagination, invalid parameters, and tenant isolation. No schema, journal-line, amount, or posting behavior changed. Worker and Android verification remain pending in the user's other AI console.
- F-78 export slice: added CSV and branded paginated PDF sharing for the rows currently loaded in the Other Income register. Amounts are rendered from integer paise; CSV cells are quoted and escaped, and formula-leading text is neutralized for spreadsheet safety. `OtherIncomeCsvTest` covers escaping, exact amount conversion and formula neutralization. Exports reflect the active date filter and loaded pages only. Category/item reports remain open. Verification remains pending in the user's other AI console.
- F-95 wording slice: moved the item tax-inclusive Yes/No choices from inline English literals into Title Case string resources; the saved `inclusive`/`exclusive` API values and selection behavior are unchanged.
- F-95 wording follow-up: moved the split-payment amount hint into a formatted string resource; payment mode labels and amount behavior remain unchanged.
- F-97 Invoice Print Settings now offers a persistent Retry after the bill-format read fails, disables Save until that read succeeds, and dismisses responses from a stale company/login scope. The existing format choices and write endpoint are unchanged. Verification is pending in the separate AI console.
- F-76 expense transaction report: wired the company-scoped `/reports/expense-transactions` API into searchable Books with period filters, CSV/PDF export and server-returned newest-first rows. Worker validates date periods and `limit`/`offset`, joins the category on matching tenant, and Android loads 500-row pages through Load Older with company/session/generation checks. Added Worker and Android presentation/PDF layout coverage. Expense Item Report remains unavailable because expense transactions have no item association. No posting behavior changed; verification is pending in the user's separate AI console.
- Goal resumed: continue the full 66-ID Android prompt audit and shortcut destinations from Partial/Missing; current tracker is 33 Exists / 29 Partial / 4 Missing. Stable release v1.1.44 is already published, but does not complete this objective. The historical duplicate `login_failed` resource is absent in the current checkout. The user approved additive D1/Worker API changes and selected an invite-only Party Network. The user’s `instructions` file asks that build/test commands be run in their separate AI console; Java, Gradle and `android/gradlew` are not available here.

- Release checkpoint: `logs_128980376710.zip` exposed Kotlin compile errors, fixed in `ac71295`. Report-test expectations were corrected in `3f3be61` and `64c18d4`; API-24-incompatible `LocalDate` calls were replaced in `b587694`. Stable tag `v1.1.44` has now passed signed APK assembly/validation, OTA publication, GitHub Release upload and artifact upload in run `47809114748`. APK: https://github.com/saikatx21/hisab/releases/download/v1.1.44/hisab-v1.1.44-release.apk. Untagged Codemagic branch builds do not publish the OTA manifest; the tagged release workflow did. The broader 66-ID audit remains active at 33 Exists / 28 Partial / 5 Missing.

- F-97 background refresh recovery: ReportRefreshWorker now propagates coroutine cancellation and returns WorkManager retry after thrown product, party or report fetch failures; successful cached snapshots and tenant scoping are unchanged. git diff --check passes; build/tests not run.

- F-97 offline queue recovery: SyncWorker now propagates coroutine cancellation both during queued-sale drain and catalog refresh after a permanent rejection; actual network/API failures retain their existing retry/log behavior. No posting or ledger semantics changed. git diff --check passes; build/tests not run.

- F-07/F-97 loading-state pass: added a shared indeterminate spinner card and used it for Home, Dashboard, Items startup, item stock-movement reports, Party directory/details/balance reports, Services, Bank Accounts, finance directories, linked companies, Godown Management, Recycle Bin, other-income history, Books reports and bank-account transaction history. Existing empty/error states retain their icon treatment. `git diff --check` and parsing all 104 Android XML files pass; no Gradle build/tests run.
- F-97 Recycle Bin now retries thrown fetch errors and closes if the company/auth session changes while loading. Party Groups now shows a spinner while fetching, has a persistent retry for null or thrown fetch failures, and dismisses the directory if its sign-in session changes. Company Users now shows shared loading/empty/error states, retries thrown and null fetch failures, and dismisses the directory if the company or auth session changes during a request. Global Search now shows per-section loading progress instead of a temporary no-matches result during initial item/party fetches; same-session matching results stay visible during refresh, and access/session handling remains scoped. Static verification pending; build/tests not run.
- F-95 short resource-label pass corrected item/stock states, stock adjustment labels, import/update/export actions, bank/account labels, business-card fields, Home/Stock and Dashboard labels. Only label-like copy changed; explanatory sentences were left intact. `git diff --check`, parsing all 104 Android XML files and checking Kotlin `R.string` references pass; build/tests not run.
- F-90 Invoice Numbering dialog now installs its Save handler before display, disables Save until the existing numbering is loaded, provides an in-dialog retry if that read fails, and fences responses by company/auth session. Update behavior and numbering rules are unchanged. Static checks pending; build/tests not run.
- F-97 Admin list fetches for finance directories, Godown Management, linked companies, company users, Other Income and Recycle Bin now discard stale company/session results and close stale dialogs even when requests throw; active-session failures retain retry UI. Party Groups also fences thrown failures by company/session. `git diff --check` and XML parse pass; no Gradle build/tests run.
- F-07/F-97 Items godown picker now keeps an indefinite Retry action after local pending-queue or server location reads fail, rethrows cancellation, and drops responses from stale company/auth sessions. `git diff --check` pending; build/tests not run.
- F-07 stock refresh and inactive-item fetches now rethrow coroutine cancellation; real fetch exceptions continue through existing Retry/last-cache behavior. No stock values or accounting behavior changed. Static checks pending; build/tests not run.
- F-95 dynamic label pass title-cased report loan/asset facts, sync-queue statuses, dashboard queue labels, item-selection count, Books category labels, and profile readiness fields. Explanatory instructions remain sentence-cased. Static checks pending; build/tests not run.
- F-07 POS now shows a small inline spinner only while no local catalogue rows are available, hiding it after cache load or refresh completion. This complements pull-to-refresh; all 104 Android XML files parsed and `git diff --check` passed.

- F-07 POS item catalogue now has pull-to-refresh through cache-first `loadCatalog()`. Refresh stops its indicator through `finally`; offline data and live-cart pricing behavior remain unchanged. `activity_main.xml` parsing and `git diff --check` pass; Android build/tests not run.

- F-95 Kotlin UI sweep: POS dialog and quantity-unit copy plus cart stepper labels now use string resources; dashboard accessibility descriptions use `displayName`. All 104 Android XML files parse, 1,248 unique app string references resolve, and `git diff --check` passes; financial behavior unchanged.
- F-95 layout sweep: moved checkout and item-create hardcoded labels/hints to Title Case string resources. Recursive scan leaves only the Hisab brand and `Qty 1×` shorthand inline; all 104 Android XML files parse, all 139 layout string references resolve, and `git diff --check` passes.
- F-95 accessibility-copy pass: device snapshot spoken descriptions and signature drawing hint now use Title Case. Resource XML and diff checks pending.

- F-95 short-copy sweep: corrected POS accessibility labels, search/party/sign-in hints, 2FA and invoice-series hints, and short business/accounting labels. All 5 string XML files parsed and `git diff --check` passed; remaining dynamic labels and full static-copy review are open.
- F-95 resource-label sweep: corrected Title Case for settings/Home/stock search hints, company-link labels, godown name, and bank-account, loan and fixed-asset fields. `strings.xml` parsed and all 19 targeted resource IDs were found; `git diff --check` passed. F-95 remains partial pending the broader app-wide copy audit.
- F-95 POS accessibility sweep: product tile descriptions now use `displayName`; quantity-stepper actions use Title Case; signature-capture accessibility text is a string resource. `git diff --check` and `strings.xml` XML parsing pass; no sale behavior changed. Remaining app-wide text audit is open.
- F-07 Books loan-statement and report dialogs use a 2dp fading scrollbar inside the scroll area, including Stock Summary; Stock quick-actions/item-report menus and the theme-choice dialog now match. `git diff --check` passes; no report values or fetch logic changed.
- F-07 Items Categories/Units groups show a 2dp fading vertical scrollbar, matching Home, catalogue and pushed-page lists. Remaining ScrollView instances were inventoried; those not configured are form containers. F-07 remains Partial pending the screen-by-screen loading/error/refresh audit.
- F-97 non-admin company details now switch the dialog action to Retry after a failed read; retry is guarded by the original auth session and repeats only the company-profile GET.
- F-97 Business Profile error state: when the company-scoped profile/settings read fails, the admin preview now exposes Retry and reruns the existing `fetchBusinessCardProfile()` path. Save/share stay disabled until data loads; no profile data is changed. `git diff --check` pending.
- F-16 shortcut audit: confirmed Home Show All already uses a 3-column `BottomSheetDialog` with close control, scrim and swipe-down dismissal; no duplicate sheet was added. Remaining F-16 gaps are unsupported Bill-wise P&L, transaction SMS settings and unposted orders in Day Book.
- F-07 Party refresh now preserves the user’s current search and customer/supplier filter while reloading the server list. Successful import remains the explicit reset path so newly imported rows are visible. `git diff --check` passes; Android build/tests not run.

- The active objective is to re-audit all 66 IDs in `designs/final/AI_IMPLEMENTATION_PROMPT.md`, including shortcut destinations, and implement the requested features in the Android app while respecting the later user instruction to remove the item-share button. Current audit table: 33 Exists, 29 Partial, 4 Missing; shortcuts are covered by the feature rows and inventoried separately.
- F-95 name-input audit: traced Android name fields and save paths; visible company, merchant, party, item, location, bank, user, lender, asset and category names normalize on blur/save/render. Invoice series and other codes remain identifiers. No unformatted user-name field was found in this sweep; F-95 remains Partial pending the full dynamic-string audit.
- F-95 report-category audit: item-category activity headings now use the shared display formatter; report values and grouping remain unchanged. `git diff --check` passes.
- F-95 overline audit: removed automatic all-caps rendering from the shared overline style, which had overridden Title Case in the Home kicker, Stock Info heading and theme section labels. Values/IDs remain untouched. `git diff --check` and XML parsing for the touched style/layout files pass; Android build was not run.
- F-95 audit follow-up: signup company-name entry now title-cases on blur; POS sync-queue statuses, sale payment-mode labels, bank-register payment modes and Home party types use consistent formatting. IDs, usernames, VPA addresses and accounting values remain unchanged. F-95 stays Partial because static copy and additional dynamic user-facing strings still need a complete audit. `git diff --check` and Android `strings.xml` parsing pass; tests/build not run per current session instructions.
- F-95 static-label sweep: corrected Title Case in Home, Stock, Party, business-card, report-action, theme, Services and dashboard resources, including the all-caps “STOCK INFO” and service state chips. Descriptive sentences and error explanations remain sentence-cased for readability. Audit remains partial; resource XML parsing and diff checks to be rerun for this slice.
- F-95 report/security label sweep: applied Title Case to report names and table headers plus sign-in, 2FA, update, company-management and account-action labels. No report values, filters, dates, or accounting behavior changed. All five string XML files parse and `git diff --check` passes; the app-wide wording audit remains open.
- F-95 formatter edge case: the shared name formatter now capitalizes each hyphen-separated word component (for example `saikat-das` → `Saikat-Das`) while retaining apostrophes, mixed-case brands, IDs and known acronyms. `git diff --check` and all five string-resource XML parses pass; Kotlin compilation/tests were not run.
- F-95 confirmation/queue sweep: item and party deactivate/delete prompts, queue headings, POS sale/review labels, payment prompt, report headers and bank/company labels now follow Title Case. The out-of-balance warning remains sentence copy. No transactional behavior changed.
- F-97 Home retry gap: a failed initial fetch in the Party Statement picker now shows an indefinite Snackbar with a Retry action that reopens the same company/session-scoped fetch flow. Previously it showed only a brief, non-actionable message. Static diff check pending; no balance or ledger behavior changed.
- F-97 device snapshot gap: More now shows Retry if reading the local item/pending/rejected counts fails; it reruns the same company-scoped Room read and clears stale error/loading state first. No data is changed.
- F-97 Services cache gap: when the local service-catalogue cache cannot be read, its error state now offers Retry through the existing `loadWorkspace()` flow. Empty catalogue results and remote refresh behavior are unchanged. `git diff --check` passes; Android tests/build were not run.
- F-66 complete in source: profile now supports drawn or uploaded signature artwork, bounded and normalized to a small PNG, saved through the existing company-scoped `/settings` path with server-side encryption and validation, and rendered in the shareable business-card preview. The signature is not used to sign invoices. Updated `docs/ARCHITECTURE_MAP.md` for the new `SignaturePadView.kt`. Static checks pending; Android compile unavailable in this workspace.
- F-79 loan statement now pages through the company-scoped payment history in 100-row chunks, with an explicit Load Older action. Worker accepts validated `offset` and optional `probe_more=1`, keeps the previous JSON array shape, and continues ordering by transaction date then ID; Android refresh restarts at the newest page and stale company/session replies are discarded. No ledger entries or payment calculations changed; date-range filtering remains. Static checks pending; no Android compile available.
- F-65 profile slice: added closed, descriptive Business Type and Business Category options to the company-scoped settings editor, their independent “Show on card” switches, and display on the business card preview. These fields do not affect GST or posting behavior. Books Beginning Date remains open: before implementing it, define whether it only describes profile metadata or changes opening-balance/report-period behavior. Worker syntax, resource XML parsing and `git diff --check` pass; Android compile is unavailable in this workspace.
- Finance flow live-state check (read-only Wrangler, 2026-12-07): `wrangler d1 migrations list pos --remote --config worker/wrangler.jsonc` reported only `0054_sale_payment_bank_account.sql` pending, so the bank/loan/fixed-asset table migrations are applied remotely. The latest listed `pos-api` deployment is 2026-12-06. Migration 0054 adds the UPI/card sale-payment destination column; it has not been applied, so those payment links cannot yet appear in bank-account transaction history in production. No production change was made. Source inspection found the Android create forms and matching Worker routes, but the live inability to create a record is not reproduced without the failed request/error text.
- Settings search now has a direct Bank Accounts shortcut for admins; it opens the existing account creation and UPI/card linking screen. No API, posting behavior or ledger data changed. Static source/resource checks pending. Finance-entry code is on the branch, but `v1.1.42` predates it and Worker migration `0054` is not deployed; production rollout remains unapproved.
- Party directory now reports a failed server refresh while retaining same-company cached party rows; the existing visible Refresh button retries the same load. Added localized failure copy. F-97 remains Partial pending other list and background-sync paths. Static checks pending.
- Item details now keeps a failed live inventory refresh visible in an indefinite Snackbar with Retry; the action reuses the same company/session fetch path and keeps unavailable values labeled as such until success. F-97 remains Partial; static checks pending.
- Party-ledger fetch errors now offer Retry in addition to Close, repeating the same party-scoped read and preserving the existing edit/refresh flow. No balances or postings changed. F-97 remains Partial; static checks pending.
- Bank Accounts now puts a direct Retry action on the payment-link settings error row; it reloads the account list and both UPI/card links. No links or sale data are modified by retry. F-97 remains Partial; static checks pending.
- Business Profile F-64 slice: the admin company-card editor now includes primary and alternate phone, email, PIN code and business description, and persists whether GSTIN appears on the shareable card via existing company-scoped settings. Existing legal name, phone and address behavior is preserved. Tax identity fields remain read-only; no tax, posting or schema behavior changed. `node --check worker/src/index.js`, XML parsing and `git diff --check` pass; Android compilation is unavailable here because Java, Gradle and the Android wrapper are absent.
- Prompt audit correction: F-67 is now Exists. The profile editor's Save/Cancel buttons remain outside its scrollable field body, successful saves show feedback, and the editor closes back to the profile preview. Audited current totals: 27 Exists, 33 Partial, 6 Missing.
- Visiting card audit: F-61's gap is now only the missing uploaded logo; the profile-contact fields above render into the existing PNG preview/share card. No image or upload path was invented.
- F-62 complete: the profile preview now shows a styled tip banner and a contact-readiness meter based on saved business name, primary phone, email, address and PIN code. Optional alternate phone/description and tax identity are not misrepresented as compliance requirements. XML parsing and `git diff --check` pass. Audit totals: 28 Exists, 32 Partial, 6 Missing.
- Prompt check confirms F-61 requires a logo placeholder, not an upload; the app's initial-based placeholder plus image preview/share and the expanded contact fields meet that line. F-61 is now Exists. Corrected totals: 29 Exists, 31 Partial, 6 Missing.
- F-90 search coverage: added a direct Company Profile/GST entry that opens the existing read-only/admin profile surface. General, Transaction, Invoice Print, User Management, Party, Item and Bank Accounts are also searchable. SMS and reminder settings remain unimplemented because no backed controls exist. The search-entry change itself does not alter tax settings.
- F-65 tax identity slice: the Business Details tab now displays and lets admins edit the seller GST state and existing registration mode through the already validated `/settings` endpoint. The form warns that choices affect future GST handling; it does not modify posted vouchers. State-code labels follow the GST Council's published state-code material and include the currently supported/legacy codes accepted by `normalizeStateCode`. Category, Books Beginning Date and their visibility controls remain. `node --check worker/src/index.js`, XML parsing and `git diff --check` pass; Android compilation is unavailable because the local Java/Gradle toolchain is absent.
- Business card empty-state copy now says “No business contact details” rather than mentioning only phone/address; the preview supports email, PIN code and description too.
- F-47 complete: Stock Summary now has an “Only items with stock” filter in addition to its date presets, and displays item-name rows with a filtered Total quantity/value row. The Worker applies `filter=in_stock` and recomputes totals from server stock rows using milli-unit quantity and integer-paise summation, including inactive items with stock. `node --check worker/src/index.js`, Android resource XML parsing and `git diff --check` pass. Audit totals: 30 Exists, 30 Partial, 6 Missing. Android compile remains unavailable locally.
- F-64 complete: GSTIN is now editable in the admin profile editor, uses the existing company-settings validation and encryption path, and keeps the “Show GSTIN on card” switch available when a value is entered. Contact fields remain in the same editor. No posting calculation, state/registration setting, or historic voucher is modified. Audit totals: 31 Exists, 29 Partial, 6 Missing.
- Books/report load failures now show the shared empty-state treatment and a Retry action that reuses the selected report period and existing server fetch/cache path. F-97 remains Partial because other dynamic lists and background-sync errors still need coverage. `git diff --check` on the touched app files and XML parsing pass; Android compilation is not available locally.
- Bank-account transaction history now keeps its dialog open while retrying a failed company-scoped read; stale company/session responses close the dialog instead of displaying another company’s results. F-97 remains Partial because other dynamic lists and background-sync errors still need coverage. Targeted source/resource checks pass; Android compilation remains unavailable locally.
- Dashboard refresh failure now appears above the report-backed figures with a Retry action. Partial cached snapshots remain visible and missing figures continue to say unavailable; no on-device financial totals are calculated. F-97 remains Partial. `activity_main.xml` parsing and `git diff --check` pass; Android build/tests not run.
- Stock refresh and inactive-item load failures now expose a persistent Retry action instead of only a brief message. Retry repeats the existing server fetch and keeps cached catalogue data intact on failure. F-97 remains Partial; static verification pending.
- Books now labels a failed refresh when a valid cached report stays on screen, with an in-place Retry button above the report. A missing/invalid cache continues to use the empty error state and Retry row. F-97 remains Partial; static verification pending.
- The company legal name passed into report PDF generation now uses the shared display formatter, matching the app’s Title Case display rule without rewriting the saved company name. F-95 remains Partial pending the remaining dynamic text/input audit.
- Party Group names in the party edit dropdown now use the same display formatter; group selection still stores and resolves the original group ID. F-95 remains Partial pending the rest of the dynamic text/input audit.
- P&L expense-category names and stock-detail movement types now use the report presentation formatter; free-form narration and voucher references remain unchanged. F-95 remains Partial pending the remaining report labels and inputs.
- The shared display formatter now preserves the required mixed-case `PnL` token instead of converting it to `PNL`; ordinary words still use Title Case. F-95 remains Partial pending the rest of the text-surface audit.
- Bank-account, lender and fixed-asset name/category fields now title-case on blur and again before their existing create requests. No stored finance or ledger amounts are changed. F-95 remains Partial pending remaining user-visible text/input surfaces.
- Stable release follow-up (2026-12-06): branch `feat/p6-secure-onboarding` passed GitHub Android tests, signed release assembly, lint and package validation on `45807ae`. Tag `v1.1.42` then passed APK signature/package validation, OTA publication and GitHub Release upload. APK: https://github.com/saikatx21/hisab/releases/download/v1.1.42/hisab-v1.1.42-release.apk. GitHub release run: https://github.com/saikatx21/hisab/actions/runs/47684211996. The broader 66-ID prompt remains active.
- Services retry slice (2026-12-06): service catalogue, rate-card, project and timesheet panels now expose Retry when their existing reads fail; Retry reloads through `loadWorkspace()`, while empty results and pull-to-refresh keep their existing behavior. F-97 remains Partial pending a complete list-state audit. `git diff --check` passed; Android tests/build are running in CI.
- Finance-entry and payment mapping slice (2026-12-06): Android now exposes Add Bank Account, Add Loan (new disbursement) and Add Fixed Asset (new purchase), using the existing admin-only Worker routes and server ledger posting. The bank directory can link UPI and card to active company bank accounts and view account transactions. Migration `0054_sale_payment_bank_account.sql` snapshots each linked destination on `sale_payments`; the sale keeps its single balanced voucher, and the bank register/account history includes that payment without a second deposit voucher. Regression tests: `node --check src/index.js`, `node --test test/banking-http.test.js` (7/7), `node --test test/new-reports-http.test.js` (5/5), and `node --test test/api-recovery.test.js` (18/18) pass with test encryption environment. `git diff --check` passes. Android compile/build remains pending because Java/Gradle are not installed in this workspace. No migration has been applied remotely and Worker has not been deployed.
- Godown Management UI slice (2026-12-06): Menu now lists company-scoped locations from the existing `GET /locations`, supports pull-to-refresh/retry/empty states, and allows inventory writers to add a location using the existing `POST /locations`. Server permission checks and company scoping remain authoritative; no Worker code, API contract, migration, stock balance or ledger logic changed. F-50 remains Partial; the Godown destination is implemented, while online store, loyalty and other missing destinations remain. F-97 remains Partial with these list states added. `git diff --check` passed; Python XML parsing passed for `strings.xml`. Android compile is unavailable because Java is absent from this environment.
- Party statement retry slice (2026-12-06): when the existing company-scoped party-ledger read fails, Party Details now shows a Retry row alongside the error state; it reuses the current fetch path and existing pull-to-refresh. No balances or entries are synthesized. F-97 remains Partial; broader list-state coverage is still incomplete. `git diff --check` and strings XML parsing pass; Android compile is unavailable because Java is absent.
- Home list recovery slice (2026-12-06): transaction and party load failures now have separate error copy and a visible Retry row that reruns the existing company-scoped Home refresh. This replaces the misleading transaction failure text previously shown for party errors. F-97 remains Partial; additional list and sync failure paths still need audit. `git diff --check` and strings XML parsing pass; Android compile is unavailable because Java is absent.
- Title Case acronym follow-up (2026-12-06): the shared display formatter now preserves domain acronyms and date tokens used by the app (`FIFO`, `DR`, `CR`, `VPA`, `DD`, `MM`, `YY`, `YYYY`, plus common URL/JSON/PIN forms) instead of lowercasing them at dynamic-label call sites. Stored data and identifiers are untouched. F-95 remains Partial pending a full visible-label/input audit. `git diff --check` passes; Android compile unavailable because Java is absent.
- Business card image share (2026-12-06): the existing admin company-card preview now shares its rendered card as a PNG through Android's chooser. The preview is moved to its visible Basic Details tab before capture; FileProvider exposes only the dedicated `business_cards/` cache folder, old cache images are pruned after 24 hours, and sharing grants read-only URI access. No server fields, contact data, or company settings changed. F-61 remains Partial because no email or uploaded-logo source exists. `git diff --check` and XML parsing for `strings_party.xml` / `file_paths.xml` pass; Android compile unavailable because Java is absent.
- Expense Categories slice (2026-12-06): signed-in admins can open Menu → Expense Categories, browse the existing company-scoped category list, then open each category’s recorded transaction history. Both screens use refresh/retry and distinct loading, empty and error states. Android validates IDs and paise amounts and displays server values without posting or local expense calculations. F-50 remains Partial for unsupported menu destinations. `git diff --check` passed; Android compile unavailable because Java is absent.
- Loan Statement slice (2026-12-06): Books → Loans & Assets now includes a searchable Loan Statement shortcut. Admins choose a company-scoped loan and view its recorded payment date, mode, total, principal and interest from the existing Worker route, with refresh/retry/empty/error states and session/company checks. The Worker caps results at 500 and has no range filter or pagination, so F-79 remains Partial. No principal/interest is recalculated on Android; `git diff --check` passed, Android compile remains unavailable because Java is absent.
- Other Income register slice (2026-12-06): admin users now have a read-only Other Income destination in Menu → My Business, using the existing company-scoped `GET /other-income` route. Rows display server-recorded date, amount, mode and narration; refresh, retry, empty/error states and company/session guards are included. No posting or local amount aggregation was added. F-50 remains Partial for unsupported menu destinations. `git diff --check` and XML parsing passed; Android compile unavailable because Java is absent.
- Loan/fixed-asset directory slice (2026-12-06): admin users can now open read-only loan-account and fixed-asset lists in More → Cash, Bank & Assets, using the existing tenant-scoped `GET /loan-accounts` and `GET /fixed-assets` routes. Loan EMI/outstanding and asset cost/accumulated depreciation are rendered from server values; the client performs no depreciation, balance or posting calculations. Lists include refresh/loading/empty/error/retry states and tenant/session guards. F-51 remains Partial for cheques. `git diff --check` and XML parsing passed; Android compile unavailable because Java is absent.
- F-42 catalogue data gap: `GET /items` now includes company-scoped `purchase_price_paise`; Android `PosApi` already parses it and Room v9 caches nullable purchase prices. Added a regression assertion and cross-company value checks in `worker/test/api-recovery.test.js`; `node --check src/index.js` and `node --test test/api-recovery.test.js` pass (17/17). F-42 remains Partial because the user's later instruction removed item sharing and the app has no reserved/available-quantity source.
- Existing foundations remain: Room v7→v8 party cache, v8→v9 bounded report snapshots, cache-first Home/Parties/Dashboard/Books, and offline queued-sale sync via `SyncWorker`. No local posting/balance calculations were added. The Android code already includes the four-root-tab shell (Home, Dashboard, Items, Menu; Books is a pushed destination), interactive Dashboard, grouped Stock actions, report search/pinning, profile/settings, and many launcher/in-screen shortcuts; the fresh audit must verify each prompt row and whether its destination actually works.
- Local database/background sync follow-up: added `recentReportSnapshots(scope)` and extended `ReportRefreshWorker` to restore the existing encrypted session, check admin role/company scope, refresh the active-item catalogue and scoped party cache, and periodically refresh up to 12 cached report routes while connected. Each catalogue/party cache is replaced only on a successful response and after a tenant-scope recheck; catalogue replacement runs atomically only while the offline sales queue is clear so server stock cannot erase local queued-sale decrements. Scheduled from the Android shell on resume; no new table/migration and no local financial calculations or postings. `SyncWorker` continues handling queued offline sales. Android signed release verification passed on commit `3f2c65b` and tag `v1.1.40`; the background cache refresh is included in that release.
- Home offline snapshot follow-up: Home now reads its current-month sales register plus company-scoped server debtor and creditor report snapshots from Room before its network refresh. The two party-balance sides are treated as a pair, use server values only, and fall back together to the same saved company snapshot; stale company state is cleared when the signed-in scope changes. Added `HomePartyBalanceCachePolicyTest` for fresh/cache selection and valid empty reports. The background cache worker refreshes the same `/reports/` keys. Android signed verification passed on commit `3f2c65b`.
- Home shortcut follow-up: the transaction Show All grid opens Bank Accounts, Recycle Bin and Invoice Print Settings through working destinations. Bank Accounts uses the existing company-scoped Worker list, displays masked account numbers, and links to the existing Bank Register; it shipped in v1.1.41. Batch A–C remains in progress; Bill-wise P&L and SMS settings remain unsupported.
- Release verification follow-up: commits `a2efebc` and `3f2c65b` are pushed. GitHub Actions and Codemagic passed signed verification after the `HomeFragment.parsePartyBalances` type-inference fix; tag `v1.1.40` is published.
- Worker verification: `node --check worker/src/index.js` and `node --test worker/test/api-recovery.test.js` pass (17/17). `npm run test:unit` was invoked via its equivalent Node test arguments and reported 690/693; three auth-session tests return HTTP 500 in this local runtime, outside the changed Worker list-items query. The Worker list change was pushed but not deployed.
- Home Bank Accounts follow-up (2026-12-06): added `BankAccountsFragment` on the existing company-scoped `GET /bank-accounts` API. Home transaction Show All and More now open the account directory directly for admins; account numbers are masked, active state is shown, and balances remain in the existing Bank Register. Added masking policy tests. Commit `70d4504` passed GitHub signed Android tests/build/lint/APK validation (run [47634780571](https://github.com/saikatx21/hisab/actions/runs/47634780571)). Stable tag `v1.1.41` was published; signed release and OTA workflow created the GitHub release and APK at https://github.com/saikatx21/hisab/releases/download/v1.1.41/hisab-v1.1.41-release.apk. Codemagic tagged-build status was not accessible in this session. F-16 remains Partial for unsupported Bill-wise P&L and SMS settings.
- Home Party Settings shortcut (2026-12-06): both the Party Quick Link and Party Show All entry now open the existing party-management screen directly rather than landing on the generic More tab first. This closes a navigation detour only; no new party-settings behavior or server data was added.
- Business-card profile slice (2026-12-06): `MoreFragment` now offers an admin-only edit dialog for legal business name, phone and address; `PosApi.updateBusinessCardProfile()` writes only those already-whitelisted fields to the current company’s `/settings` endpoint. GSTIN stays opt-in and unchanged; no Worker/schema change. Updated F-61/F-63/F-64/F-67 audit notes. Android compilation/runtime verification is pending.
- Audit correction (2026-12-06): rechecked prompt F-44 against `BookReportKind.ITEM_ACTIVITY` and `BookReportPresentation.itemActivity()`: Item Wise P&L is already backed by the server's gross-profit report and exposed in Books/Stock report shortcuts. The remaining F-44 gap is custom additional item fields; item sharing remains removed by the user.
- Profile setup progress slice (2026-12-06): Business Card now shows an accessible readiness meter and tip based only on whether business name, phone and address exist. It does not claim tax/legal profile completeness. F-62 moved Missing→Partial; audit snapshot is now 25 Exists, 34 Partial, 7 Missing. Static checks pending; Android compile/runtime verification remains unavailable locally.
- Godown filter discovery (2026-12-06; superseded by the approved implementation below): initial review showed the existing catalogue and location-list responses lacked per-location quantities, so a client-only filter would have been misleading. The user approved an additive company-scoped Worker response using existing FIFO-lot locations.
- Godown filter implementation (2026-12-06): after the user's approval, added company-scoped `GET /items/location-stock`, aggregating existing FIFO lot milli-quantities and carrying values by location without a schema migration or on-device stock arithmetic. Android Items now selects All Godowns or a specific location and uses server quantities in catalogue stock filters; Item Details can switch its stock quantity/value to a selected location. F-45/F-46 remain Partial for other prompt gaps. The selector now blocks during pending offline sales, since the server FIFO snapshot cannot include local queued decrements; it checks the queue before/after fetching, resets an existing location filter on resume, and keeps the Room catalogue displayed when a server refresh is refused due to queued sales. `git diff --check`, `node --check worker/src/index.js`, and Android XML parsing pass; Android compile/runtime verification remains unavailable locally. No production Worker deploy or Android build has occurred.
- Batch A–C feedback follow-up: party and item create/edit/group/deactivate/transaction, photo-upload, and stock-adjustment confirmations now use the shared 2.5-second Snackbar helper instead of transient Toasts. F-06 remains Partial because other screens/actions do not yet share this feedback pattern or anchor it to their FAB. `git diff --check` passes; Android compilation remains unavailable locally (JDK/Gradle absent).
- All Parties Report follow-up (2026-12-06): Home Party Show All now opens a searchable report of all company-scoped parties, including inactive records, with party type/code and server-calculated debtor/creditor balances. The existing reports omit zero-balance parties, so their missing IDs are displayed as server-reported zero; the app does not calculate balances. Added specific loading failure/empty-state wording. F-25/F-71 remain Partial because other listed party reports and loyalty/network/reminder features have no backed data or route. `git diff --check` passes. No Android build run: this checkout has no local JDK/Gradle, and the current implementation slice is not yet at the 3-batch release gate.
- Books report discovery follow-up (2026-12-06): added All Parties Report to the searchable Books → Party Reports group, including title matching and direct navigation to the same company-scoped report used by Home. F-71 remains Partial for unsupported report types. Static `git diff --check` passes; no Android build run.
- Shared success feedback follow-up (2026-12-06): success confirmation for company export/delete/sign-in/switch/user creation, UPI, invoice/print settings, company linking, party restore and sign-out now uses `Sections.success`; item photo upload, catalogue refresh and spreadsheet template saves use the same helper. The helper anchors Snackbar above the visible pill action when one is present. Error/loading messages remain unchanged; The 2FA-enabled Toast remains because the recovery-code dialog opens immediately after confirmation; other remaining Toasts are loading/error feedback. F-06 remains Partial. `git diff --check` pending; Android build unavailable locally.
- All Transactions shortcut follow-up (2026-12-06): Home Transaction Show All and searchable Books now expose “All Transactions” through the existing company-scoped Day Book endpoint. It lists every posted voucher and ledger line in date order without adding a server route or recalculating financial values; unposted orders are not included. F-16/F-70 remain Partial because Bill-wise P&L, transaction SMS settings, and unposted-order reporting are unsupported. `git diff --check` passes; Android build/tests not run in this slice.
- Party Statement picker refresh follow-up (2026-12-06): the searchable Home picker can refresh its tenant-scoped party rows in place using `fetchParties()`, preserves its current query, updates Home’s cached list, and retains old rows with an inline error when the request fails. Session/company checks and a request generation prevent stale results. F-07 remains Partial. Static verification pending; Android compilation unavailable because Java is missing.
- Company user refresh follow-up (2026-12-06): the admin-only company-user dialog now wraps its existing list in SwipeRefreshLayout and reloads through `fetchCompanyUsers()`. Loading, empty, failure and retry states remain; generation checks ignore stale responses and the indicator is cleared on all exits. Static verification pending; Android compilation unavailable because Java is missing.
- Title Case input follow-up (2026-12-06): added a shared focus-loss formatter to party create/edit names, item create/edit names, and the business legal-name editor. Existing save-time normalization remains as a second guard; IDs, usernames and unit codes are unchanged. F-95 remains Partial pending audit of other user-input/dynamic text fields. Static verification pending; Java unavailable for Android compilation.
- Title Case item unit follow-up (2026-12-06): item tiles, cached/live stock labels and Item Details now title-case visible unit labels; service and empty stock-summary labels also follow Title Case. Stored unit codes and filter values remain unchanged. F-95 remains Partial because user-input and remaining dynamic text surfaces need a complete audit. Static verification pending; Java is unavailable for Android compilation.
- Recycle Bin refresh follow-up (2026-12-06): the admin Recycle Bin now keeps inactive parties in a refreshable list, with loading/empty/error/retry states and confirmed restore through the existing endpoint. Successful restore reloads the list; no party or ledger data is mutated directly. Static verification pending; Android compilation unavailable because Java is missing.
- F-63 company profile tabs (2026-12-06): `showCompanyProfile()` now separates Basic Details from Business Details. Business Details shows only verified company code and GSTIN values from the existing admin settings response; it does not surface seeded tax/state defaults as confirmed profile data. Save behavior remains limited to the existing legal-name/phone/address API. F-63 moved Partial→Exists; F-64/F-65 remain Partial. Static verification pending; Java is unavailable for Android compilation.
- F-45 Items app-bar slice (2026-12-06): moved the existing catalogue filter into the shared header and added Items-only Settings and Stock Actions overflow buttons; hidden-by-default shared header actions leave other screens unchanged. Filter opens the existing stock filter, Settings routes to the existing Menu/settings hub, and overflow reuses the grouped Stock Actions sheet. F-45 moved Partial→Exists. XML parsing and `git diff --check` pass; Java is unavailable for Android compilation.
- F-11 audit correction (2026-12-06): verified the Home Transactions quick-link card contains and routes Add Transaction, Sales Register, Transaction Settings and Show All as requested; status corrected Partial→Exists. Current audit is 25 Exists, 34 Partial, 7 Missing.
- Pull-to-refresh follow-up (2026-12-06): the approved AndroidX SwipeRefreshLayout now refreshes party statements (`fetchPartyLedger`) and party balance/dashboard drill-downs (`fetchPartyBalances` and, for All Parties, the existing party list; company users refresh in their existing dialog. Refresh retains the report search query and uses session/admin and generation guards. F-07 remains Partial because other dynamic detail/report lists still need coverage. `git diff --check` passes; Java is unavailable locally, so Android compilation cannot run.
- Item name casing follow-up (2026-12-06): item names prefilled in the edit form now use the same `displayName()` formatter as catalogue rows and details, so an existing “Saikat das” style name is presented as “Saikat Das” while saving still uses the user's current field value. F-95 remains Partial because normalization is not universal. Static checks pending; no Android build/tests run in this slice.
- Business card follow-up (2026-12-06): the existing admin-only `/settings` response supplies company-scoped phone, address and GSTIN, alongside shop name/code. Added an Android card preview and explicit “Show GSTIN on card” opt-in; Share Card sends only selected, available fields using the native chooser. The existing contract has no email or logo upload source, so F-61 moved Missing→Partial; overall audit is now 22 Exists, 36 Partial, 8 Missing. Static checks pending; no Worker/API contract or schema changes.
- Success feedback styling follow-up (2026-12-06): `Sections.success` now uses a high-contrast dark rounded 2.5-second pill and anchors above a visible root-tab action or POS Charge button. A locally queued sale confirms “saved, waiting to sync” through this pill while the persistent queue status remains visible. Two-factor enrollment reports success after recovery-code dialog dismissal. Remaining Toasts are progress/error messages. F-06 moved Partial→Exists; overall audit is 23 Exists, 35 Partial, 8 Missing. Static checks pending; no Android build/tests run.
- Party item-report shortcut (2026-12-06): added “Party report by items” to Home Party Show All and the searchable Books Party Reports section. Both open the existing company-scoped Item by Party report showing item sales, purchases and returns across parties. No report data or balance calculation was added. F-25/F-71 remain Partial because this report cannot filter to one party and other party reports/features remain unsupported. Static checks pending.
- Root-tab primary actions (2026-12-06): added a contextual Start a Sale pill to Dashboard and More in phone and tablet shells, matching the existing Home/Stock pill actions. It hides for pushed detail/report screens, and the Dashboard/More scroll content receives enough bottom inset to keep its final rows clear. F-05 is classified Exists; Android compile/runtime verification remains pending.
- Report display-name formatting (2026-12-06): applied the shared `displayName` formatter to human-readable party, item, supplier, category, account, location and voucher-type names in report presentations; Home transaction payment modes also use the shared formatter (so UPI retains its acronym). Codes, invoice references, narration, quantities and money remain unmodified. Updated existing stock-transfer name expectations. F-95 stays Partial pending a full screen/input audit. Static checks only; Java/Gradle unavailable.
- Completed the current-code 66-ID prompt snapshot in `docs/AI_IMPLEMENTATION_AUDIT.md`: 22 Exists, 35 Partial, 9 Missing. The table also inventories current Android shortcuts; statuses must be re-audited as each supported gap is closed.
- Delivery update (2026-12-06): v1.1.40 and v1.1.41 on `feat/p6-secure-onboarding` completed GitHub signed release builds, GitHub Release upload and OTA publication. v1.1.41 adds the Bank Accounts directory and shortcut. Codemagic status for v1.1.41 was not independently verified. This does not complete the broader AI prompt goal or count unfinished batches as complete; unsupported/server-dependent items remain explicitly reported.
- Current batch count: 0/3 feature batches complete; local cache/background refresh is foundation work and does not count toward the three-batch release gate.
- Stable release `v1.1.41` contains the current reviewed Android source snapshot and was published to GitHub Releases and the OTA endpoint. The Worker source change is pushed but not deployed. Local Android Gradle/JDK are unavailable. No change to posting, tax, numbering, or database schema was made in v1.1.41.
- Branch is `feat/p6-secure-onboarding`. Preserve unrelated workspace files, secrets, uploaded sheets, and design artifacts. Do not claim the full prompt implemented until all IDs are re-audited and remaining constraints are explicitly resolved.

- Stable release v1.1.40: branch CI run [47632444038](https://github.com/saikatx21/hisab/actions/runs/47632444038) passed tests, signed APK assembly, lint and APK validation; Codemagic build `6b15287e3513aaa98486f950` also passed. Tagged release workflow [47633330937](https://github.com/saikatx21/hisab/actions/runs/47633330937) passed signed build, APK validation, OTA publish and GitHub Release upload; tagged Codemagic build `6b152ad53513aaa984870572` passed and published OTA. APK: https://github.com/saikatx21/hisab/releases/download/v1.1.40/hisab-v1.1.40-release.apk. Overall AI prompt goal remains active at 0/3 planned batches complete.

## Previous resume card — Android Home and Stock UI follow-up — 2026-12-06

- Implemented the requested Android-only Home and Items/Stock UI adjustments on `feat/p6-secure-onboarding`: removed the swipe hint sentence, moved horizontal swipe handling to the full Home screen container, retained the direction-aware transition and selected Transactions/Parties tab highlight, and normalized mixed-case display names such as `SAIKAT DAS` to title case without changing saved values.
- Removed the catalogue share button. Items & Stock Show All now uses grouped tiles; its insights group directly offers Stock Movement, Stock Summary by Item, and Sales / Purchase by Item. The Show All report picker includes these first, followed by the related existing reports. No ledger, Worker, or web behavior was changed.
- Updated `docs/ARCHITECTURE_MAP.md` for the new swipe container and report menu. The existing stock shortcut assertion was updated for the three report tiles.
- Verification: `git diff --check` passes and stale-reference search found no removed Home/Stock view bindings. Local Android compile was unavailable: this workspace has no `java`, Gradle executable, or Android Gradle wrapper. No push or production release was requested. Unrelated user files remain untouched.

## Previous resume card — Android + Worker stable build checkpoint — 2026-12-06

- User clarified the delivery scope: include the native Android app and Worker; leave `web/` untouched. The overall AI implementation goal is paused during this release checkpoint and should remain paused after the stable build until the user resumes it.
- This delivery is on `feat/p6-secure-onboarding`; never push `main`. It includes the current Android feature batch, the matching Worker/API changes and tests, and this progress/architecture handoff. No website, credentials, logs, uploaded sheets, or APK outputs are included.
- Worker verification: `npm run test:unit` passes 693/693. `node --check` passes for the changed Worker modules. Encryption fallback now requires explicit `ENVIRONMENT=development` or `test`; missing/production environments fail closed.
- Android verification passed on the final app source commit `c3db07d97eced44897d4f70dedb022465ec6e802`. Codemagic completed tests, signed release packaging, and APK validation; the signed APK is available at [Codemagic build 6b147b023513aaa98483c725](https://codemagic.io/app/6ac01ff1b9a0ae88a3b994f0/build/6b147b023513aaa98483c725). GitHub Actions run `47568497735` also succeeded and produced the signed `hisab-127-signed-release` artifact (3.32 MB, SHA-256 `8a1339d08c072cdd93e6e237270d7fe30ae4e37eda6c5bb153d503192ca944c9`). This is a branch artifact, not a GitHub Release/tag or separate OTA publication.
- App and Worker changes were pushed on `feat/p6-secure-onboarding`; no `web/` files were changed. The Worker was not deployed to production. The final Android fix replaced the catalog row icon attribute with `app:tint`. Both signed build providers passed on that app source commit: [Codemagic build](https://codemagic.io/app/6ac01ff1b9a0ae88a3b994f0/build/6b147b023513aaa98483c725) and [GitHub Actions run](https://github.com/saikatx21/hisab/actions/runs/47568497735). Worker unit suite had passed 693/693 before push; this follow-up only changes Android resources. The goal stays paused after this release checkpoint.

## Previous resume card — AI implementation prompt audit and F-42 item card follow-up — 2026-12-06

- Created `goal.md` as the active handoff with the objective, provisional counts, pending approval, branch/worktree cautions, verification limits, and source files used. The prompt has 66 IDs; the latest consolidated working inventory is provisional at 7 Exists, 35 Partial, 24 Missing. Older entries have conflicting snapshots, so do a fresh full audit before presenting final counts.
- F-42 local Android work: `ProductEntity` now caches nullable purchase price in paise; Room is version 7 with additive `MIGRATION_6_7`; `PosApi` parses the catalogue field; the item tile shows the cached unit as a theme-aware pill plus sale/purchase/stock values and a share action; `CatalogSharePolicyTest` checks code-to-Hisab-ID fallback. The prompt also asks for Reserved/Available Qty, but no reservation source exists in Worker or Android, so those values are not fabricated. `node --test worker/test/api-recovery.test.js` passes 17/17, changed XML parses, and a SQLite probe confirms existing rows stay NULL and paise round-trips. Android compilation and unit tests have not run because the workspace has no Gradle wrapper/installation.
- API gap found: `GET /items` omits `purchase_price_paise`, although `GET /items/:id` includes it. Asked for approval to add the already-stored company-scoped field to the list response. Until implemented and tested, offline purchase-price caching is incomplete; no Worker API change is claimed.
- Files used: user-supplied `AGENTS.md`, `Indian-BookKeeping-Software-Functional-Spec.md`, this file, `docs/ARCHITECTURE_MAP.md`, `designs/final/AI_IMPLEMENTATION_PROMPT.md`; Hisab app-state and ponytail skill guidance; Android `Db.kt`, `PosApi.kt`, `CatalogAdapter.kt`, `CatalogSharePolicy.kt`, `item_catalog_row.xml`, `strings.xml`, `CatalogSharePolicyTest.kt`; Worker `index.js`, `api-recovery.test.js`. See `goal.md` for files from earlier implementation slices.
- Current branch is `feat/p6-secure-onboarding`. The worktree contains unrelated and sensitive untracked files; no broad staging, commit, push, or stable APK build has occurred in this batch.
- Worker regression follow-up: full `test:unit` initially exposed three stale field-encryption fixtures missing migration `0052_item_party_attribution.sql` (the new party activity query needs the party links) and one assertion expecting bank account creation to echo the sensitive account number. Updated the fixture and verified the proper API boundary: create omits the number while authenticated detail read returns it decrypted. Focused `node --test test/field-encryption.test.js` passes 16/16; full Worker `test:unit` passes 693/693.

- Items Show All report shortcuts (2026-12-06): the grouped Stock tools menu now opens the existing Item Wise P&L and Low Stock report screens directly, alongside Stock Summary. These reuse the existing report routes and do not add calculations or API calls per item. Updated StockQuickActionPolicyTest expectations; Android tests remain unrun because Gradle is unavailable locally. F-44 remains Partial because Additional Fields and other reference actions do not have supported screens.
- Home party activity follow-up (2026-12-06): GET /parties now returns the most recent company-scoped activity date from opening balances, sales, purchases, and receipts/payments. Home party rows display it as DD Mon, YY, or show No Transactions Yet. Added a regression case that checks newer sales win and a later date in another company is excluded; updated both master and ledger test fixtures for the additive response fields. node --test worker/test/party-ledger-http.test.js worker/test/parties-http.test.js passes 38/38. This resolves F-22’s missing last-transaction date; F-23 network markers remain open because no network-link relationship exists in the current data model.
- Invoice Print settings follow-up (2026-12-06): added an admin-only searchable Settings row and dialog for the existing 58mm, 80mm, and A4 bill formats; reads the current shop format and saves through the existing /settings API, whose Worker whitelist validates the value. Added a Worker HTTP regression test. node --test worker/test/bill.test.js worker/test/auth-session-http.test.js passes 54/54; Android XML/string/diff checks and Worker syntax check pass. The API HTTP test could not run because local D1 is partially migrated: npm run migrate:local failed with no such column company_id; remote D1 was not used. Android build remains unavailable locally. No ledger or tax logic changed.
- Company User Management follow-up (2026-12-06): added company-scoped GET /company/users and POST /company/users with server-side admin authorization, credential-free listing, owner-only admin creation, and anti-escalation checks on legacy registration. Added an admin-visible Settings search result, user list/loading/error/empty/retry states, and staff account creation UI. node --test worker/test/auth-session-http.test.js passes 22/22. Android build/tests remain unavailable in this checkout; Node syntax, all 103 Android resource XML files, MoreFragment string references, and whitespace validation pass. No database schema, accounting, or ledger logic changed.
- Settings-search follow-up: Menu settings now has a case-insensitive search over only the settings destinations that are implemented (General/theme, Transaction numbering, Account, 2FA, Party, Item, and admin Recycle Bin). Missing SMS and reminder screens are deliberately not represented as functional search results; User Management is now implemented as an admin-only list/create flow. Added a policy unit test and documented the entry point in `docs/ARCHITECTURE_MAP.md`. The earlier Home swipe implementation is still present in `HomeFragment.kt` and its Home views; current local Home changes extend it with Show All, statement navigation, and transaction actions. Android Gradle verification remains unavailable in this checkout (no wrapper or installed Gradle); these local changes have not been pushed.
- Home shortcut repair: both the transaction Quick Link and its Show All entry now open the existing invoice-numbering settings dialog directly through `ShellActivity` → `MoreFragment`, instead of landing on the generic Menu screen. The server and numbering rules are unchanged.
- Menu sections: grouped existing Sales/Purchase/Expense/Stock routes under My Business; Cash Book, Bank Register, Loan Summary and Fixed Asset Register under Cash, Bank & Assets; and company switch, sync queue, API configuration and company export under Important Utilities. App version is now under Others. These shortcuts reuse current report endpoints and do not add ledger/report calculations.
- Title-case batch: the shared display formatter now normalizes all-caps ordinary words while preserving mixed-case branding, recognized acronyms and identifiers with digits. Android create/edit submissions now apply it to party/group names, item names, and company names. Added regression cases for all-caps labels and identifiers. The Android unit test still needs CI because Java/Gradle are absent here.
- Prompt inventory delta: F-11 is now fully wired to the sale flow, Sales Register, invoice-numbering settings, and the working Show All sheet. Recomputed count: 6 Exists, 36 Partial, 24 Missing (66 total). Many reference-only features still lack server data or a usable screen; they remain explicitly open rather than being marked complete by a shortcut label.
- AI implementation inventory (2026-12-06): audited all 66 IDs in `designs/final/AI_IMPLEMENTATION_PROMPT.md`: 5 Exists, 37 Partial, 24 Missing before this batch. Local work aligns the shell to Home/Dashboard/Items/Menu, moves Books to pushed Reports, adds a shared back control, Dashboard/More report entry points, and a three-column Home Show All sheet using existing routes; tapping a Home party now opens its existing server-backed statement. XML parsing and scoped `git diff --check` pass. Android tests/build remain unverified because this checkout has no Gradle wrapper or installed Gradle; Worker baseline was 689/690 with the pre-existing field-encryption assertion failure. No Worker/API/schema or ledger behavior changed. Work is still in progress.
- Follow-up: Books now supports pinning any currently supported report with a star control, persists pins locally, and lists pinned reports above the regular groups. Added stable-order policy tests. The prompt's unsupported report types remain unimplemented and are not shown as working shortcuts. Android build/test verification still requires CI because this checkout has no Gradle installation or wrapper; no push has been made.
- Shell follow-up: switched root-tab navigation to lazily add, hide/show, and lifecycle-limit fragments so Home/Items/Dashboard/Menu retain their in-memory view state while switching; added a saved-destination regression test. Home company identity now opens the existing company-details dialog and the header control uses a settings gear icon. Added the existing Cash Book report to Home Show All. XML parsing and scoped whitespace checks pass; Android compilation is not available locally.
- Home/Dashboard data follow-up (2026-12-06): user approved adding party ID/name to the existing Sales Register response. The Worker joins parties using both party and sale company IDs; Home displays the party name and opens its existing statement. `node --check worker/src/reports.js`, `node --test worker/test/api-recovery.test.js` (17/17), and `node --test worker/test/reports.test.js worker/test/report-recovery.test.js` (36/36) pass, including tenant isolation. Dashboard now reads the existing expense-summary endpoint and shows non-zero saved category totals with explicit empty/error states. Invoice-level unpaid balances remain unavailable because receipts are not allocated to invoices; no balance is fabricated. Android tests/build could not run: no Gradle wrapper or Gradle installation.
- Dashboard/report follow-up: expense category rows now open a dedicated table-style Expense Category Report using existing `/reports/expense-summary`; Dashboard also reads existing `/reports/loan-summary` and lists active lender balances with loading/error/empty states. Added Android policy/presentation tests. The Worker endpoint test `node --test worker/test/new-reports-http.test.js` passes 5/5. Android compilation/unit tests remain unverified locally because Gradle is unavailable.
- Bank-report follow-up: Dashboard now shows each bank account's server-reported monthly net movement, explicitly labeled as movement rather than balance; bank rows open a new searchable/table-style Bank Register report backed by existing `/reports/bank-register`. Cash-in-hand and bank-balance totals continue to come from the Balance Sheet. Added presentation/path and PDF-table tests; Android build remains unavailable here.
- Dashboard stock summary now includes the server stock report's item count when present, alongside the FIFO-backed stock value.
- Sales Overview now requests the current month-to-date and the prior month-to-date from the existing daily trend API, displays the current monthly series, and adds a percentage-direction chip calculated with exact decimal arithmetic. The graph spaces axis labels for a month of daily points; no sales amount is recomputed on-device.
- Home transaction follow-up (2026-12-06): sales with a server-issued reference now expose Print and Share actions using the existing server-rendered bill endpoint; the overflow includes party navigation and Sales Register. Credit notes and sales without a bill reference do not show unsupported bill actions. Added Android action-policy tests; Android execution remains unavailable here. Invoice-level balances/statuses and open sales orders remain unimplemented because the current schema/API does not allocate receipts per invoice or provide sales orders, so the UI does not invent them.
- Items browse follow-up (2026-12-06): the Stock catalogue now has Products, Services, Categories, and Units views from the existing local catalog, with category/unit drill-in, search, and product stock filters. This reuses cached fields and adds no DB migration or stock logic. Added aggregation/filter policy tests. The per-godown dropdown remains unavailable in the cached catalog model; no cross-location stock is fabricated. Android execution remains unverified because Gradle is unavailable.
- Reports follow-up (2026-12-06): Books now exposes the existing company-scoped current Loan Summary and Fixed Asset Register endpoints as searchable, pinnable reports with range filters omitted for point-in-time data; both render report-specific metrics and tables in CSV/PDF. Dashboard lender rows open the loan report. These are not a transaction-level loan statement; outstanding movement history is still not returned by the API. Added presentation and PDF policy tests; Android execution remains unavailable locally.

- Item/stock shortcut batch 2 (2026-12-05): item details now retain their immediate cached summary and asynchronously refresh from the existing company-scoped `GET /items/:id` route. The page displays live stock quantity, saved purchase price, FIFO stock value, reorder level, and location; failures are labeled rather than presented as live values. Added exact fixed-scale presentation policy checks. No schema, API shape, or ledger logic changed. XML parsing and scoped `git diff --check` pass; Android tests/build were not run because Gradle and the wrapper are unavailable.
- Item/stock shortcuts (2026-12-05): REA statically inspected the supplied Vyapar v31.0.1 APK and identified dedicated item P&L, item detail, stock detail, category-stock, and item-options surfaces; its obfuscated item-list callbacks could not be decompiled, and the APK was not executed. Hisab now exposes a Stock “Show All” tools entry plus a focused item/stock report sheet that routes to the supported server-backed summary, low-stock, detail, category, item P&L, item-by-party, and transfer reports. The Stock tools sheet now also includes direct create/search/import/export/reconcile/adjust/scan actions, search opens the keyboard, and the launcher Stock Reports shortcut opens the summary. Added a report-shortcut policy regression test. Android strings/static checks pass; Gradle and the wrapper are unavailable, so the Android unit test/build remain unverified. No schema, endpoint, valuation, or posting logic changed.

- Preview-driven redesign correction (2026-12-05): user clarified that `designs/full-app/hisab-structure-preview.html` is the intended screen structure. Android follows its five destinations: Home activity with Transactions/Parties segments, Stock catalogue/item reports, report-backed Dashboard, searchable Books, and categorized More. The signed v1.1.35 build/release passed and the APK was published to GitHub Releases and OTA. Home follow-up adds left/right swipe switching with directional slide/fade, a visible active-view label, and tab-state restoration; local build still needs CI, and no physical-device visual check has been recorded. Existing ledger, inventory, routes, and permission checks remain intact. Navi is preserved.

- Production delivery follow-up (2026-12-05): the redesign source commit was pushed, but the v1.1.33 tag workflow failed during its Gradle build step, so that APK never reached GitHub Releases or the OTA endpoint. GitHub's signed-out job page exposed the failed build step but hid its detailed output. The release workflow had drifted to Gradle 8.14.1 while the matching successful branch workflow uses 8.9. Aligned the release workflow to 8.9 and advanced the production version to 1.1.34. GitHub run 47503353721 completed successfully in 3m 54s; release v1.1.34 was created with the signed APK asset and the workflow's OTA publish step completed. This only delivers the current UI changes: the full screen-by-screen redesign remains incomplete and must not be described as complete.

- Full-app implementation correction (2026-12-05): v1.1.32 already contained the POS tile/home-spacing updates, while `designs/full-app/Hisab_UI_Structure.md` explicitly recorded that the full screen rollout had not happened. Added a live rollout across Android shared page headers, section rows/cards, empty states, navigation, Home, and POS item tiles, plus a shared Navi/Fresh Finance stylesheet loaded by browser POS, Admin, and Reports. Existing routes, permissions, server data, sale posting, stock and report calculations are unchanged. XML parsing and `git diff --check` pass; this machine has no Java/Gradle, so signed build/release is pending GitHub CI. Only task files will be committed; unrelated workspace edits and untracked files remain untouched.

- Android build repair (2026-12-04): production tag v1.1.27 exposed Kotlin errors in MoreFragment: missing Room withTransaction import and invalid dotted generated style references. Added the import and switched references to generated underscore identifiers; preparing v1.1.28 for remote release verification because this machine has no Java/Gradle.

- Theme.md alignment (2026-12-05): made Fresh Finance the default and matched the four alternate palette names and exact light tokens across Android, browser CSS, design tokens, and the live Home/Stock preview. Added Android theme-level semantic accent/pending and readable credit/debit/pending text roles; status bars use the selected surface. Core flows and business logic are unchanged. Verified 98 Android XML resources parse, preview JavaScript passes node --check, and git diff --check passes. The v1.1.29 and v1.1.30 CI runs exposed unresolved R.color.color_pending references; v1.1.31 includes the semantic color selector XML files and passed Android tests, APK signature validation, OTA publication and GitHub Release upload.

**Project phase:** 6. **Branch:** feat/p6-secure-onboarding.

- POS/Home visual follow-up (2026-12-05): redesigned Android item tiles for clearer product-name, ID, price and stock hierarchy while keeping the existing tap-to-add and swipe-for-quantity behavior. Added breathing room between Home search and Parties, renamed the duplicate STOCK INFO shortcut to Items, and matched the Home sale-to-stock and More server-to-device-snapshot gaps at 16dp. Android XML and item binding IDs parse correctly; Android build was not run locally.

- Full-app UI theme pass (2026-12-04): updated all six Android light palettes with readable semantic colors; standardized Navi typography, Material buttons/cards, palette swatches and interactive states; moved Home search and Start sale ahead of workspace shortcuts, fixed company-name contrast, and added shared Navi/theme CSS to browser POS, Admin and Reports. Routes and business behavior are unchanged. Light/dark palette contrast checks pass and changed Android XML parses. Worker unit suite: 689/690; the sole failure is the pre-existing unrelated uncommitted bank-account field-encryption assertion. Android unit tests/build could not run because Java and Gradle are unavailable.


- Auth popup and PDF report presentation update (2026-12-04): OTP, password-confirmed 2FA setup, authenticator confirmation and recovery codes now use theme-aware Navi/Material security tiles with readable helper/status text and larger touch inputs. Android PDF reports now identify their report family and render trial balance, cash book, sales/purchase registers, and stock summaries as paginated tables; financial statements and detailed reports retain their hierarchy. No auth, report data, or accounting calculations changed. `git diff --check` and Android strings XML parsing passed. Android Gradle tests/build are pending: this checkout has no Gradle wrapper and `gradle` is not installed. Next verify on the Android CI build and preview light/dark report dialogs.
- POS search follow-up (2026-12-04): after a successful item addition, the shared cart path clears and refocuses the search field, then requests the soft keyboard on the next UI frame so the next item can be searched immediately. No sale or quantity logic changed.
- Interactive dashboard drill-down (2026-12-04): net profit and stock value cards open Books and Stock; sundry debtor/creditor cards open searchable party balance lists. Party balances are calculated from the company-scoped party sub-ledgers; tapping a party opens the existing ledger actions (details, receipt/payment, edit). The other dashboard rows retain their existing destinations. Worker party-ledger HTTP tests passed 18/18 and syntax checks passed. `git diff --check` passed. Android build/device interaction remains pending because Java/Gradle are unavailable in this checkout. No posting, tax, or schema logic changed.
- Home/Stock usability follow-up (2026-12-04): moved the Parties entry from More to Home where the Device snapshot was; the Device snapshot now sits in More at the old Parties position with tighter spacing. Home adds a company-scoped cached Stock Info summary (items, in-stock goods and zero-stock goods). Stock page title/quick action now say STOCK INFO; quick controls have clearer icon hierarchy, item bulk import replaces the duplicate bulk-add action, and existing launcher add-stock intents route to the spreadsheet importer. Greeting is “Good Evening”; Business Dashboard uses title case. Android build and device visual checks are pending because Java and Gradle are unavailable locally.

- Fresh signup after company deletion (2026-12-04): reproducing the OTP signup flow showed the old global `people` row reserved the username after its only company was purged. After verifying the email OTP, signup now removes that orphan identity and its recovery codes, passkeys and login challenges only if no company `auth_users` row still references it; linked identities remain protected. The same verified email can then create a fresh company using the same company code and username, with MFA reset. Regression tests pass 43/43 across OTP signup, company purge, auth and multi-firm flows. Full unit suite: 688/689; sole failure remains the separate uncommitted field-encryption bank-account assertion. Commit `de023b0` is pushed to `feat/p6-secure-onboarding`; Worker deployed as version `1ceb4fa3-4e49-47af-be59-9888fbacfec5`.
- Company-delete follow-up (2026-12-04): a redacted production trace captured `DELETE /company` returning 500 because the database's append-only triggers reject deletes from `voucher_lines`, `vouchers`, financial-year locks, auth audit events and e-invoice history. Migration `0053_company_purge_immutable_guard.sql` changes only the delete guards: they still reject normal deletes, but permit rows only while the password/code-confirmed owner purge inserts and consumes a company-scoped marker inside its atomic D1 batch. Existing update immutability guards remain. Regression tests cover tenant scope, each protected table, and ordinary deletion rejection. Targeted tests pass 30/30. Full unit suite: 686/687; sole failure remains the unrelated bank-account field-encryption assertion in the user's separate uncommitted encryption edits. Commit `38c2f11` is pushed to `feat/p6-secure-onboarding`; migration `0053` is applied remotely and Worker version `ba7d6656-6261-49cb-a9be-369ae5c179cd` is deployed. Wrangler reports no pending migrations and live trigger definitions show the scoped guards. User confirmed company deletion completed successfully after deployment.
- Follow-up to company deletion and item photos (2026-12-04): the earlier purge diagnosis and fixture were incorrect; `accounts` is global. The purge now defers foreign-key checks within its atomic D1 batch, allowing cyclic company-owned tables to be removed together while constraints remain enforced at commit. The corrected regression fixture uses the global `accounts` shape, cyclic tenant tables and a second tenant. Company deletion logs retain the underlying exception for diagnosis while the app receives a generic failure. Targeted Worker tests passed 29/29: `node --test test/company-purge.test.js test/auth-session-http.test.js test/multi-firm-http.test.js`; a fresh SQLite database built from all current migrations also completed the purge path. Android item-photo binding cancels in-flight Coil requests when a recycled tile or row changes items. UPI poster/dialog maximum width increased to 500dp and dialog side margins reduced to 8dp. Branch Android CI run 47181106058 passed. Worker deployed as `78d74dfa-9a5d-4975-b3b6-5e0ad3b67069`. Signed v1.1.25 production build run 47182426355 passed Android tests, signing validation, GitHub Release upload, and OTA publication. APK: `https://github.com/saikatx21/hisab/releases/download/v1.1.25/hisab-v1.1.25-release.apk`. Device-side company deletion, item-photo recycling, and QR visual checks remain unverified here.
- Company deletion D1 authorization fix (2026-12-04): production logs showed `D1_ERROR: not authorized: SQLITE_AUTH` when the Worker used `PRAGMA table_info` / `PRAGMA foreign_key_list`; the earlier query-budget assumption was incorrect. Purge now derives columns, primary keys and foreign keys from `sqlite_master.sql`, then keeps the company-scoped deletes in one atomic D1 batch. Regression fixtures reject schema-inspection PRAGMAs. Targeted deletion/auth/tenant tests pass 29/29; also exercised the purge against a local SQLite copy of the 89 production table definitions with no production row data. The full Worker suite reports 685/686; its only failure is the previously recorded unrelated field-encryption bank-account assertion in the separate uncommitted encryption edits. No production row data was read or changed.

- Report PDF follow-up (2026-12-04): the browser Reports page now has a Print / Save PDF action with a dedicated responsive/print stylesheet, selected-report title and period metadata, clean A4 table pagination and hidden navigation controls. Native Android report exports now offer View PDF, Share PDF, or close; View PDF opens an in-app, accessible page-at-a-time preview using platform PdfRenderer with background rendering and share access. Report calculations and data are unchanged. `node --check web/reports.js` and `git diff --check` passed; Android tests, signed APK validation, GitHub Release upload, and OTA publication passed in Android verification run #105 and signed release run #15. Browser print-layout visual inspection remains pending.
- Added an owner-only permanent company deletion flow in Settings. The Worker rechecks the company owner password and typed company code, dynamically purges tenant-scoped D1 rows and dependent detail rows in one batch, blocks deleting the legacy `default` company, preserves shared/global account identities, and removes item photos from R2 after the database purge. Android clears company catalogue/party caches and cancels the sale sync worker after success; deletion is blocked while unsent or rejected sales remain. This device's completed-sale archive is deliberately retained because its rows currently have no company ID. The route-level test covers bad code/password rejection and successful deletion; the helper test covers tenant boundaries. Per user direction, Worker version `3ec7b32a-8c99-439c-a1a1-d54d48958f0a` is deployed with no D1 migrations, and an unauthenticated DELETE was verified to return 401. **Open compliance question:** CA review of accounting-book/audit retention obligations remains outstanding.
- Follow-up Android fixes: the amount-bound UPI QR is encoded off the UI thread and fills the poster's square opening; the poster/dialog can use up to 440dp within 16dp screen margins. Display-name formatting title-cases lowercase words such as “das” while preserving mixed-case branding, including restored customer labels. Production tag `v1.1.23` built successfully: Android tests, signed release assembly, APK validation, OTA publish, and GitHub Release upload all passed. Download: `https://github.com/saikatx21/hisab/releases/download/v1.1.23/hisab-v1.1.23-release.apk`. The full Worker unit suite previously had 684 passes and one unrelated field-encryption test failure.
- Android CI follow-up: build #101 identified an unescaped apostrophe in the company-delete warning string, which caused AAPT2 resource flattening to fail. The apostrophe is escaped to match the existing Android string-resource convention. On fix commit `ae7213d`, GitHub Android verification build #102 passed unit tests, signed release assembly, lint, package/signature validation, and artifact upload. The v1.1.23 production release succeeded and published the APK to GitHub Releases and the private OTA endpoint after the Worker deploy.

- Phase 1 requirements for a full app redesign were approved. Scope covers all current Android screens and browser POS/Admin/Reports. The user added that POS, Reports, Stock/Items, and Parties layouts do not feel clear or fast; requirements.md now reflects scanability and task speed alongside the light-theme inconsistency. The mobile hawker remains the primary user; current roles, features, language support, theme modes and palette choices remain. User clarified that all user-facing presentation and navigation may change except core application logic. Preserve auth/security, permissions, financial posting, tax, stock valuation, payment, API, data, offline sync and update behavior. Preserve the bundled Navi fonts; add no dependency or framework conversion.
- Existing Android palette resources retain six palettes and light/dark/system modes. Navi remains the font. The full-app design system is now locked from the selected Compact Ledger POS hero (Round 1 C, Round 2 C); the two-screen Sale flow, lighter lookup outline, quantity shortcut, corrected back icon, and “Sale” spelling are approved.
- The v1.1.18 tag contained only the update-prompt fix, so it could not deliver the approved POS redesign. The native sale screen now has separate item-selection and sale-review states, the one-tap quantity shortcut, a review action with item count/total, and back navigation. Core checkout and queued-sale behavior remain in `MainActivity`; Android compilation is pending because this checkout has no Java/Gradle installation.
- Phase 3 Round 5 is active. User selected Home B and Dashboard B, then approved implementation of the Dashboard B additions. Android tabs are Home · Stock · Dashboard · Books · More; Sale stays on Home. The Android shell now replaces the Sell tab with Stock and the old Stock slot with Dashboard. Dashboard reads company-scoped sales trend, Balance Sheet, P&L, stock and low-stock reports, all guarded by existing `reports.view`, and uses local queue counts for sync state. The Worker adds `GET /reports/sales-trend`, grouping saved sales and credit notes by India business day in integer paise. No posting logic or schema changes.
- Dashboard verification: Worker syntax checks passed; targeted `reports.test.js`, `report-recovery.test.js`, and `api-recovery.test.js` passed **53/53**, including company isolation and till denial. The full `npm run test:unit` run passed 682/683; its sole failure is the existing `field-encryption.test.js:411` expectation also recorded before this task. The standalone live `api-report-http.test.js` run could not pass in the local Wrangler database because that existing local D1 has not applied company-scope migrations (`no such column: company_id`); the endpoint passed through the fully migrated in-memory Worker harness. Android compilation cannot run here because Java, Gradle, and `android/gradlew` are absent. No production Worker deploy has been made; the signed GitHub branch-build artifact is the release verification path for this change.
- User also requested professional report PDFs. Existing Android `PdfDocument` output was upgraded in `ReportRenderer.sharePdf` with Navi-styled branding, company name, report period, metric cards, rows/sections, pagination, and page numbers; source values remain server-provided. Android build verification is pending because this checkout has no Gradle wrapper or installed Gradle; see `ui-progress.md`.
- Production releases v1.1.16–v1.1.19 were published; v1.1.19 superseded v1.1.17 on 2026-12-03. GitHub Actions run 46950430996 validated and signed commit `f23fd63` and attached `hisab-v1.1.19-release.apk` to https://github.com/saikatx21/hisab/releases/tag/v1.1.19. Worker deployment version 494bdd5b-c8f3-4185-a013-39f6fa6f64fd exposes the company-scoped sales-trend API. Codemagic build #114 for v1.1.19 was queued at last inspection. OTA prompt follow-up: user confirmed installed version 1.1.15, below the published releases. The ShellActivity update request could overlap the device-credential lock on resume; it now waits while locked and retries after successful unlock. Android compilation was not run locally because this checkout has neither Java nor Gradle installed; production prompt behavior still needs a signed-device check.
- POS follow-up: the tagged v1.1.19 APK predates the uncommitted POS/Stock changes. Latest fixes for display casing, adaptive text themes, smaller row icons, item photo cache/upload, and QR sizing/confirmation are prepared for v1.1.21. CI exposed duplicate semantic TextAppearance declarations, now removed. The next build exposed the Room query column mismatch (`image_key` vs entity `imageKey`), now corrected; the following lint run flagged the intentionally zero-inset AppCompat dialog overload as restricted, now narrowly suppressed with an explanatory comment. A signed build is pending. The phone item grid is now a larger two-column touch layout (tablet grid stays denser), with softened borders. Android build and signed 1.1.20 release remain pending remote verification.
- 2026-12-03 requested POS/Stock extensions are implemented locally: remove POS theme button/fix back arrow, preserve name display casing, right-swipe quantity input and left-swipe return, grouped Stock actions, item photo picker/upload/display through existing R2 APIs, and amount/reference-bound UPI poster QR with manual payment confirmation. No Worker or schema change. Android compile/visual verification remains pending; do not distribute until the signed branch build passes.

- POS follow-up for v1.1.22: checkout now persists sale + cached stock update atomically and returns to item selection without waiting for the API; WorkManager drains queued sales and refreshes catalog after permanent rejection. Accepted item quantity clears search. UPI poster and dialog sizing/alignment increased, remaining user-name display surfaces use title casing, and Home sale CTA uses adaptive on-brand text. Branch CI passed; signed GitHub release v1.1.22 completed, attaching the APK and publishing OTA successfully (run 47120861914).
- Added Android Books entries for stock summary, stock by category, low stock,
  stock detail, item sales/purchases with returns and recorded FIFO gross profit,
  category sales/purchases, item-by-party activity, and dated stock transfers with locations, quantity
  and carried FIFO value. Item details now opens an item-filtered sales/purchase
  history report and a stock movement history with CSV/PDF sharing, both using
  only the selected item's rows and totals.
  The reports read saved server records and do not change posting/valuation.
- Added one Stock quick-action menu for create, adjust, item import, reconciliation,
  bulk add, barcode scan, stock reports and CSV item export. The seven export
  columns match the import sheet and use Hisab IDs, saved prices, three-decimal
  stock quantity, FIFO stock value and category. The search camera icon opens scanning.
- Added Android launcher long-press shortcuts for create item, the complete Stock
  actions menu, stock reports, item catalogue, and bulk stock addition. Actions
  reuse the existing shell and permission-gated Stock controls rather than adding
  another item or ledger write path.
- Corrected current item stock-detail presentation to use the API's live closing
  quantity and added saved stock-out adjustments to the item movement timeline.
  This reads the existing company-scoped adjustment endpoint, filters by the
  selected Hisab item and report dates, and leaves stock valuation/posting logic
  untouched. Regression tests cover item filtering and totals; Android compilation
  is not verified locally because this Windows checkout has no Java or Gradle
  wrapper. GitHub Actions runs #80 and #81 failed in Gradle. The authenticated
  run #81 job log shows `e: [ksp] java.lang.IllegalStateException: Empty schema
  file` from `SchemaBundle.deserialize(SchemaBundle.kt:69)`, called by
  `Database.exportSchema(Database.kt:110)`. Room 2.6.1 reads the current database
  version's JSON from its configured schema input folder before deciding whether
  to write the output. `PosDb` is version 6, while the failed commit contains only
  schema snapshots 2, 3, and 5; the expected `6.json` is absent from Git, so the
  failure means that an empty version-6 schema file is present in the CI input
  folder at processing time. Its source (checkout, cache, or processor output)
  remains undetermined; don't fabricate a snapshot or delete it without locating
  that source. The app has no `@AutoMigration` declarations. After the KSP schema
  option was changed to Gradle's `CommandLineArgumentProvider` with the schema
  directory declared as an input, run #82 completed both `kspDebugKotlin` and
  `kspReleaseKotlin`; the build proceeded to Kotlin compilation. It then found a
  `ReportValue.Text` passed to a helper requiring `ReportValue.Rupees` at
  `BookReportPresentation.kt:1018`. The closing-quantity metric now constructs a
  `ReportField` directly, and `BookReportPresentationTest` checks that its value
  stays text. A new CI run is needed to verify compilation and the regression test.
  REA was rerun against the supplied Vyapar APK (SHA-256
  `0689182b2d5a0e5a5db8bb67a4c103da69037fefe96020c5b5cdf5630b4b9de7`); its report
  inventory confirms stock summary/detail/transfer, item detail, item P&L and
  item-wise discount classes. This analysis is static; runtime behavior is not
  established.
- Fixed the Android catalogue quantity truncation: API stock parses exactly into
  integer milli-units, Room 5→6 converts cached whole quantities, display retains
  up to three decimals, and whole-unit offline sales decrement 1,000 milli-units.
  The same local cache migration adds item category with the existing `general`
  default. Category now flows through server reads, create/edit, details, catalogue
  search and restored cart state. Stock quantity persistence still uses the existing
  Worker/D1 fixed-point schema and ledger paths.
- REA inventoried `apk/Vyapar v31.0.1 (Premium).apk` (9,847 ZIP entries;
  SHA-256 `0689182b2d5a0e5a5db8bb67a4c103da69037fefe96020c5b5cdf5630b4b9de7`).
  JADX confirms dedicated item detail, item-by-party, item/category sales and stock,
  stock tracking/detail/transfer, low-stock, item profit/loss and item-wise discount
  reports. Hisab now covers the first eight through saved-data report surfaces and
  quick actions. The reference also contains unit-conversion screens, but that
  changes inventory quantities/valuation and is not specified in the current
  functional spec, so it is not being inferred into this ledger model. Some APK
  method bodies are unavailable from JADX; analysis is static and runtime behavior
  still needs device confirmation.
- Added migration `0052_item_party_attribution.sql` and `GET /reports/item-party-activity`.
  New sales retain an optional same-company customer link and purchases a validated
  supplier link; historical credit sale links backfill from `party_invoices`. Historical
  purchases without stable party IDs are displayed as unattributed, never matched by name.
- Item details can open the item-filtered party activity report; Books lists the full
  report. It reads saved transaction values and does not change posting, tax, FIFO
  valuation or balances. Migration `0052_item_party_attribution.sql` was applied to
  the remote D1 database and Worker version `7f352197-e3a6-4dd8-8d7a-e60b596c07bf`
  was deployed. Wrangler subsequently reported no pending remote migrations.
- **Open item-report gap:** the reference APK includes an item-wise discount report,
  but `sale_lines` stores no applied discount amount and sales posting does not
  currently apply the item-master discount fields. Do not fabricate report values.
  Adding this report requires an approved discount calculation and tax-base treatment
  before any sale-posting or schema change; awaiting CA-confirmed owner direction.
- Worker item/category/import/API tests passed 105/105:
  `node --test test/items.test.js test/bulkimport.test.js test/bulk-import-http.test.js test/api-recovery.test.js`.
  Worker stock/report suites passed 67/67 for quantity, FIFO, stock reports,
  transfers and API scope. A Node in-memory SQLite simulation confirmed Room 5→6
  converts 12 to 12000, preserves NULL, and assigns the category default.
- Android policy tests were added but Android compilation/unit tests are not run:
  this checkout has no Java, Gradle, or Gradle wrapper. This includes
  `StockItemExportPolicyTest` checks the seven-column CSV, paise values,
  three-decimal quantity and CSV quoting; item report policy tests check
  item-only filtering and totals. `node --test test/reports.test.js`
  passed 15/15 after adding export. Full Worker suite previously had
  one unrelated existing failure at `field-encryption.test.js:411` (also present in
  the recorded baseline). Party attribution, credit-note, API recovery, and debit-note
  targeted suites pass after their fixtures load the required migration chain.
  Launcher shortcut changes are not Android-build-verified because this checkout
  has no Java/Gradle toolchain. REA APK resource decoding also remains unavailable:
  `decode_android_resources` reports no `apktool` launcher on PATH, and
  `inspect_jeb_client` reports there is no JEB MCP endpoint running at
  `http://127.0.0.1:8425/mcp`.

- Continued item master editing: the company-scoped `GET /items` projection now includes saved purchase price, minimum quantity, discount metadata, item location, and price mode. The item detail editor fetches current server values and exposes those existing fields for edits. Location edits map to the existing company location and `default_location_id`; opening quantity remains out of this editor so quantity changes continue through ledger-backed stock flows. Validation/build not run in this continuation.

**Last Updated:** 2026-12-01

## Approved change — company backup export and signed APK updates — 2026-11-25

- Implementing an owner/admin-only JSON, XLS and PDF export of company-scoped
  business tables; XLS/PDF are the latest format additions.
  authentication, OTP, session, API-key and legacy-global audit tables are excluded.
- Implementing private APK delivery through the existing Worker `IMAGES` R2
  binding. Codemagic publishes versioned APK objects only after package/signature
  validation; the app checks SHA-256 and hands the signed APK to Android's own
  user-confirmed installer. No live deployment or R2 secret was configured.
- Targeted Worker tests after immutable-version object-path hardening:
  **18/18 passed** for backup/API update behavior; the XLS-specific suite is
  **7/7 passed**. The backup reads all datasets through one D1 batch so they
  share a transaction snapshot. Full `npm run test:unit`: **651/652 passed**; the only
  failure is in the pre-existing modified `field-encryption.test.js`, which
  expects `bankBody.account_number` on a response that omits it.
- Android compilation is pending because this checkout has no Gradle or Java
  executable and no `android/gradlew`; a signed Codemagic build still needs to
  run after these changes are pushed. Configure Codemagic secure variables
  `CLOUDFLARE_API_TOKEN` (R2 object read/write scope) and `CLOUDFLARE_ACCOUNT_ID`
  to enable automatic private R2 publishing. Without them signed APK artifacts
  continue to build, but in-app updates will not be published.

**Last Updated:** 2026-11-21

## Latest continuation — Signup OTP screen crash — 2026-11-21

The app crash after a successful signup OTP was caused by the identity form
adding each TextInputEditText internal parent instead of adding its owning
TextInputLayout. Material wraps edit fields in an internal child container;
reparenting that child into the form can throw a parent-ownership exception.
The form helper now returns both the layout and edit field, and the screen adds
the owning layouts directly. No Worker API, schema, or ledger behavior changed.

**Verification:** Worker signup OTP HTTP tests passed 11/11. Android compilation
and UI tests could not run in this checkout because it has neither Gradle nor
android/gradlew. A fresh Android cloud build is still needed to verify the UI
transition and produce an installable signed APK.

## Current continuation — Android authenticator and bulk import usability — 2026-11-21

**Phase:** 6. **Branch:** feat/p6-secure-onboarding.

- Android document-picker pauses are now marked as internal transitions, so choosing an item, opening-stock, or party spreadsheet does not immediately trigger the shared-device fingerprint lock. A genuine background pause still locks; the picker exemption is consumed once.
- Authenticator setup snapshots the password before the dialog closes, and the prompt now identifies it as the Hisab account password. The Worker verifies this password against the linked person account; its fixture accepts the correct password and rejects an incorrect one. The user's exact server error is still needed to distinguish an account-link issue from a credential issue.
- Android bulk imports use the document provider MIME type when a selected file has no extension. Item and party results now show up to three server row errors, including when every row is rejected, to explain why nothing appeared.
- Item and party opening values continue through existing Worker validations and ledger posting; no posting logic or schema changed.

**Verification:** targeted Worker tests passed 43/43 (signup OTP, bulk import HTTP, and import planning). Full Worker unit suite produced 630 pass and 1 fail: an unrelated field-encryption assertion expects a bank account number at worker/test/field-encryption.test.js line 411. Android unit/build checks are unavailable in this checkout because it has neither Gradle nor android/gradlew; rerun the Android cloud workflow.

**Follow-up:** if authenticator setup still fails, capture the exact error text shown by the app. Do not share the password or recovery codes.

## Latest continuation — Field Encryption Graceful Fallback & Professional Reports UI — 2026-11-21

Implemented graceful dev/test fallback for `FIELD_ENCRYPTION_KEY` in `worker/src/crypto.js`
and comprehensive Professional Reports UI in `web/reports.html` and `web/reports.js`.

1. **Field Encryption Dev/Test Fallback (`worker/src/crypto.js`)**:
   - When `FIELD_ENCRYPTION_KEY` is missing, empty, or whitespace in non-production
     (`env?.ENVIRONMENT !== 'production'`), falls back deterministically to
     `btoa('pos-hybrid-dev-field-encryption-key!')` (sliced to 32 bytes for Web Crypto
     AES-256-GCM compatibility).
   - When in production (`env?.ENVIRONMENT === 'production'`), fails closed by throwing
     `FieldCryptoError` if `FIELD_ENCRYPTION_KEY` is unconfigured.
   - Operations like `POST /parties` (with `gstin`), `POST /bank-accounts` (with `account_number`),
     `PUT /settings` (with `merchant_upi_vpa` or `gstin`), and `POST /auth/signup/complete`
     now succeed smoothly in development and testing environments without throwing 500 errors.
   - Preserves envelope versioning (`v2:<keyIdHex>:<ivB64>:<cipherB64>`), contextual AAD
     (`companyId`, `table`, `field`, `recordId`), and key rotation support.

2. **Field Encryption Unit Tests (`worker/test/field-encryption.test.js`)**:
   - Added `graceful dev/test fallback when FIELD_ENCRYPTION_KEY is missing or empty` verifying
     undefined, empty object, explicit development, explicit test environments, and cross-decryption
     against the explicit fallback key.
   - Added `fails closed when FIELD_ENCRYPTION_KEY is missing in production` verifying encryption
     and decryption attempts throw `FieldCryptoError` in production.
   - Added `POST /parties, POST /bank-accounts, and PUT /settings succeed without FIELD_ENCRYPTION_KEY`
     in test fixtures, proving sensitive fields are encrypted at rest in SQLite and decrypted
     transparently over the HTTP API.

3. **Professional Reports UI (`web/reports.html`, `web/reports.js`)**:
   - Tab buttons and structured containers added for **Trial Balance**, **GSTR-1**, and **GSTR-3B**
     alongside Profit & Loss, Balance Sheet, Registers, Cash Book, and Stock.
   - Implemented `loadTrialBalance()` fetching `/reports/trial-balance`, rendering Code, Name,
     Type, Debit, Credit, Net Balance (`Dr`/`Cr`), totals, and dynamic Balanced/Unbalanced status badge.
   - Replaced placeholder raw text in `showGSTR1()` and `showGSTR3B()` with structured tables:
     - GSTR-1: Section 1 B2B invoices (Table 4), Section 2 B2CS supplies (Table 7), Section 3 HSN/SAC summary (Table 12),
       Section 4 CDNR credit/debit notes (Table 9B), and Section 5 Document Issue ranges (Table 13),
       with preflight validation alerts and JSON export.
     - GSTR-3B: Table 3.1 Outward supplies breakdown and Table 4 Eligible ITC breakdown with net tax payable
       and preflight validation alerts.
     - Fixed GSTR filing period query format from `YYYY-MM` to statutory `MMYYYY` (`getGstrPeriod()`).
   - Enhanced P&L and Balance Sheet:
     - Indian currency formatting (`₹ X,XX,XXX.XX`) via `formatRupees(paise)` and `formatRupeesNumber(rupees)`.
     - Structured Schedule III style groupings for P&L: Revenue from Operations (Goods 4000, Services 4100, Other),
       Cost of Goods Sold (5000), Gross Profit with margin %, Operating Expenses breakdown, Net Profit / Loss,
       and zero-cost opening stock caveat notice.
     - Structured Schedule III style groupings for Balance Sheet: Current Assets (Cash 1000, Bank 1010,
       Debtors 1100, Stock 1200, GST ITC 1300–1320), Total Assets; Current Liabilities (Creditors 2000,
       GST Liability 2100–2120), Total Liabilities, Equity & Reserves (Capital 3000, Opening Stock Adjustment 3100,
       Retained Earnings), Total Equity, Total Liabilities & Equity, and balance verification badge.
   - Strict double-entry invariant and integer paise maintained throughout.

**Verification for this continuation:**
- `worker/src/crypto.js` syntax check passed.
- `worker/test/field-encryption.test.js` expanded with fallback, production fail-closed, and HTTP route assertions.
- `web/reports.html` and `web/reports.js` syntax and layout verified.
- Target branch: `feat/p6-secure-onboarding`.

## Current resume card — Field Encryption Graceful Fallback & Professional Reports UI — 2026-11-21

**Branch:** `feat/p6-secure-onboarding`.

**Completed in this continuation:**
- Implemented deterministic dev/test fallback key `btoa('pos-hybrid-dev-field-encryption-key!')` in `worker/src/crypto.js` for missing `FIELD_ENCRYPTION_KEY`, and production fail-closed behavior with `FieldCryptoError`.
- Added unit tests for fallback, production fail-closed, and end-to-end HTTP creation of parties, bank accounts, and settings without encryption key in `worker/test/field-encryption.test.js`.
- Implemented professional reports UI in `web/reports.html` and `web/reports.js` for Trial Balance, GSTR-1, GSTR-3B, P&L, and Balance Sheet with Indian currency formatting and Schedule III groupings.

## Previous continuation — email OTP and authenticator UX — 2026-11-20

User reported the app described email OTP verification as an authenticator code,
and authenticator setup rejected the entered password. Root cause found for
the misleading OTP prompt: Android reused one failure string that instructed
users to enter an authenticator or recovery code for email challenges too.
The client now labels email and TOTP fields/errors separately. Authenticator
enrollment now displays the Worker's safe error message instead of disguising
every API failure as a sign-in failure, distinguishing wrong-password
responses from account/session or network errors. Worker auth flow remains
unchanged; existing `signup-otp-http.test.js` covers email OTP sign-in and
successful password-confirmed authenticator enrollment. Android build
verification is pending because this checkout has no Gradle executable or
wrapper; rerun the affected flow with the next signed APK to determine whether
the server reports `incorrect password` or another setup failure. Do not delete
any account and do not inspect or print secrets.

**Verification for this continuation:** baseline `npm run test:unit` passed
628/628; targeted `node --test test/signup-otp-http.test.js` passed 11/11;
Android strings XML parsed and `git diff --check` passed with CRLF-aware Git
whitespace handling. Android compilation could not run (`gradle` and
`android/gradlew` are unavailable in this checkout).

## Current resume card — template mapping and architecture map — 2026-11-20

**Branch:** `feat/p6-secure-onboarding`. Existing worktree contains unrelated
user changes and local files; preserve them. Never stage `otpserver.env`, the
sample spreadsheets, or other unrelated untracked files. User explicitly said
not to delete any account.

**Completed in this continuation:** Item and party planner tests map the sample
headers; XLS/XLSX use the first sheet only. Item imports preserve purchase price,
discount metadata, minimum quantity, and named location. Opening Stock Quantity
creates a FIFO lot valued at purchase price and a balanced Dr Stock / Cr 3100
voucher in the same D1 batch. Party import maps shipping address and party
opening balance; Android asks customer/supplier and Dr/Cr before upload. Party
opening balance remains a party ledger voucher, distinct from item opening stock.
Discount Type and Sale Discount are stored verbatim and do not alter sale price
or GST. `docs/ARCHITECTURE_MAP.md` now points to these paths and tests; `AGENTS.md`
already requires updating the map for feature file changes.

**Verified:** the Worker unit suite passed 628/628; planner/import route tests
passed 32/32 for this party-import fix. Wrangler dry-run and the production
deployment succeeded; migration 0049 is applied. Android build verification and
a signed APK are still pending because this checkout has neither Gradle nor a
Gradle wrapper, and Codemagic dashboard access was unavailable. Do not print or
inspect secret values. The unauthenticated `/items` HTTP 401 is the API auth
response, not a Wrangler CLI login error.

**Party import visibility fix:** after a successful import, clear stale party
search/type filters before reloading so new customers/suppliers do not remain
hidden. The party import prompt now names the sample template fields. Regression
coverage remains in `worker/test/bulkimport.test.js` and
`worker/test/bulk-import-http.test.js`; Android build verification is pending.
Codemagic `android-fast-verify` now also triggers on pushes to
`feat/p6-secure-onboarding`, building a signed `com.hisab.pos` artifact with the
permanent release key. Non-tag branch builds do not create GitHub releases.

**Stock/item visibility fix:** StockFragment now resets catalogue search and
kind/availability filters after successful single item creation, item import,
stock import, and stock adjustments before refreshing the cache. This prevents
new or newly stocked items from being hidden by a previous filter.

**Template fields (headings only; do not import demo rows):** item: Item Code,
Item Name, HSN, Sale Price, Purchase Price, Discount Type, Sale Discount,
Opening Stock Quantity, Minimum Stock Quantity, Item Location, Tax Rate, Tax
Inclusive. Party: Name*, Contact No., Email ID, Address, Opening Balance,
Opening Date (repeated header in source), Shipping Address. Optional fields stay
optional; existing mandatory name/price/HSN and opening-entry validation remain.

### User update

- User reports they have updated the Brevo API key in the Worker's variables
  and secrets. Do not inspect, print, copy, or record the key value. This is a
  new configuration fact and may supersede the older provider-configuration
  blocker below, but delivery has not yet been verified.

### Inspection completed

- Read the current resume/checkpoint notes and the relevant spec sections:
  item master (3.1), party master/import (9.1, 9.3), and security (10.2).
- `otpserver.env` has Brevo SMTP-style configuration keys, while
  `worker/src/email.js` currently sends via Workers Email or Resend only. A
  Brevo API delivery adapter should use the Worker's secret binding; keep local
  file secrets private and avoid copying them into source.
- Existing server endpoints already implement `POST /items/import` and
  `POST /parties/import` using CSV. Android Stock offers CSV item import;
  Android Parties currently has no bulk-import UI. The supplied item workbook
  has columns for item code/name, HSN, sale/purchase prices, discount, opening
  stock, minimum stock, location, tax rate and inclusive-tax flag. The party
  workbook has name, contact, email, address, opening balance/date and shipping
  address. Several sample fields are unsupported by the present data model;
  do not silently discard money, opening stock, or other meaningful columns.
- Existing tests show backend item create and import routes work. Android
  `StockFragment` uses `PosApi.createItem()` and refreshes the catalogue after
  success; the reported no-op still needs a focused Android-side reproduction.
- Verification baseline: `npm run test:unit` passed **617/617**.
  `npm test` ran 744 tests, of which **617 passed and 127 failed** because live
  HTTP tests could not connect to the required test Worker server (`fetch
  failed`).
- Current scope is Phase 6. Proposed work needs an implementation plan before
  changes because it spans API/client/import behavior; schema/dependency changes
  require separate approval under AGENTS.md.

### Next action

Resume by confirming the user's Brevo API key is available as the intended
Worker secret name (never reveal its value), then add an isolated API-send test
and implement the provider adapter. Reproduce/fix Android item creation. Add
sample-compatible item and party import previews, preserving current ledger
posting for confirmed opening balances and stock. Resolve unsupported sample
columns through explicit mapping or a scoped follow-up before importing them.
Add tests before implementation and update this card with exact results. Do not
deploy, push, apply migrations, or delete accounts as part of this handoff.

## Current checkpoint — Secure onboarding, 2FA, encrypted fields, native reports — 2026-11-20

**Branch:** `feat/p6-secure-onboarding`. Commit `43c0096`, tag `v1.1.11`.
Deployed 2026-11-20 with owner approval:

- D1 backup: `/tmp/opencode/pos-deploy/20261120/pos-before-0048.sql`.
- Migration `0048` applied; `people`, `otp_challenges`,
  `person_recovery_codes` and `webauthn_credentials` exist in production.
- `FIELD_ENCRYPTION_KEY` set (32 random bytes, base64).
- Worker deployed as version `126c7a2e-e246-40ae-8189-8b80818d1a74`.
  Post-deploy probes: `/shop` 401, bad `/auth/login` 401.
- Android tag `v1.1.11` pushed for the Codemagic signed release. No GitHub
  Actions run or Codemagic artifact was observed at handoff.

**BLOCKER:** no email provider is configured in production (`RESEND_API_KEY`
absent and no `EMAIL` binding). `/auth/signup/start` therefore cannot deliver
an OTP yet; existing logins and all non-email flows are unaffected.

### Delivered

- **Person-level signup** (migration 0048, unapplied): email OTP start → verify
  → complete. OTPs are SHA-256 hashed, expire in 10 minutes, rate-limited, and
  attempts-capped. A verified challenge issues a separate 64-hex signup token;
  it is single-use and never the challenge id. `complete` creates the global
  person plus their first company/owner and returns a session.
- **2FA login**: `/auth/login` returns HTTP 202 `{twofa_required, challenge_id,
  method, methods}` for person accounts. A session is minted only by
  `/auth/login/verify` (TOTP, emailed code, or one-time recovery code).
  `/auth/login/email-otp` is the fallback. Legacy company/staff logins keep
  their existing single-factor path and still work before 0048 is applied.
- **TOTP**: RFC 6238, ±1 step, AES-GCM-encrypted secret, `otpauth://` URI,
  10 one-time recovery codes stored hashed. Endpoints `/auth/totp/start` and
  `/auth/totp/confirm`.
- **Field encryption**: AES-GCM v2 envelopes with key id + key rotation for
  `parties.gstin`, `bank_accounts.account_number`, `settings.gstin`, and
  `settings.merchant_upi_vpa`. Tampering/wrong key fails closed.
- **Tenant isolation**: new companies no longer copy the `default` company's
  settings, and settings reads no longer fall back to `default`. Universal
  starter values now come from code defaults (`TENANT_DEFAULT_SETTINGS`), not
  another tenant's rows.
- **Android**: the account flow now offers email-verified signup (email → OTP
  → username/password/company) alongside the existing direct company form.
  Login handles the 2FA challenge (TOTP, email fallback, recovery code) and
  offers authenticator enrollment with one-time recovery codes. Books reports
  are native Material views with INR grouping, status chips,
  Today/Week/Month/FY-quarter/Custom pickers, and CSV/PDF sharing instead of
  raw JSON.

### Verification actually run

- `cd worker && npm run test:unit` — **615/615 passed, 0 failed** (includes the
  new signup/2FA and field-encryption suites).
- Android `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` with the
  local Gradle 8.9/JDK 17 toolchain — **BUILD SUCCESSFUL**, **162 tests, 0
  failures, 0 errors**, lint clean.
- `node --check` passed for `index.js`, `otp.js`, `email.js`, `userauth.js`.

### Remaining deployment follow-up

1. Configure delivery: either a Workers `EMAIL` binding or
   `RESEND_API_KEY` + `RESEND_FROM_ADDRESS`. Until then email OTP signup and
   email 2FA fallback return a clear configuration error.
2. Confirm the Codemagic `v1.1.11` signed artifact and install it on a device.

### Open questions / follow-ups

- Android signup collects optional GSTIN, state code and address (owner
  decision: optional). No onboarding field is mandatory beyond company code
  and legal name.
- Existing plaintext `gstin`/`account_number`/UPI rows remain readable and are
  re-encrypted on the next write; a one-off backfill is not included.

## Paused — Vyapar-wide search parity — 2026-11-17

User wants a Home-level search covering **everything Vyapar has** (items,
parties, transactions — not just the per-tab filters already in
`StockFragment`/`PartiesFragment`), explicitly deferred to a later session.

Evidence gathered (static resource inventory only, no JADX decompile this
session — JADX/adb providers aren't configured on this machine):
- Vyapar has one Home search bar (`res/layout/home_search_layout.xml`,
  `vyapar_search_bar.xml`) wired to Android `SearchManager`
  (`res/xml/searchable.xml`) that routes into a dedicated results screen
  (`activity_searchresults.xml`), fanning into three typed lists — items,
  parties, transactions — each with its own bottom-sheet filters and empty
  state.
- Hisab already has the *local* half of this per-tab: `PartiesFragment.kt`
  (name/code/phone search + customer/supplier chips, `PartyPolicy`) and
  `StockFragment.kt` (name/code/barcode/taxCode/id search + kind chips),
  both filtering already-fetched/cached lists. Books and Services have no
  search at all.
- The actual gap vs Vyapar is the **cross-entity Home entry point** — nothing
  today searches parties + items (+ transactions) from one place.

**Next when resumed:** scope exactly what "transactions" means server-side
(sales/receipts/payments — check if `/parties/:id/ledger` or an existing
endpoint already returns enough, or if a new read endpoint is needed), then
design the Home search bar → combined-results screen → existing detail
screens (reuse `openPartyDetails`/`openItemDetails`, don't build new ones).

- Title-case follow-up (2026-12-06): Item Details now formats item kind, category and saved default stock location in details/edit surfaces using the shared `displayName()` helper; saving the location applies the same presentation casing while category persistence still uses its canonical normalizer. Party statement and party ledger transaction types/payment modes and service billing/status labels now use the same formatter, with enum underscores presented as spaces. F-95 remains Partial pending a complete audit of all dynamic text sources. Static verification only; no Android build/runtime run.

- Home Party Statement shortcut (2026-12-06): the Home quick link and Party Show All action now open a searchable company-scoped party picker and route the selected party to the existing statement/details screen. It reuses the Home Room/server party data, checks the current session/company scope after any network fetch, and shows explicit access/load/empty/no-match states. No new endpoint, schema or ledger logic. `git diff --check`, Worker syntax validation, strings XML parsing and new resource-reference checks pass. Android build verification is unavailable locally because Java is missing. F-20 remains Partial because network-linked parties are not modeled.

- Item category display casing (2026-12-06): shared `displayName()` formatting now covers the item-details category, catalogue tile category, and POS category chips, replacing underscores for display only. Stored/filtered category values still use the existing canonical form. F-95 remains Partial pending full surface verification. Static checks pending; no Android build/runtime run.

## Current resume card — Phase 6 Android usability and device acceptance — 2026-10-28

**Branch:** `feat/p5-auth-foundation`; session baseline `4b31889`; tag `v1.1.5` points to the Android fix commit `a8786b4`.
**Scope:** Phase 6 Android auth, catalogue/stock setup, party lookup and
credit-sale usability, with the production Worker already repaired and deployed.
Older sections below are historical checkpoints unless this card says otherwise.

### User-requested reference APK reconnaissance

- Located `apk/Vyapar v31.0.1 (Premium).apk`; REA 6.8.0 archive/signing readers
  completed. User approved the local JADX headless MCP 0.7.1 provider install;
  release JAR checksum was verified and the scoped provider doctor is healthy.
- REA decoded package `in.android.vyapar`, version `31.0.1` / code `728`:
  37,807 classes and 345 declared components. These are static observations,
  not runtime screen or official-publisher verification.
- Direct local REA stdio MCP inspection completed for Home, Party Details,
  Item Details and Reports class inventories (40/21/18/5 methods). Raw evidence
  stays under `/tmp/opencode/vyapar-mcp/`; the REA analysis jobs finished.
- Handler decompilation remains unresolved: Home `onCreate` exceeded a 1,536 MiB
  heap; Reports `onCreate` failed disassembly with a 2,048 MiB heap. Neither is
  claimed as recovered behavior. Packaged resources and metadata support the
  preliminary feature map, not complete runtime workflow reconstruction.
- User approved **all discovered modules, staged**, including later-phase
  candidates. `docs/feature-parity-log.md` records 44 groups, acceptance gates,
  dependencies and next actions. This does not waive posting/schema/API review.
- Exported `docs/reference-apk-inventory.csv`: 1,425 rows (345 manifest components,
  1,032 layout variants and 48 menus). All 124 module-register anchors were checked
  against the exact manifest/archive. Static inventory is not runtime parity.
- Implemented the first Phase 6 slice (F04): Parties name/code/phone search,
  All/Customers/Suppliers filters, counts, distinct no-party/no-match/load-failure
  states, refresh, same-login state restoration and stale-result/selection guards.
  Existing party create/group/ledger/payment actions remain linked.
- Tests first: the new filter tests failed compilation because the API did not
  exist. `python3 /tmp/opencode/run-party-policy-tests.py` now passes **9/9**.
- Baseline and post-change `cd worker && npm run test:unit`: **594/594**. No
  financial logic, migrations, public APIs or production data changed.
- REA `list-adb-devices` with the existing Windows SDK adb found **zero devices**.
  Reference walkthroughs and Hisab device acceptance remain blocked on a device.
- Android verification now works through native Windows Gradle 8.9/JDK 17/SDK,
  using file-redirection to resolve the WSL stdout-console failure. The full
  final unit/build/lint run succeeded in **6m 28s**: **139 tests / 21 suites**, no
  failures/errors/skips; debug APK assembled; lint had no errors (94 app-wide
  warnings). A new result-count warning was fixed with native quantity resources.
- F04 is **build-verified**, not device-accepted. No verification jobs remain
  running. Next: connect a disposable reference/Hisab test device, confirm the
  reference flow, and exercise F04's empty/failure/rotation/login-change cases.
- Existing whole-tree whitespace failure: functional specification line 248.
  The unrelated protected file was preserved.

### Paused reference-code extraction handoff — 2026-10-28

- User asked to pause and continue the APK-assisted parity work later.
- The reference APK remains at `apk/Vyapar v31.0.1 (Premium).apk`; its pinned
  SHA-256 is `0689182b2d5a0e5a5db8bb67a4c103da69037fefe96020c5b5cdf5630b4b9de7`.
- Local reference resources were extracted and decoded for the next Party/Item
  slices: party listing/search, party details/statement, item details/pricing,
  and the Party/Item menus. They are under the ignored directory
  `apk/build/reference-code-20261028T215129Z/resources/`; `index.json` records
  member hashes and the aapt2 decoder.
- A focused REA method export was attempted using the pinned JADX provider. The
  output is under `apk/build/reference-code-20261028T215129Z/`. The three
  PartyDetails method probes returned provider errors, so no decompiled source
  is claimed from that attempt and no unchanged retry was made. This is partial
  evidence, not the original app source or a complete source export.
- The next extraction should use the existing successful class inventories and
  smaller, focused method probes only after reviewing the retained provider error;
  do not assume the reference APK contains backend source.
- Current working tree contains substantial pre-existing Worker/spec/migration
  modifications. Preserve them; do not reset or clean the tree. The current
  Android Parties changes are also uncommitted and build-verified but not
  device-accepted.
- Resumed APK-assisted work on 2026-10-29. Focused REA class inventories
  completed for Party Details (21 methods, evidence
  `ev_10338993b6cb224f8d9b14d637d9ee4ff17f8f40f9fc014e1946b35d0adf6d40`) and
  Item Details (18 methods, evidence
  `ev_e80aca43b35ea81feed580ffb75a20f4567f3e9d609e2f22541dd98ea6c2a736`).
  JSON is retained at `/tmp/opencode/reference-resume-20261029/`.
- Implemented F06 Party profile and statement presentation. A new
  `PartyDetailsFragment` is reached from the existing party ledger dialog and
  displays server-computed outstanding, aging and statement entries. No new
  accounting write or endpoint was added; receipt/payment/edit remain in the
  existing flow.
- Final Android verification for F06 passed: **141 tests / 22 suites**, zero
  failures/errors/skips, debug APK assembled, and lint had zero errors with 94
  app-wide warnings. The final rerun after stale-session protection completed in
  **4m 30s**. F06 is build-verified, not device-accepted.
- After the first `v1.1.6` delivery, the user reported Android “package invalid”.
  The local debug APK is a valid ZIP with an Android manifest and package
  `com.hisab.pos.debug`; the exact downloaded Codemagic APK was not available for
  direct inspection. Codemagic now validates the release package name and
  `apksigner` result, then emits a clearly named `hisab-v*-release.apk` artifact.
- The user reported the same install failure after `v1.1.7`. Tag builds could
  also expose duplicate generic APKs from two release workflows. The Codemagic
  config now triggers tagged releases only through `android-fast-verify`, exposes
  only the validated `hisab-v*-release.apk`, and records package/signature/
  alignment/archive checks beside it.
- Started F08 from the local REA evidence. Item Details (18 methods, evidence
  `ev_b4687a30ec8bffad89a4700b188314524a278333586bccb71f2ed99929c30e2b`) and
  Item Adjustment (19 methods, evidence
  `ev_dfa5c92ef1c098a2d751d1a33e5239d793765cff1edc2de0f188d6032fe96073`) were
  inspected. A read-only `ItemDetailsFragment` now presents the existing
  tenant-scoped catalogue cache; adjustment and editing contracts remain
  separate.
- Resumed company-isolation debugging. Found that `PosApi` sent the legacy
  deployment till token for `/shop` and `/items` even after a company session
  had been created. That made the Home/More identity show `default` and caused
  the delayed catalogue refresh to load default-company dummy items. The client
  now prefers the active session token and falls back to the legacy token only
  before sign-in; a regression test covers the precedence.

### Completed in the current checkpoint

- Production Worker deployed at `https://pos-api.saikat212567.workers.dev`;
  current deployed version is recorded in the production repair section below.
- Existing `default` company data was inspected without destructive cleanup:
  10 products, 8 stock lots containing 573 units, and 1 active customer.
- Android Stock now has visible **Adjust stock** and **Import opening stock CSV**
  actions. Item CSV import explains that catalogue rows start with zero stock.
- Books boundary rows navigate to their workspaces; report dialogs format labels
  and INR amounts instead of showing raw JSON; sale rejection shows the server
  reason.
- Android fix commit `a8786b4` and tag `v1.1.5` are pushed for Codemagic.
- Worker identity fix commit `f6b78f3` is pushed and deployed as version
  `0906553f-7ae8-40cb-9c31-10020a867e0e`.
- Worker verification: `cd worker && npm run test:unit` **594/594 passed**.

### Remaining work / next actions

1. Download the next validated `hisab-v*-release.apk` Codemagic artifact and
   verify installation on the user's device; if it still fails, provide the exact
   Android installer message and the APK file for direct `aapt`/`apksigner` checks.
2. Verify F08 on a device, then inspect the Item Adjustment contract before
   adding any new stock-writing UI; do not copy obfuscated reference code
   directly into Hisab.
2. Check Codemagic tag `v1.1.5`, download the signed `app-release.apk`, and
   verify package `com.hisab.pos`, version `1.1.5`, and the signing certificate.
3. On a disposable device, verify end to end with real owner credentials:
   login using company code `default`; refresh catalogue; import items; import
   opening stock; create/select the existing customer; post a credit sale; open
   Books and each report. Confirm stock and party ledger changes server-side.
4. Decide whether the existing default catalogue/sales are intentional demo data.
   Deleting or resetting them is destructive and has not been performed.
5. If the device flow exposes a new failure, capture the exact screen message or
   response and add a focused regression test before changing production.
6. Windows local debug verification now passes via the launcher recorded in
   `docs/feature-parity-log.md`; use Codemagic for the permanently signed release.
   Do not claim device acceptance until the signed APK is installed and tested.

### Company creation repair — 2026-10-28

- Root cause confirmed in production: `auth_users` had an extra global unique
  index on `username`, contradicting the intended per-company uniqueness and
  blocking reuse of an owner username in a new company.
- Added migration `0037_remove_global_username_unique.sql`, which drops only
  `auth_users_username_global_idx`; the composite per-company unique indexes
  remain in place.
- Added a regression test proving the same owner username can create two
  isolated companies. Focused auth verification passed **18/18**; full Worker
  verification passed **593/593**.
- Backed up remote D1 to
  `/tmp/opencode/pos-deploy/company-username-fix/pos-before-0037.sql` before
  applying the migration.
- Applied migration `0037` and deployed Worker version
  `3e286513-b8e9-4954-887d-7194bbd04ed3`.
- Post-deploy checks show the global index is gone, company/user/product counts
  are unchanged (`1/1/10`), and malformed `POST /companies` still returns the
  expected validation response. No test company was created.

### Company identity and Android catalogue isolation — 2026-10-28

- Android More, Books, and Home now show the company legal name and company code
  instead of the internal server company ID.
- `/shop` now returns the company registry name/code and falls back correctly
  when copied settings contain a blank or stale legal name.
- New-company onboarding writes its legal name into that company's settings.
- Android clears only the replaceable local product cache when the signed-in
  company changes or the user signs out; queued sales are preserved.
- Added Worker profile regression coverage (**19/19** focused auth tests).
- Worker full suite passed **593/593** and `wrangler deploy --dry-run` passed.
- Android cloud verification is required for the signed APK; local Gradle is
  using the cached WSL toolchain and its result is recorded after completion.
- Worker version `0906553f-7ae8-40cb-9c31-10020a867e0e` was deployed after
  approval. Unauthenticated `/shop` returns `401`, and remote counts remain
  unchanged (`2` companies, `2` users, `10` products and `1` party under
  `default`; no rows were added to the new company).
- The final Worker suite passed **594/594** after the registry fallback test.

### Later scope, not current acceptance work

- Item-master edit UI is not yet exposed in Android; the server PATCH route
  exists. Add it only if item editing is required after stock/device acceptance.
- Full POS-layout redesign and Phase 7 geofencing/DPDP consent remain future
  work; geofencing is not part of the current Phase 6 acceptance.

### Android usability repair — 2026-10-27

- Added a visible Stock-screen opening-stock CSV action using the existing
  server-side `/stock/import` ledger route. Item catalogue CSV import now shows
  the exact required headers and explains that catalogue creation starts at zero
  stock; opening stock is a separate costed posting.
- Added a visible item picker for stock adjustments, so stock-in/out is not
  hidden behind an individual item detail dialog.
- Books boundary rows now navigate to the relevant workspace, report dialogs
  render readable labels and rupee amounts instead of raw JSON, and rejected
  credit sales show the server's actual reason (for example insufficient stock).
- Remote default-company inspection confirms the current data is in `default`:
  10 products, 8 stock lots / 573 units, and one active customer. No production
  rows were deleted or altered.
- Worker verification after these changes: `npm run test:unit` **592/592**.
- Android local build was attempted but WSL's SDK has Windows-only/corrupt
  Build Tools (`aapt` missing); Codemagic remains the Android verification path.

### Implemented and cloud-build verified

- `GET /customers`: named sales/owner/admin sessions only, exact `{id, code, name}`
  projection, active customers only, name/id ordering, `Cache-Control: no-store`.
- Sales gains only `customers.read`. Both legacy tokens and other named roles
  are denied. Session company must match the server deployment company; SQL is
  scoped to that company. Client-supplied scope/filter/permission overrides cannot
  widen access. Existing party, ledger, settlement and write gates stay admin-only.
- Android credit picker uses the restricted route, not `/parties`, with distinct
  sign-in, forbidden, endpoint-unavailable, empty-list and connection states.
- Lookup results and selections are bound to a non-secret per-login identity.
  Old results/selections are rejected after logout/new login or process restart;
  same-login Activity recreation retains selection. No session token is saved in
  Activity state. The selected party ID is captured before asynchronous queueing.
- No ledger/tax/numbering changes, schema changes, new dependencies or production
  actions. Existing unrelated working-tree edits were preserved.

### Verification actually run

- Worker baseline: `npm run test:unit` **555/555**.
- Tests first: focused Worker run had 20 expected failures before implementation;
  Android policy tests initially failed compilation on the not-yet-added APIs.
- `node --test test/customers-http.test.js test/userauth.test.js test/auth-session-http.test.js test/auth-legacy.test.js`:
  **65/65** (includes 25 new lookup cases).
- Final `npm run test:unit`: **580/580**, zero skipped/failed.
- `node --check src/index.js`, `node --check src/userauth.js`, and
  `node --check test/customers-http.test.js` passed from `worker/`.
- Compiled the pure Kotlin policies/tests with cached Kotlin 2.0.20 (JVM target
  17); JUnitCore ran `com.example.pos.SessionAuthPolicyTest`,
  `com.example.pos.CustomerLookupPolicyTest`, and
  `com.example.pos.CreditSalePolicyTest`: **15/15**.
  The first standalone compiler attempt lacked its coroutine runtime dependency;
  adding the already-cached runtime fixed that tooling error. No installs.
- Scoped `git -c core.whitespace=cr-at-eol diff --check` passed. This setting
  recognizes existing CRLF files without changing global Git configuration.
- Owner approved commit/push and cloud verification on 2026-10-23. Worker
  `npm run test:unit` was rerun before commit: **580/580**. Only the intended
  implementation/tests and this checkpoint were committed; the earlier unrelated
  Phase 3 progress note remains unstaged along with other pre-existing edits.
- GitHub Android run **40014538895**, commit
  `6c1bba0fbd688f971ffce8d4937439dce2159fb9`, completed **successfully**:
  `gradle :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` passed.
  The workflow's existing `/items` authentication smoke returned **HTTP 200**;
  that check does not exercise or deploy the new `/customers` endpoint.
- APK/report artifact: **hisab-ui-debug-61**, ID **12527418068**.
  Run: https://github.com/saikatx21/hisab/actions/runs/40014538895
  Artifact: https://github.com/saikatx21/hisab/actions/runs/40014538895/artifacts/12527418068
  The workflow retains artifacts for three days. No physical-device test was run.

### Remaining verification / next action

- **Production Worker was not deployed.** The new APK needs a compatible
  `/customers` endpoint before online selection works; it shows an explicit
  API-update message on 404 rather than falling back to the admin-only party API.
- Local Gradle/Kotlinc remain unavailable on PATH and the checkout has no Gradle
  wrapper; full Android verification was performed by the cloud workflow above.
- Before any production deployment, reconcile this beta branch with the separate
  `feat/p4-einvoice-primitives` worktree/deployed Worker; do not overwrite newer
  hardening. The older deployment notes below are historical, not current proof.
- Device acceptance after an approved compatible API rollout: named sales user
  selects a customer in Credit checkout; no suppliers/private fields; forbidden
  roles cannot select; empty/failure messages are truthful; logout/login and
  Activity recreation do not reuse another login's selection; cash/UPI remain
  unattributed. Use disposable data for financial flow tests.
- Persistent customer cache and its Room migration are now implemented in the
  next bounded app slice below. No new compliance questions for this read-only
  lookup.

### Company-scoped catalogue/FIFO slice — 2026-10-27

- Verified the partial catalogue tenancy migration (`0025_core_catalog_company_scope.sql`).
- Product and stock-lot reads/writes, sale item resolution, FIFO consumption,
  stock adjustments, opening stock, purchases, supplier returns, credit-note
  lot restoration, and stock reports now carry the server company boundary where
  the migrated tables support it.
- Updated Worker fixtures to apply migration 0025 and seed products in their
  fixture company. Added a cross-company catalogue/sale regression test.
- Verification: `npm run test:unit` **583/583**; syntax checks for `src/index.js`,
  `src/fifo.js`, and `src/reports.js` passed.
- `npm run migrate:local` remains blocked by Wrangler/local runtime memory
  failure (`write EPIPE`, tcmalloc allocation failure); no migration was applied.
- The remaining core financial-table tenancy work requires a new reviewed schema
  migration and corresponding posting/report query changes.

### Core financial company-scope slice — 2026-10-27

- Added un-applied migration `worker/migrations/0026_core_financial_company_scope.sql`.
  It scopes sales, sale lines, COGS allocations, sale payments, vouchers,
  voucher lines, invoice series, and settings; it also rebuilds the settings and
  numbering keys so two companies can use the same setting names and invoice
  number independently.
- Updated server-side settings reads/writes, company onboarding settings copy,
  voucher posting, trial balance, sale numbering, sale history/reprint, FIFO
  allocation provenance, and the main accounting reports.
- Added a regression test proving two companies can post the same invoice number
  independently while sales, vouchers, catalogue lookups, and trial balances do
  not cross company boundaries.
- Verification: `npm run test:unit` **584/584**; syntax checks for
  `src/index.js`, `src/ledger.js`, `src/reports.js`, and `src/userauth.js` passed.
- Production deployment was not performed. Local migration execution remains
  blocked by Wrangler's observed `write EPIPE`/tcmalloc allocation failure.
- Credit-note tables and GSTR query scoping remain in the next financial-table
  slice; they were deliberately not claimed as complete here.

### Credit-note and GST-report company scope — 2026-10-27

- Added un-applied migration `worker/migrations/0027_credit_note_company_scope.sql`
  for credit notes, credit-note lines, and return allocations. Credit-note
  numbering is now unique per company.
- Scoped the atomic credit-note writer, return allocation planner, original-sale
  lookup, sale-line snapshots, credit-note idempotency, and stock-return
  provenance to the server company context.
- Scoped sales-register credit notes, historical stock-return events, GSTR-1
  preflight/B2B/B2C/HSN/document-range/CDNR queries, and GSTR-3B voucher totals.
- Added a cross-company credit-note regression test.
- Verification: `npm run test:unit` **585/585**; syntax checks for
  `src/index.js`, `src/refunds.js`, `src/reports.js`, and `src/gstr.js` passed.
- No production migration or Worker deployment was performed. Local Wrangler
  migration execution remains blocked by the previously observed EPIPE/tcmalloc
  allocation failure.

### Android company onboarding — 2026-10-27

- Replaced the More-screen username-only sign-in path with company-code login
  against `POST /auth/login`.
- Added a real Create Company form for company code, legal name, owner username,
  and password. It calls `POST /companies`; the first owner session is stored in
  the existing encrypted session store and immediately opens the signed-in app.
- Added client-side validation and clear server/network failure states. The app
  continues to display the server-authoritative company ID and restores the
  encrypted session after process restart.
- Added pure policy tests for company-code login body and onboarding validation.
- Android verification: local Windows Gradle completed
  `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` successfully in
  `company-onboarding-gradle.log` (56 actionable tasks; existing deprecation
  warnings only).
- Production API compatibility and physical-device acceptance remain pending.

### Empty-company item setup and CSV import — 2026-10-27

- Added `POST /items/import` for owner/admin catalogue setup. It accepts CSV or
  JSON `{ "csv": "..." }`, reuses the single-item validator, keeps prices and
  GST as integer paise/basis-point cells, and returns created IDs plus line-level
  validation/duplicate errors without partially valid rows being lost.
- Item import remains company-scoped and creates no stock or ledger entry;
  opening stock remains a separate FIFO/ledger operation.
- Added Android Stock-screen CSV file picking, server validation, result counts,
  error feedback, and an empty-company message that points an admin to create or
  import the first catalogue items.
- Added pure planner coverage, HTTP coverage for validation/duplicates/company
  isolation/permissions, and Android integration compilation coverage.
- Verification: `npm run test:unit` passed **590/590**; Android Windows Gradle
  passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` in
  `company-item-import-gradle.log`.

### Stable release attempt and report tenancy hardening — 2026-10-27

- Release compilation reached Kotlin/Java compilation, R8 shrinking, release
  unit tests, and lint successfully. Packaging was blocked because the protected
  release signing config has no local `CM_KEYSTORE_PATH`; no unsigned/debug APK
  is being presented as the stable `com.hisab.pos` release.
- Fixed the remaining report-settings tenant edge: when a report omits `from`,
  its financial-year default now reads `fy_start` from the server-selected
  company instead of an unscoped settings row.
- Added a cross-company regression test for that default-period behavior.
- Focused report verification: **17/17 passed**. Final `npm run test:unit`
  verification passed **591/591**.
- Report hardening checkpoint committed as `25be31b` and pushed to
  `feat/p5-auth-foundation`; the previously prepared Android release tag remains
  `v1.1.2`.

### Production onboarding repair — 2026-10-27

- Reproduced the installed-app failure against the configured Worker: production
  was serving the old auth route (`POST /companies` returned 401 and login used
  the old error contract), so the Android session never became admin-scoped.
- Backed up remote D1 to `/tmp/opencode/pos-deploy/pos-before-company-scope.sql`.
- Applied `0024_companies.sql` and new compatibility migration
  `0036_company_settings_compat.sql`. The remote database already had the later
  entity-scope migrations `0030–0034`, so local `0025–0027` were deliberately not
  replayed; forbidden draft `0006` remains unapplied and restored in the repo.
- Deployed Worker version `bb1d53d9-866d-40c8-bc43-254aa31cb6e5` to
  `https://pos-api.saikat212567.workers.dev`.
- Post-deploy probes: `/auth/login` now returns the company-code error contract
  (`401` for invalid credentials), `/companies` is public and validates input
  (`400` for missing company code), and `/items` remains correctly protected
  (`401` without a token). No test company or financial data was created.
- A real owner login and item-creation smoke test still needs the user's actual
  credentials on the device; no credentials were logged or invented.
- Production follow-up deployed version `1ebbe7ef-1a54-4146-aec8-807f767328d9`
  with a narrow bridge for the existing historical entity-scoped owner account
  to log into the `default` company; focused auth verification passed **17/17**
  and the final Worker suite passed **592/592**.

### Phase 6 app-side continuation — session-scoped offline customer lookup — 2026-10-24

- Added a bounded app-only cache for the customer picker. After one successful
  `/customers` lookup, the Credit picker can open the last successful list
  immediately when the network is unavailable, then refreshes in the background.
- Cache entries are keyed by the non-secret live-login identity already used by
  the picker. Logout clears the cache; a different login cannot reuse the old
  party IDs. Cash, UPI, card and split modes still clear customer attribution.
- This slice intentionally does **not** add a Room table or migration. The
  persisted offline customer cache remains a separate reviewed schema step; the
  current cache is process-memory only and is discarded on logout/process death.
- Added pure policy coverage for same-session/non-empty cache use and cross-login
  rejection in `CustomerCachePolicyTest.kt`.
- No Worker route, ledger entry, tax calculation, numbering rule, or production
  deployment changed.

### Phase 6 app-side continuation — tenant-scoped Room customer cache — 2026-10-24

- Added Room schema version 5 with `CustomerEntity` keyed by server-provided
  `company_id` plus party ID. Only the cashier-safe `{id, code, name}` projection
  is cached; GSTIN, contacts, credit terms, balances and supplier rows are not.
- Added atomic `replaceCustomerCache(scope, rows)` DAO behavior and
  `MIGRATION_4_5`. Existing catalog and unsynced-sale data are preserved; the
  migration only creates the new cache table and index.
- `/auth/login` now returns `user.company_id`, and the Android session parser
  records it. Missing older responses safely use the `default` scope.
- The credit picker reads the fast same-login cache first, then the tenant-scoped
  Room cache, and refreshes successful server results atomically in the
  background. A queued credit sale still captures the selected party ID before
  leaving the screen.
- Added session-company parser tests. No financial posting, tax, numbering,
  Worker migration or production deployment changed.

**Verification status:** Worker checks are run below. The local Windows Android
toolchain verified `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`;
the signed release still requires the protected Codemagic keystore/API
configuration. No physical-device acceptance has been run.

### Phase 6 app-side continuation — party master edit — 2026-10-24

- Added an owner/admin-only edit action to the Android party ledger dialog. It
  edits code, name, customer/supplier type, GSTIN and phone through the existing
  `PATCH /parties/:id` route, then reloads the party list.
- Empty GSTIN/phone values are sent intentionally so the server can clear old
  optional fields. Opening-balance fields are never sent; their posted ledger
  entry remains immutable.
- Added `sessionPatch` and `PosApi.updateParty`, plus pure request-body coverage
  in `PartyPolicyTest.kt`. No new migration, ledger posting, tax calculation,
  numbering rule or dependency was added.

### Phase 6 app-side continuation — party groups — 2026-10-24

- Added an owner/admin-only Party groups action to the Android party screen.
  It lists the server-backed groups and opens an in-app create form for name,
  label and description.
- Added `PartyGroupPolicy`, `PosApi.fetchPartyGroups` and
  `PosApi.createPartyGroup`. Group creation uses the existing admin session and
  does not create a voucher or journal entry.
- Added pure validation/body tests and the group-create layout. Assignment of a
  party to a group is now available from the existing party edit dialog. The
  same control also sends an explicit `group_id: null` when an owner/admin
  chooses “No group”.

### Stable APK preparation — 2026-10-25

- Changed Android checkout behavior so a sale is never presented as complete
  from local storage alone. The client first persists an idempotent sale intent,
  immediately posts it through `PosApi` to the Worker, and marks it posted only
  after a successful server response. Network/5xx failures remain explicitly
  pending for WorkManager retry; 4xx server rejections remain visible as failed
  and the checkout is not cleared.
- Cached catalog data is display-only until the current session has successfully
  fetched the server catalog. Charging is disabled when the API is not configured
  or the server catalog has not loaded.
- Party, group, ledger, stock-adjustment, customer lookup, report, UPI and sale
  actions continue to use `PosApi`; Room is limited to cache and durable retry
  state. No mock or local-only financial posting path is used.

**Verification for this slice:**

- Worker focused auth/customer run: **65/65 passed**.
- `node --check src/index.js`, `node --check test/customers-http.test.js`: passed.
- Local Android verification passed through the Windows Gradle 8.9/JDK 17
  toolchain: `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`.
- Local unsigned release assembly reached `packageRelease` but correctly
  stopped because the protected `hisab` signing config has no local keystore.
  Run Codemagic `android-fast-verify` for the signed `com.hisab.pos` APK.
- GitHub Android run **40228228831** for commit `719fcec` passed the debug unit
  tests, debug assembly, lint, stable debug signing setup and API `/items`
  authentication check (**HTTP 200**). Downloaded artifact:
  `.cloud-verification/hisab-ui-debug-65/outputs/apk/debug/app-debug.apk`;
  it is package `com.hisab.pos.debug`, version `1.1.0-debug.65`, and is a
  manual-test APK, not the signed release package.
- The `v1.1.0` tag is pushed. A Codemagic signed-release result/GitHub release
  was not visible yet; no release APK is claimed until `com.hisab.pos` is built
  with the protected `hisab-upload-key`.

### Android popup/account/POS repair — 2026-10-25

- Added encrypted Android Keystore session persistence. Account login now
  survives process death and fragment recreation; logout clears the encrypted
  credential and server session. The More screen reads the live `PosApi` session
  instead of a fragment-local flag.
- Added a server-backed Company popup showing the current company ID and legal
  name. Company switching is intentionally not invented: this deployment binds
  one company per server `COMPANY_ID`.
- Books now calls the server report endpoints for owner/admin sessions and shows
  the response in scrollable report popups instead of leaving every report
  permanently locked after login.
- Stock now includes an owner/admin Add item popup that posts `POST /items` to
  the Worker with integer-paise prices, GST rate, HSN/SAC, unit, code and
  barcode; refreshes remain server-backed.
- POS entry now includes quantity guidance (`2*item`), a confirmation popup to
  clear the current sale, and clearer server-posted versus pending-sale states.
- Bumped the Android release version to `1.1.1` / base version code `3` for the
  next APK.

**Release dependency:** the production Worker must be deployed from the reviewed
server branch before login, Books reports, item creation, party groups and the
Company popup can be accepted against the real API. Production deployment is a
separate approved action; no production migration or deploy was performed here.

**Verification for the repair:**

- Worker `npm run test:unit`: **580/580 passed**; Worker syntax checks passed.
- Local Windows Gradle 8.9/JDK 17: `:app:testDebugUnitTest :app:assembleDebug
  :app:lintDebug` passed after fixing the popup/build issues.
- GitHub Android run **40232416639** passed the same checks and the configured
  `/items` API authentication smoke (**HTTP 200**). Manual-test artifact:
  `.cloud-verification/hisab-ui-debug-66/outputs/apk/debug/app-debug.apk`;
  package `com.hisab.pos.debug`, version `1.1.1-debug.66`.
- Unauthenticated probes against the currently deployed Worker returned HTTP
  **403** for `/auth/login`, `/reports/trial-balance`, `/party-groups` and
  `/items`, so production compatibility with the current session-auth contract
  is not yet confirmed. No production data was changed.

## Historical checkpoints (preserved; resume from the card above)

## Main-phase frontend checkpoint — Phase 3 service workspace — 2026-10-15

The beta track is being developed separately, so this session resumed the main
Phase 3 frontend. The Android service workspace is now a **read-only API-backed
view** of the existing service master/capture routes: services, date-effective
rate cards, projects, and timesheets. It also keeps device-cached service items
visible when the API is unavailable. No create/edit action, billing action, WIP
action, revenue recognition, or journal posting was added.

The current checkout is still `feat/p5-auth-foundation` with unrelated beta
changes already present; these Phase 3 frontend edits are intentionally not
mixed into or removed from that work.

- Added typed service DTOs and read-only `PosApi` calls using the existing
  `inventory.read` till token; this does not depend on the beta session-auth
  flow.
- Replaced the placeholder `ServicesFragment` dialogs with loading, empty,
  connection, per-section failure, cached-data, and list states.
- Added exact integer-paise, minute, and GST-rate display helpers with JVM tests.
- Worker baseline after the frontend change: `npm run test:unit` = **555/555**.
- Android verification is **blocked locally**: this WSL checkout has no Linux
  Android SDK/AAPT; the ignored `local.properties` points to a Windows SDK and
  Gradle reports Build Tools 34.0.0 as missing/corrupted. Run the cloud Android
  workflow for `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`.

**Next main-phase action:** run the Android cloud build, then perform the manual
device check for More → Services with a configured API and a read-capable till.

**Branch:** `feat/p3-over-time-billing` (local feature branch; not pushed)

**Workspace:** All implementation, verification, and documentation work for this
session is performed inside `/mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid`.

**Implementation checkpoint:** Step 5 implementation is locally verified but not
committed. The branch is based on `f24c92e` (`feat: add point-in-time service
WIP`) from `feat/p3-service-foundation`.

**This session (2026-10-13) in one line:** Phase 3 service module advanced from
"designed, not built" through Slices A→B→C (master/rate card, projects/
timesheets, Android workspace — all no posting), obtained and encoded a CA
opinion (Slices D + D.1: accounts, date-effective TDS config, and an
APPROVED-gated engagement table), wrote the billing design, and delivered the
posting steps — **Step 1 point-in-time service invoice**, **Step 2 WIP at cost**,
**Step 3 advance receipt (GST on receipt)**, **Step 4 TDS-adjusted receipt and
reviewed 26AS reconciliation**, and the bounded **Step 5 TM/hourly over-time
accrual + milestone invoice**. Worker tests grew 267 → **423**, zero
regressions. Android cloud run `38299391819` passed. See the dated checkpoints
below for each slice. Full session narrative is in `HANDOFF.md`.

**Remote base:** `origin/feat/p3-service-foundation`. The Step 5 branch has not
been pushed.

## Historical deployment resume card — 2026-10-15

### BACKEND DEPLOYED TO PRODUCTION — 2026-10-15 (HISTORICAL)

The owner authorized the production deploy and the environment had an
authenticated `wrangler` session (`saikat212567@gmail.com`, account
`d501...`, D1 `pos` `66f8b8ee...`). Deploy performed and VERIFIED working.

**What was done:**
- Migrations `0007`–`0023` applied to production D1. The forbidden draft `0006`
  was EXCLUDED by physically moving it out of `migrations/` during the apply
  (the `migrations_pattern` glob did NOT reliably exclude it, so a physical move
  was used instead), then restored. Confirmed `0006` is STILL the only unapplied
  migration — it was never applied.
- Worker deployed: `https://pos-api.saikat212567.workers.dev`
  (version `b8ee6755-4346-49f9-a99b-1ae4d49860b9`).
- Verified on production: `POST /auth/register` → 201 (owner bootstrapped),
  `POST /auth/login` → 200 with a session token. The test owner was then DELETED
  so the owner can register their own first owner from the app (auth_users empty,
  registration open).

**Two real bugs found + fixed during deploy (only surfaced on the REAL
runtime, not in Node/local tests):**
1. **`0017` triggers** — Cloudflare REMOTE D1's migration parser rejects
   multi-statement `CREATE TRIGGER ... BEGIN...END;` bodies ("incomplete input",
   code 7500), though local SQLite accepts them. Removed the 3 triggers from
   `0017`; the same invariants are enforced in the Worker Step-5 route code.
   Full suite still 555/555.
2. **PBKDF2 iterations** — `userauth.js` used 210000; the Workers Web Crypto
   runtime caps PBKDF2 at **100000** ("iteration counts above 100000 are not
   supported"), so register/login 500'd on production. Lowered to 100000 (OWASP
   floor; `verifyPassword` reads the count from each stored hash). Redeployed.
   Full suite 555/555.

**Status now:**
- Backend LIVE and functional (auth, parties, stock, UPI, service, sales).
- "api required" on the device is RESOLVED — the app can register/login/UPI
  against production once the latest APK is installed.
- Version is 1.1.0 (code 2 + CI build number).

**Next action (RESUME HERE):**
1. Commit the two fixes (0017 trigger removal + PBKDF2 100000) and push →
   triggers a new Android build with these in the APK.
2. On the device: More → Account sign-in → Create account (your real owner) →
   sign in → Business → set UPI VPA. Verify sales/UPI/party flows.
3. With owner approval, push tag `v1.1.0` → Codemagic signed stable release.
- `0006` stays an untracked local-only draft; never apply it.

### In-app create-account + UPI settings — 2026-10-15 (SUPERSEDED)

Owner wants to create an account and set the UPI VPA from inside the app (not
curl). Built that flow (pushed for cloud build).

- `PosApi.kt`: `register()` (returns CREATED / NEEDS_ADMIN / FAILED /
  NOT_CONFIGURED), `fetchMerchantUpi()` (reads VPA+name from `/shop`),
  `updateMerchantUpi(vpa,name)` (session-authed `PUT /settings` — writing
  settings is admin-gated, so it uses the in-memory session token).
- `MoreFragment.kt`: the Account sign-in dialog now has a **Create account**
  (neutral) button → `register` → "now sign in". A new **Business → UPI
  collection (QR)** row (shown always; subtitle shows the configured payee or
  "sign in as owner to configure") opens a dialog that pre-fills from the server,
  validates the VPA shape client-side, and saves via `updateMerchantUpi`.
- New layout `dialog_upi_settings.xml`; strings added to `strings_party.xml`.
- Braces balanced (44/44); matches the existing Sections/BindingFragment/
  lifecycleScope patterns. `org.json` is only in PosApi main code (runs on
  device), not in JVM-tested pure classes.
- **HARD DEPENDENCY (unchanged):** create-account / login / UPI-save only
  FUNCTION once the backend is DEPLOYED. The production Worker still runs the
  old code, so `/auth/register`, `/auth/login`, new `/settings` 404 until
  `wrangler deploy` + migrations `0008`-`0023` (0006-excluding allowlist, which
  was verified: matches 0002-0005,0007-0023, excludes 0001+0006). The app cannot
  deploy the backend — that is the owner's one required manual step.
- Version is **1.1.0** (version.json code 2 + CI build number); stable signed
  release comes from Codemagic on a `v*` tag — owner-triggered.
- CANNOT verify Android locally (no toolchain); GitHub Actions must pass.
- **Next action (RESUME HERE):** (1) owner deploys the backend (verified steps
  recorded in earlier cards) → create-account/login/UPI start working; (2) check
  the Android run is green and install the APK; (3) with owner approval, push tag
  `v1.1.0` for the signed stable release.

### Stable release prep — version 1.1.0 + Codemagic release path — 2026-10-15 (SUPERSEDED)

- **Android debug build is GREEN** (prior failure was 3 self-tests using
  org.json / an uncapped note — fixed in `f71f2a0`; the build compiles, packages
  and passes in ~1-2 min with the CI caching).
- **Version bumped for the stable release:** `android/version.json` →
  `versionName 1.1.0`, base `versionCode 2`. With the auto-increment
  (`buildIncrement()` reads Codemagic `BUILD_NUMBER` / GitHub `GITHUB_RUN_NUMBER`),
  the stable APK shows **1.1.0** and `versionCode = 2 + <build number>`, so each
  release supersedes the last.
- **Stable release path (owner-triggered — I must NOT push to main or tag a
  production release without explicit approval, AGENTS.md §15):**
    - Codemagic `android-fast-verify` + `android-debug` build the SIGNED release
      (`hisab-upload-key`, `assembleRelease`) on a **`v*` tag** (and `android-debug`
      also on a push to `main`). A `v1.1.0` tag → signed APK published to GitHub
      Releases.
    - Recommended: push tag `v1.1.0` (does not touch `main`) once the owner
      approves and the keystore + `posapi` group are configured in Codemagic.
- **BLOCKER the owner hit on device ("api required"):** login / party / stock /
  UPI need the NEW backend DEPLOYED. Nothing is deployed yet — production Worker
  must get migrations `0018`-`0023` (via the `0006`-excluding allowlist) + the
  new code via `wrangler deploy`, and an owner bootstrapped via
  `POST /auth/register`, and `merchant_upi_vpa` set via `PUT /settings` for UPI.
  Until then the device can only do the legacy till flows (catalog/sales).
- **Next action (RESUME HERE):** (1) deploy the backend (steps below) — this
  unblocks "api required"; (2) with owner approval, push tag `v1.1.0` to trigger
  the signed 1.1.0 release via Codemagic. Do NOT push to main or tag without the
  owner's explicit go.

### Android login screen + version fix — 2026-10-15 (SUPERSEDED)

Two Android changes pushed for the cloud debug build you will install & verify.

**1. Version auto-progression (your reported bug — every APK was v1):**
`app/build.gradle.kts` now sets `versionCode = baseVersionCode (version.json) +
buildIncrement()`, where `buildIncrement()` is monotonic: GitHub Actions
`GITHUB_RUN_NUMBER`, else Codemagic `BUILD_NUMBER`/`PROJECT_BUILD_NUMBER`, else
local git commit count. Debug adds `versionNameSuffix "-debug.<increment>"`.
Each cloud build now gets a higher versionCode, so updates supersede by version.
The More/About screen already shows `BuildConfig.VERSION_NAME (VERSION_CODE)`.

**2. Login screen (session auth on the device):**
- `res/layout/dialog_login.xml` (new): username/password Material text fields +
  status line.
- `strings_party.xml`: added `login_*` strings + an Account section; updated the
  Parties copy to say sign-in is now available (not "not connected").
- `MoreFragment.kt`: a new **Account** row shows signed-in state and opens a
  login dialog (or sign-out). Login validates client-side (`SessionAuthPolicy`),
  calls `PosApi.login` on `Dispatchers.IO`, keeps the dialog open on error,
  stores the session in memory, and re-renders. Sign-out calls `PosApi.logout`.
  Follows the existing `Sections`/`BindingFragment`/`lifecycleScope` patterns.

- **NOT verifiable locally** (no Kotlin/Gradle/SDK). The GitHub Actions `android`
  workflow (now triggered on this branch) must pass `:app:testDebugUnitTest
  :app:assembleDebug :app:lintDebug`. The 11 JVM policy tests (UpiQrPolicy ×5,
  SessionAuthPolicy ×6) run there; the login UI + version are verified by the
  build succeeding and by installing the APK.
- Session token is IN MEMORY only (re-login after process death). Encrypted
  persistence needs `androidx.security.crypto` (owner-approved dependency).
- Still deferred: full POS-layout redesign; on-device party/stock CRUD screens
  (the API client + login now exist to back them); geofencing (Phase 7, last).

**Owner workflow from here:** (1) check the GitHub Actions Android run for the
latest commit — if green, install the debug APK (version now progresses) and
verify login/UPI against the deployed Worker; (2) run the backend deploy
(migrations 0008-0023 via the 0006-excluding allowlist, then `wrangler deploy` —
steps recorded in earlier card below); (3) when happy, promote to the stable
signed release via Codemagic `android-fast-verify` (release key `hisab-upload-key`).

### Android version auto-progression fix — 2026-10-15 (SUPERSEDED)

**Fixed: every APK was version 1 (no progression).** `android/version.json` was
hardcoded `versionCode: 1` and `app/build.gradle.kts` read it straight through,
so every debug and release build was versionCode 1 — Android treated each as the
same version and an "update" would not supersede by version.

- `app/build.gradle.kts` now computes `versionCode = baseVersionCode (from
  version.json) + buildIncrement()`, where `buildIncrement()` is a MONOTONIC
  number: CI build number (`GITHUB_RUN_NUMBER`, else Codemagic `BUILD_NUMBER` /
  `PROJECT_BUILD_NUMBER`), falling back to the git commit count locally, else 0.
  Each cloud build therefore gets a strictly higher versionCode than the last,
  so every update installs over the previous one.
- Debug builds also carry `versionNameSuffix = "-debug.<increment>"`, so
  progression is visible on the More/About screen (which already shows
  `BuildConfig.VERSION_NAME (VERSION_CODE)` via `MoreFragment`). No app code
  change needed — the Gradle values flow through `BuildConfig`.
- Bumping `version.json`'s `versionCode`/`versionName` still raises the floor for
  a marketing release.
- CANNOT be verified locally (no Gradle/SDK); the cloud build will show the real
  incrementing versionCode in `aapt2 dump badging` on the APK.

### Backend deploy plan + Android client slices — 2026-10-15 (SUPERSEDED AS CURRENT)

**Option C in progress: deploy backend, then wire Android.** Branch:
`feat/p5-auth-foundation`.

**Backend deploy readiness (VERIFIED, owner runs the deploy):**
- The full migration chain `0001`–`0023` (EXCLUDING the forbidden `0006`)
  applies cleanly to a disposable SQLite: 48 tables, 0 vouchers, all 7 beta
  tables present. Unit suite 555/555.
- Production currently has `0002`–`0005`,`0007` applied; `0006` must NEVER
  apply; `0008`–`0023` are new/unapplied.
- **Owner-run deploy steps (account/production — not auto-run):**
  1. `cd worker && npx wrangler d1 migrations list pos --remote` (confirm state).
  2. Temporarily add to `wrangler.jsonc`:
     `"migrations_pattern": "migrations/00(0[2-57-9]|1[0-9]|2[0-3])_*.sql"`
     (this allowlist EXCLUDES `0006`), run
     `npx wrangler d1 migrations apply pos --remote`, confirm `0008`–`0023`
     applied and `0006` still pending, then REMOVE the `migrations_pattern` line.
  3. `npx wrangler deploy`.
  4. Smoke: unauth `/items` → 401; `POST /auth/register` bootstraps first owner;
     `POST /auth/login` returns a token; `GET /auth/me` with it works.
  Nothing has been deployed yet; this is the plan, not a performed action.

**Android session-auth client slice (code written; cloud build REQUIRED):**
- `android/.../auth/SessionAuthPolicy.kt` (new, pure, JVM-testable): login/
  register JSON body, client-side username/password validation, login-response
  parsing into a Session, role→admin map. `SessionAuthPolicyTest` (6 JVM tests).
- `android/.../net/PosApi.kt`: `login()` → Session (token held IN MEMORY only —
  a credential is not written to plaintext prefs; encrypted persistence needs
  androidx.security.crypto, a separately approved dependency), `logout()`
  revokes server-side + clears, `signedIn` flag. This unlocks the device
  reaching admin-gated party/stock endpoints once a login UI is wired.
- Still NOT built: the login SCREEN and party/stock device screens, and the full
  POS-layout redesign (UI slices only the cloud build can verify).

**Android UPI-QR client slice (code written; cloud build REQUIRED to verify):**
- `android/.../payment/UpiQrPolicy.kt` (new, pure, JVM-testable): builds the
  `/upi/payment-uri?amount_paise=&note=&ref=` request path, validates a positive
  amount, URL-encodes note/ref, caps lengths.
- `android/.../net/PosApi.kt`: `fetchUpiPaymentUri(amountPaise, note, ref)` →
  `UpiPayment(uri, amountPaise, vpa, payeeName)`. Uses the existing till token
  (the endpoint is `sales.create`-gated). Returns null on no-VPA/failure — a QR
  is never a payment confirmation.
- `android/app/src/test/.../UpiQrPolicyTest.kt` (5 JVM tests).
- `.github/workflows/android-verify.yml`: added `feat/p5-auth-foundation` to the
  push triggers so the cloud build runs on this push.
- **CANNOT be verified locally** — the WSL checkout has no Kotlin/Gradle/Android
  SDK. The GitHub Actions `android` workflow must run `:app:testDebugUnitTest
  :app:assembleDebug :app:lintDebug` and pass; the APK comes from that run (or
  Codemagic `android-fast-verify` for a signed release). Do NOT claim the APK
  works until the cloud run passes and a device install is confirmed.
- **Not done:** full POS-layout redesign and a login screen / session-token
  storage for the admin-gated party/stock features (those need a bigger Android
  auth slice). This slice is the till-token-reachable UPI QR capability only.
- **Next action (RESUME HERE):** (1) owner runs the backend deploy above and
  reports the result; (2) check the GitHub Actions Android run for this push —
  if it passes, download the APK artifact and install on a device to verify UPI
  QR against the deployed Worker (needs `merchant_upi_vpa` set via
  `PUT /settings`); (3) then, if wanted, the larger Android login + POS-layout
  slice, and finally geofencing (Phase 7, last).

### Party groups — 2026-10-15 (SUPERSEDED AS CURRENT) — BETA BACKEND COMPLETE

**Beta Slice 7 delivered — party groups.** This completes the **backend** half
of the owner-approved beta. Branch: `feat/p5-auth-foundation`.

- Migration `0023_party_groups.sql` (additive, posts nothing): `party_groups`
  (company_id, unique name per company, label, description) + nullable
  `parties.group_id` FK + index. Does NOT touch draft `0006`.
- `worker/src/parties.js`: `validateParty` accepts `group_id` on a PATCH
  (positive int or null to clear); it is rejected at creation.
- `worker/src/index.js`: `GET/POST /party-groups` (`admin.all`); `group_id`
  added to `PARTY_COLUMNS`; `GET /parties?group_id=` filter; `updateParty`
  validates the group exists (404). `createParty`'s INSERT is unchanged — a
  group is assigned by PATCH, which avoids coupling the create path to the new
  column.
- Tests: 6 new party-group tests in `parties-http.test.js` (create+list,
  duplicate 409, assign-via-PATCH + filter, unknown group 404 + clear with null,
  group_id refused at creation, till denied). The parties index assertion was
  updated to include the new `idx_parties_company_group`. `0023` added to the
  parties/party-ledger/bulk-import test chains.
- **Verified:** `npm run test:unit` = **555/555 pass, 0 fail** (was 549; +6,
  zero regressions). `node --check` clean. No production migration/deploy.

**Beta BACKEND status — all server slices delivered on `feat/p5-auth-foundation`
(pushed):**
  1. Real server auth (0018) — login/session/roles.
  2. Party master (0019) + opening-balance posting.
  3. UPI QR payment-URI builder + merchant VPA settings.
  4. Party receipts/payments (debit-credit) + ledger (0020).
  5. Credit-sale → party invoice attribution + per-entry FIFO aging (0021).
  6. Stock add/remove adjustments (0022, ITC-reversal gate held).
  7. Bulk CSV import (parties + stock).
  8. Party groups (0023).

**Remaining beta = ANDROID + ops only (no more Worker feature slices):**
  - Faster POS layout (Android UI).
  - API connection (wire the Android client to the new auth/party/stock/UPI
    endpoints at the deployed Worker URL).
  - Beta APK (built in the cloud — Codemagic `android-fast-verify` or GitHub
    Actions; not locally).
  - Geofencing (Phase 7, DPDP opt-in) — LAST, separate consent/location review.
  - Production deploy of migrations `0018`–`0023` + Worker deploy — a separate
    owner-approved operation (nothing has been deployed).

- **Next action (RESUME HERE):** start the **Android POS-layout + API-connect**
  work, or request the production deploy of the backend. Re-confirm 555/555
  first. The WSL/local checkout has no Android toolchain, so Android build/test
  runs in the cloud (Codemagic/GitHub Actions) per AGENTS.md.

### Bulk CSV import (parties + stock) — 2026-10-15 (SUPERSEDED AS CURRENT)

**Beta Slice 6 delivered — dependency-free bulk CSV import, verified.** Branch:
`feat/p5-auth-foundation`.

- `worker/src/bulkimport.js` (new, pure, no DB): `parseCsv` (RFC4180-style —
  quoted fields with commas/newlines/escaped quotes, CRLF, header-keyed rows),
  `planPartyImport` (reuses `validateParty`), `planStockImport`. Each builder
  returns `{ valid, errors:[{line,error}] }` so a bad row is reported by line,
  not fatal.
- **CSV, not XLSX, on purpose:** a real `.xlsx` is a binary ZIP+XML format that
  needs a library (a new dependency requiring approval). CSV is the common bulk
  export and parses correctly with zero dependency; an XLSX→rows adapter can be
  added later without touching the planners or routes.
- `worker/src/index.js`: `POST /parties/import` (`admin.all`) and
  `POST /stock/import` (`inventory.write`). `readCsvBody` accepts a raw
  `text/csv` body or JSON `{ csv }`. Party import inserts each valid party and,
  when an opening balance is set, posts the balanced opening-balance voucher —
  per row, in its own batch — and reports validation failures and duplicate
  codes without aborting the file (all-bad → 400). Stock import adds a FIFO lot
  and posts **Dr Stock / Cr Stock Adjustment (3100)** for each valid existing
  good; unknown items and services are reported.
- Tests: `bulkimport.test.js` (9 pure — CSV edge cases, party/stock planning),
  `bulk-import-http.test.js` (8 — create+report, duplicate reported not fatal,
  JSON body, till denied, stock lots + trial net 0, service rejected, all-bad
  400, empty body 400). Registered in both scripts.
- **Verified:** `npm run test:unit` = **549/549 pass, 0 fail** (was 532; +17,
  zero regressions). `node --check` clean. `git diff --ignore-all-space` shows
  only the intended index.js lines. No production migration/deploy.
- **Next action (RESUME HERE):** remaining beta backend item is **party groups**
  (optional grouping for parties); after that the beta is **Android-side only** —
  faster POS layout, API connection, and the beta APK (built via Codemagic/
  GitHub Actions, not locally) — and finally **geofencing** (Phase 7, DPDP
  opt-in, LAST). Re-confirm the 549/549 baseline first. Production deploy of
  migrations 0018-0022 is a separate owner-approved step.

### Stock add/remove adjustments — 2026-10-15 (SUPERSEDED AS CURRENT)

**Beta Slice 5 delivered — stock add/remove adjustments, verified.** Branch:
`feat/p5-auth-foundation`.

- Migration `0022_stock_adjustments.sql` (additive, posts nothing by itself):
  `stock_adjustments` (company_id, product_id FK, direction in|out, qty>0,
  cost_paise, reason CHECK, txn_date, client_ref unique per company,
  voucher_ref). Does NOT touch draft `0006`.
- `worker/src/index.js`:
    - `POST /stock-adjustments` (`inventory.write`): **in** posts
      **Dr Stock(1200) / Cr Stock Adjustment(3100)** and adds a FIFO lot at
      `cost_paise`; **out** consumes FIFO lots via `planConsume` and posts
      **Dr Goods Written Off(5100) / Cr Stock(1200)** at the exact cost removed.
      Reasons: in = found/recount_up/production_in, out = recount_down/shrinkage.
      Idempotent on client_ref; one atomic D1 batch; insufficient stock → 409;
      a concurrent CHECK failure rolls back → 409.
    - `GET /stock-adjustments` (`inventory.read`): list + filter.
- **COMPLIANCE GATE (AGENTS.md 5.2, spec 3.6):** damage / theft / free_sample /
  expiry are **refused (409)** with a message that they are Section 17(5)(h)
  events needing the separate CA-reviewed ITC-reversal workflow. This slice only
  covers quantity corrections that do not themselves trigger an ITC reversal.
- **Open CA question:** whether a recount_down/shrinkage of input-taxed goods
  requires proportionate ITC reversal under 17(5)(h). Currently allowed and
  flagged; if a CA says it needs reversal, stock-out must be gated too.
- Tests: `stock-adjustments-http.test.js` (9 — in posts + sellable lot, out
  posts exact FIFO cost + reduces lot, trial balance net 0, ITC reasons refused,
  reason/direction mismatch 400, over-draw 409, idempotency, service refused,
  list/filter). Used a fresh `widget` good because the seeded `espresso` ships
  with 100 units in `stock_lots`.
- **Verified:** `npm run test:unit` = **532/532 pass, 0 fail** (was 523; +9,
  zero regressions). `node --check` clean. `git diff --ignore-all-space` shows
  only the intended index.js lines. Migration `0022` additive; no production
  migration/deploy/sale.
- **Next action (RESUME HERE):** next beta slice is **bulk party/stock import
  (XLS/CSV)**, then the Android side — faster POS layout, API connection, and
  the beta APK — and finally geofencing (Phase 7, DPDP opt-in LAST). Re-confirm
  the 532/532 baseline first. Backend beta items remaining: bulk import, party
  groups; Android items: POS layout, API connect, APK. Production deploy of
  migrations 0018-0022 is a separate owner-approved step.

### Party ledger — credit-sale invoices + per-entry FIFO aging — 2026-10-15 (SUPERSEDED AS CURRENT)

**Beta Slice 4b delivered — resolved the party-ledger limitation.** Branch:
`feat/p5-auth-foundation`. Credit sales are now attributed to a customer and
appear in their ledger; aging ages real document dates.

- Migration `0021_party_invoices.sql` (additive, posts nothing, no sale journal
  change): `party_invoices` (company_id, party_id FK, `sale_ref`, amount_paise,
  invoice_date) + unique `(company_id, sale_ref)` + date index. Deliberately NO
  `sales.party_id` column — attribution is by `sale_ref`, which avoids coupling
  every existing sale test to the party module. Does NOT touch draft `0006`.
- `worker/src/index.js` `recordSale`: accepts an optional `party_id`. When
  present it must be an active **customer** (404/409 otherwise), and when the
  sale is on **credit** (so it raised Sundry Debtors) a `party_invoices` row is
  written in the SAME batch as the sale. A paid (cash/bank) sale creates no
  receivable, so no attribution. **No journal amount or account changed** — the
  credit sale already posted Dr Debtors; this only attributes it.
- `worker/src/index.js` `partyLedger` rewritten: merges opening balance +
  credit-sale invoices (debits that raise a customer's outstanding) + receipts/
  payments (reduce it) into one chronological statement with a signed running
  balance, and does **per-entry FIFO aging** — reductions are applied
  oldest-first against the outstanding debits, and whatever remains of each
  debit is aged by its OWN date into 0_30/31_60/61_90/90_plus. This replaces the
  earlier single-bucket model.
- Tests: `party-ledger-http.test.js` +5 (invoice shows in ledger = the sale's
  recorded total; a cash sale with a party creates no receivable; a sale to a
  supplier party is 409; a receipt settles the oldest invoice first and aging
  reflects each date; an unpaid old invoice ages into 90_plus). 15/15 in-file.
- **Verified:** `npm run test:unit` = **523/523 pass, 0 fail** (was 518; +5,
  zero regressions — the recordSale change broke nothing because there is no new
  `sales` column). `node --check` clean. `git diff --ignore-all-space` shows
  only intended lines (index +137/-29, test +93). Migration `0021` additive; no
  production migration/deploy/sale.
- **Remaining (documented) follow-up:** supplier **bills** (a credit purchase
  attributed to a supplier, the mirror of a customer invoice) are NOT yet in the
  ledger — purchases lack a clean idempotency key, so doing them correctly is a
  separate bounded slice. The party ledger currently covers: opening balance,
  credit-sale invoices (customers), and manual receipts/payments.
- **Next action (RESUME HERE):** the next beta slice is **stock add/remove
  flows** (inventory in/out beyond the opening-stock path). Optional earlier:
  the supplier-bill mirror of this slice. Re-confirm the 523/523 baseline first.

### Party ledger / debit-credit — 2026-10-15 (SUPERSEDED AS CURRENT)

**Beta Slice 4 delivered — party receipts & payments (debit/credit) + party
ledger/statement, verified.** Branch: `feat/p5-auth-foundation`. Owner chose
Option B (schema + posting) and confirmed the four journals.

- Migration `0020_party_transactions.sql` (additive, posts nothing by itself):
  `party_transactions` — company-scoped, `party_id` FK to parties, `kind`
  receipt|payment, `mode` cash|bank|upi|card, `amount_paise`>0, `txn_date`,
  `client_ref` (unique per company, idempotency), `voucher_ref`, actor/
  business-date. Does NOT touch draft `0006`.
- `worker/src/ledger.js`: `partyReceiptPaymentVoucherLines({ kind, mode,
  amountPaise })`. Confirmed journals:
    - customer receipt, cash:        Dr 1000 Cash / Cr 1100 Debtors
    - customer receipt, bank/upi/card:Dr 1010 Bank / Cr 1100 Debtors
    - supplier payment, cash:        Dr 2000 Creditors / Cr 1000 Cash
    - supplier payment, bank/upi/card:Dr 2000 Creditors / Cr 1010 Bank
  Mode restricted to a real money-movement set (`credit`/`cheque` refused —
  a receipt/payment is cash moving, not another receivable/payable). Rejects
  non-positive/float amount and unknown kind via UnbalancedVoucher.
- `worker/src/index.js` (all `admin.all`):
    - `POST /parties/:id/receipts`, `POST /parties/:id/payments` — shared
      `recordPartyTransaction`: validates client_ref/amount/txn_date/narration;
      idempotent on client_ref (same party+kind+amount → 200 duplicate, else
      409); party must exist + be active; a receipt requires a customer and a
      payment a supplier (else 409); posts the voucher
      (type party_receipt/party_payment, ref=client_ref) in ONE atomic D1 batch
      with the party_transactions row.
    - `GET /parties/:id/ledger` — pure read: opening balance + every receipt/
      payment in date order, a running `balance_paise` in the party's natural
      direction (customer owes us = positive; supplier owed by us = positive);
      each receipt/payment reduces the outstanding; aging buckets
      0_30/31_60/61_90/90_plus on the net outstanding; `as_of` query (default
      today). Posts nothing.
- Tests (tests-first): +5 ledger builder tests in `ledger.test.js` (now 25);
  `party-ledger-http.test.js` (10 — exact Cash/Debtors & Creditors/Bank
  journals + trial balance net 0, idempotent duplicate + changed-ref 409,
  receipt-vs-supplier / payment-vs-customer 409, credit-mode 400, running
  balance over opening + receipts, 90_plus aging, supplier ledger, till denied,
  inactive-party 409). Registered in BOTH `test` and `test:unit`.
- **Verified:** `npm run test:unit` = **518/518 pass, 0 fail** (was 503; +15,
  zero regressions). `node --check` clean on `index.js`, `ledger.js`.
  `git diff --ignore-all-space` shows only intended lines (index +201, ledger
  +36); no existing posting/tax/numbering logic changed. Migration `0020`
  additive; no production migration/deploy/sale.
- **Known limitation (honest):** aging is a simplified single-bucket model — it
  ages the whole net outstanding from the opening/earliest date to `as_of`, not
  per-invoice FIFO aging, because sales/purchases are not yet party-linked.
  Linking documents to parties (so true invoice-level aging and auto-settlement
  work) is a later slice.
- **Next action (RESUME HERE):** The next beta slice is **stock add/remove
  flows** (inventory in/out beyond the current opening-stock path), then bulk
  XLS import, geofencing (Phase 7, DPDP opt-in LAST), then Android/POS-layout +
  API-connect + APK. Re-confirm the 518/518 baseline first. Applying `0019`/
  `0020` to production is a separate owner-approved step.

### Sales / UPI QR collection — 2026-10-14 (SUPERSEDED AS CURRENT)

**Beta Slice 3 delivered — merchant UPI VPA settings + UPI payment-URI builder,
verified.** Branch: `feat/p5-auth-foundation`. Non-posting: this builds the
standard BHIM/UPI deep link for a counter QR; it creates and settles NO sale.

- `worker/src/upi.js` (new, pure, no DB, no posting): `buildUpiUri({ vpa,
  payeeName, amountPaise, note, txnRef })` → canonical
  `upi://pay?pa=&pn=&am=&cu=INR&tn=&tr=`. The `am` field is EXACT rupees.paise
  assembled from integer paise (no float divide). All params URL-encoded so a
  name/note with spaces/`&`/`#` cannot corrupt the URI. `validateUpiVpa`
  shape-checks `name@handle` (address ≥2, handle ≥2) and lower-cases.
- `worker/src/index.js`: `merchant_upi_vpa` + `merchant_upi_name` added to
  `WRITABLE_SETTINGS`; `putSettings` shape-validates the VPA (rejects malformed
  → 400) and `settingValue` stores it lower-cased (mirrors `state_code`);
  `GET /shop` surfaces both; new route `GET /upi/payment-uri?amount_paise=&note=&ref=`
  gated `sales.create` (so a till/sales session at the counter can call it).
  Handler reads the amount, loads the merchant VPA/name (payee falls back
  legal_name → "Merchant"), returns `{ uri, amount_paise, vpa, payee_name }`
  plus an explicit note that a QR is NOT a payment confirmation; 409 when no VPA
  is configured, 400 on a non-positive/non-integer amount.
- Tests (tests-first): `upi.test.js` (9 pure — canonical URI, exact amount
  formatting incl. 0.01 and large, note/ref encoding, zero/negative/float/
  non-integer rejection, VPA validation/normalisation) and `upi-http.test.js`
  (7 — settings round-trip + lower-case in `/shop`, malformed VPA 400,
  exact-URI build, payee fallback, no-VPA 409, bad-amount 400, till token may
  generate a URI but creates no sale/voucher). Registered in BOTH `test` and
  `test:unit`.
- **Verified:** `npm run test:unit` = **503/503 pass, 0 fail** (was 487; +16,
  zero regressions). `node --check` clean on `index.js`, `upi.js`.
  `git diff --ignore-all-space` shows only the intended ~73 index.js lines; no
  posting/tax/numbering/ledger logic changed. Nothing posts.
- **Next action (RESUME HERE):** The next beta slice is **party ledger /
  debit-credit** — a running per-party ledger over the posted vouchers (reads
  the party master from Slice 2; the opening-balance voucher already feeds it),
  with aging buckets. Confirm with the owner whether any new posting (e.g.
  receipts/payments against a party) is in scope before writing posting code;
  a pure read/report over existing vouchers posts nothing. Re-confirm the
  503/503 baseline first. Later: stock add/remove, bulk XLS import, geofencing
  (Phase 7, DPDP opt-in LAST), Android/POS-layout + API-connect + APK.

### Phase 6 party master — 2026-10-14 (SUPERSEDED AS CURRENT)

**Beta Slice 2 delivered — party master with opening-balance ledger posting,
verified.** Branch: `feat/p5-auth-foundation` (continuing the beta track). The
owner has standing approval for the multi-phase beta (see the Slice-1 owner
decision below) and confirmed the opening-balance journal before posting code
was written.

- Migration `0019_parties.sql` (additive, posts NOTHING by itself): `parties`
  table — per-company unique `code`, `party_type` CHECK customer|supplier,
  `gstin`, contact/address, `credit_limit_paise`/`credit_days`, and an opening
  balance held as a NON-NEGATIVE `opening_balance_paise` + `opening_balance_dir`
  CHECK dr|cr|none + `opening_balance_as_on` date (never a signed float). A
  table-level CHECK enforces none⇔zero and dr/cr⇔positive. Indexes
  `idx_parties_company_code` (unique) and `idx_parties_company_type`. Seeds one
  new equity account `3200 Opening Balance Equity`. Does NOT touch the forbidden
  draft `0006`.
- `worker/src/parties.js` (new, pure, no DB, no posting): `validateParty`
  (partial-aware). Opening-balance fields are creation-only — a PATCH that
  mentions any of them is rejected, because the balance is a posted, immutable
  ledger entry. GSTIN is shape-checked only (no checksum/registry call).
- `worker/src/ledger.js`: added `ACC.OPENING_BALANCE_EQUITY = '3200'` and the
  pure `partyOpeningBalanceVoucherLines({ partyType, dir, amountPaise })`
  builder. Posts to the control accounts against the equity suspense, direction
  explicit so a sign error cannot flip a receivable into a payable:
    - customer dr (owes us):        Dr 1100 Debtors   / Cr 3200 Opening Bal Equity
    - customer cr (advance/we owe): Dr 3200           / Cr 1100 Debtors
    - supplier cr (we owe):         Dr 3200           / Cr 2000 Creditors
    - supplier dr (advance paid):   Dr 2000 Creditors / Cr 3200
  Every entry is `buildVoucher`-balanced; the builder rejects non-positive/float
  amounts, unknown direction and unknown party type.
- `worker/src/index.js`: routes `GET /parties`, `GET /parties/:id`,
  `POST /parties`, `PATCH /parties/:id`, ALL gated `admin.all`. Party master is
  back-office data; the legacy till token carries `inventory.read` (to read the
  catalog), so gating at `admin.all` keeps the public till OUT of party data
  (GSTINs, credit terms, balances). A later slice can add a dedicated
  `parties.read` for sales-role sessions when the party-ledger UI needs it.
  `POST /parties` writes the party row and, when a dr/cr opening balance is set,
  the balanced opening-balance voucher in ONE atomic `env.DB.batch` via
  `voucherStatements` (ref `OB-<code>`, date = the as-on date). Idempotent: a
  duplicate code collides on the UNIQUE index → 409 and posts no second voucher.
  PATCH refuses opening-balance edits (immutability).
- Tests (tests-first): `parties.test.js` (16 pure validation),
  `parties-http.test.js` (13 — create with/without balance, exact Dr/Cr for
  customer & supplier, trial balance net 0, idempotent-duplicate→409-one-voucher,
  invalid-balance writes nothing, till-token denied, PATCH immutability,
  per-company isolation, 0019 schema + indexes + 3200 account, zero-posting
  invariant, DB CHECK). Registered in BOTH `test` and `test:unit`. 6 new ledger
  builder tests added to `ledger.test.js`.
- **Verified:** `npm run test:unit` = **487/487 pass, 0 fail** (was 452
  baseline; +35, zero regressions). `node --check` clean on `index.js`,
  `ledger.js`, `parties.js`. `git diff --ignore-all-space` shows only the ~45
  intended ledger lines and ~197 index.js lines (the raw diff is inflated by
  repo CRLF/LF churn; no posting/tax/numbering logic changed). Migration `0019`
  additive; no production migration, deployment or sale performed.
- **Next action (RESUME HERE):** The next beta slice in the owner's order is
  **sales enhancements + UPI QR**, then **party ledger / debit-credit** (which
  reads the party master built here), then stock add/remove, bulk XLS import,
  geofencing (Phase 7, DPDP opt-in LAST), then Android/POS-layout + API-connect
  + APK. Re-confirm the 487/487 baseline first. A later slice may add a
  `parties.read` permission so sales-role sessions can view parties without
  `admin.all`. Applying `0019` to production is a separate owner-approved step.

### Phase 5 login/session foundation — 2026-10-14 (SUPERSEDED AS CURRENT)

**Owner decision on record:** the owner explicitly approved an out-of-phase jump
from Phase 3 to build a multi-phase **beta**, "starting with the Phase 5
login/session foundation. Build real server-side auth, not the old drafts." This
overrides the prior BLOCKED gate for this specific, owner-approved beta track.
The beta scope the owner stated: registration/login, sales (cash/credit/bank,
UPI QR), party management (debit/credit) + groups, stock add/remove, geofencing
(set shop), bulk party/stock via XLS, a faster POS layout, API connection, and a
beta APK. This is being built in **approved bounded slices**, foundation first.

**Slice 1 delivered — real server-side auth (Phase 5), verified.**
**Branch:** `feat/p5-auth-foundation` (new, off `feat/p3-over-time-billing`).

- Migration `0018_auth_users_sessions.sql` (additive, posts nothing): `auth_users`
  (per-company unique username, PBKDF2 password hash, role CHECK, failed-attempt
  lockout columns, actor/created seams) and `auth_sessions` (SHA-256 token hash
  PK, user FK, expiry, revoke). It does NOT touch or activate the forbidden draft
  migration `0006`, which stays dead.
- `worker/src/userauth.js` (new, separate from the deferred draft `auth.js`):
  PBKDF2-SHA-256 (210k iters) hash/verify, session token gen + SHA-256 hashing,
  role→permission map (owner/admin→admin.all; sales/inventory/accountant/auditor
  scoped), `createUser` (first user of a company forced to `owner`),
  `authenticateLogin` (active/lockout checks, lock after 5 failures, no username
  enumeration), `createSession`, `resolveSession`, `revokeSession`.
- `worker/src/index.js`: session tokens resolved only AFTER legacy tokens miss
  (so the legacy no-DB invariant holds — `auth-legacy.test.js` 15/15 unchanged).
  New routes: public `POST /auth/register` (bootstrap first owner; otherwise
  requires an owner/admin session) and `POST /auth/login`; session-gated
  `POST /auth/logout` and `GET /auth/me`. Legacy till/admin tokens keep working.
- Tests: `userauth.test.js` (11), `auth-migration.test.js` (4),
  `auth-session-http.test.js` (14) — bootstrap owner, open-registration lockout,
  login→token→protected route, role scoping, logout revocation, 5-strike lockout,
  no-enumeration, cross-company isolation, no password/hash leakage, malformed
  tokens, validation. Registered in both `test` and `test:unit`.
- **Verified:** `npm run test:unit` = **452/452 pass, 0 fail** (was 423 baseline;
  +29, zero regressions; log `.cloud-verification/p5-test-run2.log`). `node --check`
  clean on `index.js` and `userauth.js`. One recorded test updated honestly:
  `api-recovery.test.js` asserted `/auth/login` returns 404 ("draft not
  activated"); it now reflects the approved reality that login/register/me are
  real routes while `/users`, `/api-keys`, `/audit-log` remain inactive drafts
  (404, DB-free). No test was weakened to pass.
- **Not built yet (later approved beta slices):** MFA, API keys, the party
  module, stock UI, geofencing (Phase 7, DPDP opt-in), UPI QR, bulk XLS import,
  the POS layout rework, Android app changes, API deployment, and the APK build.
- **Known cosmetic note:** the `index.js` diff is large due to repo-wide CRLF/LF
  churn (the file is uniformly CRLF now); `git diff --ignore-all-space` shows only
  the ~126 intended new lines. No posting/tax/numbering/ledger logic changed.
- **Next action (RESUME HERE — do this when the owner says "resume"):**
  The owner has standing approval for the multi-phase **beta** (see the owner
  decision at the top of this card). Branch `feat/p5-auth-foundation` is pushed
  to `origin` (`github.com/saikatx21/hisab`) and in sync; Slice 1 is complete.
  **On resume, start the NEXT beta slice: the party master (Phase 6).** Do not
  re-ask whether the beta is approved — it is. Follow the normal loop:
    1. `cd worker && npm install` (Codespaces), then `npm run test:unit`
       to re-confirm the **452/452** baseline before changing anything.
    2. Write a short plan for the party master (schema `0019_parties.sql`:
       parties with per-company id, type customer/supplier, GSTIN, address,
       credit terms, opening balance Dr/Cr with as-on date; server routes
       GET/POST/PATCH `/parties`; opening-balance journal via the ledger
       service — Dr Debtors / Cr Opening Balance Equity for a customer, mirror
       for a supplier). Confirm the opening-balance posting with the owner
       before writing posting code (it touches the ledger).
    3. Tests first (migration-chain + HTTP), implement, verify full suite,
       self-review, commit on this branch, update this card.
  Later beta slices in order: sales enhancements + UPI QR, party ledger/
  debit-credit, stock add/remove flows, bulk XLS import, geofencing (Phase 7,
  DPDP opt-in LAST), then the Android/POS-layout + API-connect + APK slices.
  No production migration, deployment, or sale has been performed. Applying
  `0018` to production and building the beta APK are separate owner-approved
  steps, not part of a code slice.


### Phase 3 service-foundation checkpoint — 2026-10-13 (CURRENT)

**Active phase:** Phase 3 service module — Slices A–D.1 delivered, billing
**Steps 1, 2, 3, 4 and bounded Step 5 are delivered and verified**. Step 5 is
limited to an approved `TM_HOURLY` / `OVER_TIME_RIGHT_TO_INVOICE` project.
**Branch:** `feat/p3-over-time-billing`.
**Next action:** review the Step 5 diff and decide whether to commit/push it.
Step 6 (deferred/AMC), generic input/output progress, advance adjustment and
service GSTR-1 reporting remain separate. Live posting still requires the owner to set
  `accounting_framework` + `accounting_framework_confirmed=1` from real entity
  facts and approve engagement types with real management + CA names; the server
  never fabricates either.

### BLOCKED — beta party/geofencing/login task vs phase discipline — 2026-10-14

An orchestrated ("Lancelot") session requested resuming a **beta** thread:
party-linked foreground geofencing with cached areas, and a login/session
foundation required before geofence access. Investigation result:

- **No party, geofencing, or login/session code exists** in `worker/src/` or
  `android/`. `grep` for `geofenc|session|login|party|jwt|password` matched only
  `worker/src/auth.js` (the deferred draft, whose own header states "Password,
  JWT, MFA, RBAC and audit helpers remain deferred draft functionality"; active
  middleware accepts only the two legacy till/admin tokens) and
  `client-update.js`. No files named party/geofence/login/session anywhere.
- **Phase mapping (AGENTS.md §3 + spec):** Party master = spec §9 → **Phase 6**.
  Login/session/RBAC → **Phase 5**. Geofencing/location tracking → **Phase 7**
  (DPDP opt-in, sales-rep role only). The project is mid-**Phase 3**.
- The authoritative resume card, `HANDOFF.md`, and the synced `prompt.txt` all
  **explicitly forbid** starting Phase 5 RBAC and Phase 6 party/WhatsApp work
  without a separate approved bounded plan.

**Decision required (not auto-resolvable):** AGENTS.md §3, §13 and §15 Rule 11
require stopping and asking before building outside the current phase. An "auto
mode approved" orchestrator flag does not override the project's own phase gates
or the propose-and-confirm rule for identity/location features. No code was
written for the beta thread. The honest resume point is this decision gate.

**Where the previous AI model stopped:** end of **Phase 3, Step 5** (bounded
`TM_HOURLY` over-time accrual + milestone invoice), commit `ad1593d` on
`feat/p3-over-time-billing`, pushed and matching `origin`, working tree clean,
Worker suite 423/423. The resume card's prior "Next action" (review/commit/push
Step 5) is already satisfied.

#### Step 5 — hourly over-time accrual + milestone invoice — 2026-10-13

- Migration `0017_service_over_time.sql` is additive. It binds projects to an
  engagement type, stores immutable accrual/timesheet evidence, records
  contract-asset allocations and deferred-revenue releases, and adds database
  limits for over-allocation. It creates no vouchers.
- Admin-only `POST /service-revenue/accrual` uses the frozen per-timesheet
  `rate_paise` and shared integer `divRound(minutes × rate_paise, 60)`. It posts
  **Dr Unbilled Revenue (1110) / Cr Service Income (4100)**, or releases
  **Deferred Revenue (2020)** first when an invoice was posted ahead of earning.
- Admin-only `POST /service-milestone-invoices` applies available earned asset
  oldest-first, sends billed-above-earned taxable value to Deferred Revenue, and
  posts **Dr Debtors / Cr Unbilled Revenue / Cr Deferred Revenue / Cr Output GST
  / ± Round Off**. It never credits Service Income. Advance adjustment is
  rejected and GSTR-1 service reporting is deferred.
- Focused Step 5 tests: **22/22 passed**. Full Worker unit suite: **423/423
  passed**. `node --check` and targeted migration-chain fixtures passed.
- No production migration, deployment, database change, sale, commit or push was
  performed.

**Step 5 open compliance/product questions:** the invoice route now requires a
CA-reviewed, date-effective `service_gst_rate_history` row for the SAC on the
invoice date; production onboarding must seed and maintain those rows. The route
only applies accruals whose period-end work is not after the invoice date and
rejects an invoice that would bypass an existing later accrual; a CA should
confirm the closed-period/backdated correction policy.
Milestone references are required for audit but partial/repeated milestone
semantics are not yet enabled as a separate contract policy.

#### Step 2 — point-in-time WIP at cost — 2026-10-13

- Migration `0016_service_wip.sql` (additive): `service_wip_entries`,
  one-time `service_wip_timesheets` allocation guards, and release records.
  The migration creates no vouchers.
- `ledger.js`: `serviceWipAccrualVoucherLines` posts **Dr WIP Services / Cr
  Cost of Services**; `serviceWipReleaseVoucherLines` reverses the exact cost.
- `index.js`: admin-only `POST /service-wip/accrual` requires a confirmed
  framework, an APPROVED `POINT_IN_TIME` engagement, a company-scoped project,
  unbilled billable timesheets, an explicit CTC-based hourly costing rate and a
  documented explicit overhead amount when overhead is present. It never uses a
  billing rate to value WIP. `POST /service-wip/:ref/release` requires a posted
  service invoice, releases the exact WIP balance atomically, and marks the
  allocated timesheets billed.
- Tests: `service-wip-ledger.test.js` and `service-wip-http.test.js` — **10/10
  focused tests passed**. Full Worker suite is **401/401 passed** (was 391;
  +10, zero regressions); `node --check` and targeted diff checks passed.
- Migration `0006` remains untouched; no production migration, deployment or
  production sale was run.

#### Step 3 — service advance receipt (GST on receipt) — 2026-10-13

- Migration `0014_service_receipts.sql` (additive): `service_receipts`
  (`is_advance`, `receipt_mode` cash|bank, `advance_tax_basis`
  INCLUSIVE/EXCLUSIVE, taxable/GST split, `place_of_supply`, idempotency
  `client_ref`) + a receipt-voucher series (`RV`). No posting in the migration.
- `ledger.js`: `advanceReceiptVoucherLines` — **Dr Cash/Bank / Cr Advance from
  Customer / Cr Output CGST/SGST/IGST**, `buildVoucher`-balanced, rejects any
  mode other than cash/bank (an advance is real money in, not a credit).
- `index.js`: `POST /service-receipts` (`sales.create`). GST is payable on
  receipt (CA Q3): `advanceTaxSplit` (INCLUSIVE back-calc / EXCLUSIVE add-on) +
  `splitByPlace`; `RV` FY numbering; idempotent on `client_ref`; one D1 batch.
  **GATE:** `accounting_framework_confirmed = '1'`. (Advances need no APPROVED
  engagement because no revenue is recognised — Service Income does not move.)
- Tests: `advance-receipt-ledger.test.js` (5), `service-receipt-http.test.js`
  (8) — GST-on-receipt-not-revenue, inclusive re-sum, inter-state IGST, cash
  mode, EXCLUSIVE basis, idempotent, `RV` numbering, trial balance net 0, gate.
- **Verified:** `npm run test:unit` = **379/379** (was 366; +13, zero
  regressions). `node --check` clean. Full chain `0001-0014` applied. Migration
  `0006` untouched; no production/deploy/sale.

#### Step 4 — TDS-adjusted receipt + reviewed 26AS reconciliation — 2026-10-13

- Migration `0015_tds_receipts_26as.sql` (additive): extends
  `service_receipts` with invoice settlement/TDS snapshots and idempotency
  fingerprint; adds `tds_receipt_allocations` with date-effective section,
  payment-code and certificate snapshots; and append-only 26AS reconciliation
  event/header lines. Existing advance rows remain valid and are marked with
  their gross received amount.
- `ledger.js`: `tdsReceiptVoucherLines` posts the CA-confirmed direct treatment:
  **Dr Bank + Dr TDS Receivable / Cr Sundry Debtors**. It rejects inconsistent
  integer-paise totals and emits no GST or Service Income lines.
- `index.js`: `POST /service-receipts` now accepts explicit
  `is_advance: false` against a posted service invoice. It requires bank mode,
  framework confirmation, date-effective confirmed TDS configuration, exact
  allocation totals, invoice outstanding limits and stable idempotency. It
  records actual client-declared TDS without recomputing statutory deductions.
  Admin-only `POST /service-receipts/:ref/26as-reconcile` records reviewed
  partial/exact matches without editing the original receipt or voucher.
- Tests: `tds-receipt-ledger.test.js` and
  `service-tds-receipt-http.test.js`; existing advance receipt tests now apply
  migration `0015`. Worker suite is **391/391 passed** (was 379; +12, zero
  regressions); focused Step 4 tests are **12/12**; `node --check` is clean.
- Accounting choice is explicit: the canonical CA answer's direct
  `TDS Receivable` treatment is implemented. The existing `TDS Mismatch /
  Recoverable` account remains available for future reviewed correction flows;
  exact 26AS matching is recorded as an audit event with no second voucher.
- Migration `0006` remains untouched; no production migration, deployment or
  production sale was run.

#### Step 1 — point-in-time service invoice posting — 2026-10-13

- Migration `0013_service_invoices.sql` (additive): `service_invoices` +
  `service_invoice_lines` (per-line SAC + GST split, `engagement_type_code`,
  `place_of_supply`, idempotency `client_ref`, actor/business-date) and a
  `service_invoice_series` (`SV`). No standalone posting in the migration.
- `index.js`:
  - `WRITABLE_SETTINGS` extended so the owner can set `accounting_framework`,
    `accounting_framework_confirmed`, the entity facts, and `service_invoice_series`
    via `PUT /settings` — the server never defaults the confirmation true.
  - `GET /service-engagement-types`; `POST /service-engagement-types/:code/approve`
    (admin-only) which **requires both** `approved_by_management` and
    `approved_by_ca` (owner-supplied) and flips status to `APPROVED`.
  - `POST /service-invoices` (`sales.create`): posts the point-in-time entry
    **Dr Sundry Debtors / Cr Service Income / Cr Output GST / ± Round Off** by
    reusing the already-tested `saleVoucherLines` (service-only, credit). GST is
    per line via `splitByPlace`; FY-scoped `SV` numbering; idempotent on
    `client_ref`; one D1 batch.
  - **DOUBLE GATE (refuses 409):** unless `accounting_framework_confirmed = '1'`
    AND the engagement type is `APPROVED` AND its `recognition_method` is
    `POINT_IN_TIME`.
- Tests: `test/service-invoice-http.test.js` (8) — framework-unconfirmed refusal,
  not-APPROVED refusal, approval needs both signatures, non-POINT_IN_TIME refusal,
  correct intra-state entry (Dr Debtors 1,18,000 / Cr Service Income 1,00,000 /
  Cr CGST 9,000 / Cr SGST 9,000), inter-state IGST 18,000, trial balance net 0,
  idempotent retry, till-token approval denied.
- **Verified:** `npm run test:unit` = **366/366** (was 358; +8, zero
  regressions). `node --check` clean. Full chain `0001-0013` applies; a
  standalone run showed 409 while unconfirmed, then 201 `SV/26-27/0001` once
  framework-confirmed + engagement approved. Migration `0006` untouched; no
  production/deploy/sale.

#### Slice D.1 — service billing GATING + TDS refinement (CA final answers) — 2026-10-13

- Canonicalised the superseding CA opinion into `docs/answer.md` (removed the
  duplicate `answer1.md` and `answer (1).md`; fixed a stray leading char).
- Migration `0012_service_billing_gating.sql` (additive, no posting):
  - `tds_section_master` gains `payment_code`; seeded 194C→`1023`/`1024`,
    194H→`1006`, 194-O→`1035` (**0.1%**), 194J(a)→`1026`, 194J(b)→`1027`; all
    `verify` flags **cleared** (CA confirmed).
  - entity-fact settings (`entity_listed`, `entity_net_worth_paise`,
    `entity_in_ind_as_group`, `entity_ind_as_voluntary`,
    `accounting_framework_basis`) — blank until onboarding.
  - `service_engagement_type` table: `recognition_method`, `measure_of_progress`,
    `tax_method` (`POC`/`PROJECT_COMPLETION_LE_90D`/`STRAIGHT_LINE`),
    `contract_duration_days`, `advance_tax_basis` (default `INCLUSIVE`),
    `tds_section_code`, `status` (`PROPOSED`/`APPROVED`) + sign-off columns, and a
    **DB CHECK that APPROVED requires both management and CA signatures**. Seeded
    the CA's 7-row PROPOSED classification; **nothing APPROVED**.
- `worker/src/services.js`: `engagementPostingAllowed(status)` (true only for
  `APPROVED`) and `advanceTaxSplit(amountPaise, rateBps, basis)` (tax-inclusive
  back-calc via `divRound`, remainder to tax so parts re-sum exactly).
- Tests: `service-billing-gating.test.js` (7), `service-billing-gating-migration.test.js`
  (7); registered. **Verified:** `npm run test:unit` = **358/358** (was 344; +14,
  zero regressions); `node --check` clean; full chain `0001-0012` on disposable
  sqlite: 6 TDS codes correct, 194-O 10 bps, 0 `verify`, 7 engagement types / **0
  APPROVED**, DB refuses APPROVED without signatures, **0 vouchers (trial balance
  unaffected)**. Migration `0006` untouched; no production/deploy/sale/posting.

#### Slice D — service posting FOUNDATION from CA answers — 2026-10-13

- Source: `docs/answer.md` (CA opinion on `docs/phase3-ca-brief.md`). This slice
  loads the answer's structural consequences **without posting anything**.
- Migration `0011_service_posting_foundation.sql` (additive): 8 new accounts
  (`1110` Unbilled Revenue, `1210` WIP Services, `1330` TDS Receivable, `1340`
  TDS Mismatch, `2010` Advance from Customer, `2020` Deferred Revenue, `2030`
  Refund Liability, `5110` Cost of Services); `accounting_framework` (default
  `as`) + `accounting_framework_confirmed` (`0`) settings; three date-effective
  TDS tables — `tds_section_master` (6 seeded rows, rates in basis points,
  thresholds in paise, 4 rows carrying the CA's `[verify]` flag),
  `service_tds_map`, `client_tds_override`.
- `worker/src/ledger.js`: `ACC` map extended with the 8 codes (reference by
  name, not literal). `worker/src/services.js`: `resolveTds()` pure helper —
  date-effective, payee-type aware, with s.197 certificate override.
- Tests: `test/tds.test.js` (9) and `test/service-posting-foundation.test.js`
  (7, applies the full chain and asserts accounts/config seeded, framework
  default, `verify` flags, and **0 vouchers / 0 voucher lines**). Registered in
  `test`/`test:unit`; `0011` added to the `projects-http` chain.
- **Verified:** `npm run test:unit` = **344/344** (was 328; +16, zero
  regressions). `node --check` clean. Full chain `0001-0005,0007-0011` applied
  to disposable sqlite: 8/8 accounts, 6 TDS rows (4 `verify`), framework `as`,
  **trial balance unaffected (0 vouchers/0 lines)**, and `0011` idempotent on
  re-apply. Migration `0006` untouched; no production/deploy/sale/posting.
- **Not built (still gated):** any revenue/WIP/advance-GST/deferred-revenue/
  TDS-receipt posting. Those need the residual CA sign-offs above and a separate
  approved slice.

**Next action (requires owner approval before coding):** a separately bounded
**service billing / WIP / posting** slice. Do not write any posting code until
the Ind AS 115 / TDS CA questions in
`docs/phase3-service-foundation-scope.md` Section 5 are resolved.

#### Slice C — Android service workspace (read-only, no posting) — 2026-10-13

- `ServiceWorkspacePolicy.kt` (pure, `com.example.pos.ui.shell`): `ServiceAccess`
  (`CAPABILITY`/`SECURE_SIGN_IN`/`CONFIGURE`), `ServiceWorkspaceRow`, and
  `serviceRowAccess(row, signedIn, apiConfigured)` — cached services are always a
  browsable capability; rate cards / projects / timesheets are admin master data
  that stay `SECURE_SIGN_IN` for a configured till and `CONFIGURE` for an
  unconfigured one, and only become a capability once a server sign-in exists.
  Mirrors the accepted Books access boundary.
- `ServiceWorkspacePolicyTest.kt` (6 JVM tests) covering every state, including
  that the till token never unlocks management by itself.
- `ServicesFragment.kt` presents the boundary via the policy using the shared
  `Sections` builders; reached from a new **Services** row in `MoreFragment`,
  pushed by `ShellActivity.openServices()` with a back stack (back pops the
  detail before the HOME redirect). Read/presentation only — no create/edit/post
  control. `strings_services.xml` added; manual check item 13 added.
- Android build/test/lint cannot run in WSL (no local Kotlin/Gradle toolchain),
  so Slice C's `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` runs in
  the cloud. `feat/p3-service-foundation` was added to the Android workflow push
  triggers; the push triggered run `38299391819`, which **passed** all three
  tasks and uploaded artifact `hisab-ui-debug-38`. On-device acceptance of
  manual check item 13 still requires a real device and is not claimed.
- Static checks done locally: test imports resolve exactly to the policy's
  declarations; every referenced `R.string.services_*`/`more_section_services` is
  defined; same-package symbol references need no imports.

#### Slice B — projects + timesheets (capture only, no posting) — 2026-10-13

- Migration `0010_projects_timesheets.sql` (additive): `projects` table
  (`company_id`, unique-per-company `code`, `name`, nullable `client_ref`,
  nullable `budget_paise` integer `>= 0`, `start_date`/`end_date`, `status`
  CHECK `active|on_hold|completed|cancelled`, `cost_center` seam, `actor_id`,
  `business_date`, and a `end_date >= start_date` window CHECK) with a unique
  `(company_id, code)` index and a `(company_id, status)` index; `timesheets`
  table (`project_id` FK, nullable `service_item_id` FK, `actor_id`,
  `work_date`, `minutes` integer CHECK `> 0`, `billable` flag, nullable
  `rate_paise` snapshot, `narration`, `billed` flag default 0) with project and
  unbilled-time indexes. No posting, no new chart-of-accounts codes.
- `worker/src/projects.js` (pure, no DB, no posting): `validateProject`
  (partial-aware; reuses `isIsoDate` from `services.js`; rejects float/negative
  budget, reversed date window, unknown status, bad code) and
  `validateTimesheet` (integer-minute capture, nullable rate snapshot, rejects a
  positive rate on a non-billable entry).
- Routes in `index.js` (admin/inventory-permission, capture + read only):
  `GET|POST /projects`, `PATCH /projects/:id`, `GET|POST /timesheets`. No
  `buildVoucher`/`voucherStatements` path is touched.
- Tests: `test/projects.test.js` (16) and `test/projects-http.test.js` (14,
  in-memory sqlite harness, migrations include `0010`), registered in the
  `test`/`test:unit` scripts.
- **Verified:** `npm run test:unit` = **328/328** (was 298; +30 new, zero
  regressions). `node --check` on `src/index.js` and `src/projects.js` clean.
  Full migration chain `0001-0005,0007,0008,0009,0010` applied to a disposable
  in-memory sqlite: both tables + 4 indexes present; duplicate `(company_id,
  code)` blocked while the same code is reusable in another company; the
  zero-minute and reversed-window CHECKs fire; timesheet defaults are
  `billed=0`/`billable=1`; and `COUNT(*) FROM vouchers = 0` after capture
  confirms **no ledger posting**. Migration `0006` untouched; no
  production/deploy/sale performed.

#### Slice A — service master + rate card — 2026-10-13

- Migration `0009_service_rate_cards.sql` (additive): `products.billing_basis`
  nullable CHECK column (`fixed`/`hourly`/`milestone`/`retainer`), and the
  `service_rate_cards` table (company_id, product_id FK, nullable client_tier,
  rate_paise, rate_unit CHECK, inclusive `effective_from`/nullable
  `effective_to` window with a `>=` CHECK, is_active). One lookup index and two
  partial unique indexes guarantee at most one active open-ended window per
  (company, product, tier) and per default tier. Seeds `delivery=fixed`,
  `catering=milestone`. No posting, no new chart-of-accounts codes.
- `worker/src/services.js` (pure, no DB, no posting): `validateBillingBasis`,
  `validateRateCard` (partial-aware; `isIsoDate` round-trips to reject overflow
  like `2026-04-31`), and `resolveRate` — date-effective resolution with tier
  precedence (named over default), inclusive window, latest `effective_from`
  wins, null before any window, ignores inactive cards.
- Routes in `index.js` (admin/inventory-permission, read + master-data only):
  `GET /services`, `GET|POST /service-rate-cards`,
  `GET /service-rate-cards/resolve`, `DELETE /service-rate-cards/:id`.
  `billing_basis` integrated into `createItem`/`updateItem` (service-only; a
  `billing_basis`-only PATCH is allowed). `/items` now returns `billing_basis`.
- Tests: `test/services.test.js` (19) and `test/service-rate-cards-http.test.js`
  (12, in-memory sqlite harness, migrations exclude `0006`), registered in the
  `test`/`test:unit` scripts. Added `0009` to the migration lists in
  `api-recovery`, `debit-note-http`, `split-payment-live` tests (needed once
  `/items` selects `billing_basis`).
- **Verified:** `npm run test:unit` = **298/298** (was 267; +31 new, zero
  regressions). `node --check` on `src/index.js` and `src/services.js` clean.
  Full migration chain `0001-0005,0007,0008,0009` applied to a disposable
  in-memory sqlite: new column/table/3 indexes present, seeds applied, and the
  open-window partial-unique guard fires on a second open-ended default-tier
  insert. Migration `0006` untouched; no production/deploy/sale performed.

- Recorded the approved Phase 3 service-foundation scope in
  `docs/phase3-service-foundation-scope.md`. It splits the Large service module
  into Medium slices: **A** service master + effective rate card (schema +
  read/master API, no posting), **B** projects + timesheets (capture only, **no
  ledger posting**, migration `0010`), **C** Android service workspace against
  the reviewed contract.
- OUT of scope until separately approved: all service billing/invoice posting,
  WIP / unbilled-revenue / deferred-revenue (Ind AS 115) entries,
  advance-as-liability, TDS 194J/194C receipts, service credit notes, and any
  new chart-of-accounts codes. Phase 4+ features remain out of phase.
- Reused seams verified in the checkout: `ACC.SERVICE_INCOME` `4100` and
  `buildVoucher`/`voucherStatements` in `worker/src/ledger.js`;
  `products.kind='service'` + SAC `tax_code` + `gst_rate_bps` from
  `0002_foundation.sql`; `actor_id`/`business_date` Phase-3 seam columns from
  `0005_actor_identity.sql`; additive-migration + integer-`_paise` conventions.
  Latest migration is `0008_supplier_returns`; first service migration will be
  `0009`. Migration `0006` remains untouched and unapplied.
- 5 open CA/compliance questions recorded (Ind AS 115 recognition trigger, WIP
  valuation basis, GST time-of-supply on advances, TDS 194J/194C mapping,
  deferred revenue for retainers). None block Slices A/B (which post nothing).
- Verified at this checkpoint: restored an accidental one-character edit to the
  protected spec via `git checkout`; `node --check` on
  `src/index.js`/`src/ledger.js`/`src/fifo.js` clean; `npm run test:unit` =
  **267/267 pass** (docs-only change, no regression from the recorded
  baseline). Working tree holds only the expected local-only untracked
  artifacts; no `git add .`, no production/migration/deploy actions.

### Phase 2 prior checkpoint — 2026-10-12

**Active phase:** Phase 2 completion and stabilization. **Branch:**
`feat/p2-books-boundary`. **Cloud-verified code:** `edb16e1` (`feat: clarify
Books access boundary`); cloud run `38285004395` passed Android tests, debug
assembly, lint and artifact upload. Artifact: `hisab-ui-debug-37`.
**Do not use:** `main`, `git add .`, reset, stash, local emulator,
migration `0006`, production sales, or unapproved cloud machine changes.
**Verification exception:** the owner approved the focused frontend
commit/pushes and cloud verification. The owner also installed `hisab-ui-debug-25`
and reported successful device acceptance for Back navigation and automatic
credential unlock; device model/version were not supplied.

### Current verification checkpoint — 2026-10-12

- Resumed from this card and confirmed that the approved split-payment
  foundation is already present in the inherited worktree. It includes
  `worker/migrations/0007_sale_payments.sql`, server-side allocation validation
  and atomic persistence in `POST /sales`, split settlement debits in the
  ledger, Android offline queue support, and the associated domain tests. The
  slice is complete; it must not be reimplemented or duplicated.
- The deterministic debit-note fixture mismatch was fixed only in
  `worker/test/debit-note-http.test.js`: after the real purchase route creates a
  fixture, its `invoice_date` is pinned to `2026-10-07` before notes dated
  `2026-10-08` through `2026-10-10` are issued. Production date validation and
  posting logic were not changed.
- Verification now passes:
  - `node --test test/debit-note-http.test.js`: **6/6**
  - `npm run test:unit`: **267/267**
  - `node --test test/ledger.test.js test/credit-note-http.test.js test/debit-note-http.test.js`: **32/32**
  - Worker syntax checks for `src/index.js`, `src/ledger.js`, `src/fifo.js` and
    the changed/opt-in tests passed.
  - Scoped `git diff --check -- worker/test/debit-note-http.test.js PROGRESS.md` passed.
- The repository remains intentionally unclean with inherited tracked and
  untracked work. Do not batch-stage it. Migration `0006` remains untouched and
  no production migration, deployment or sale was performed.
- The next development step is a new bounded Phase 2 slice selected and
  approved by the owner; the split-payment foundation is no longer pending.

### Android Books current access-boundary slice — 2026-10-12

- Added a non-interactive **Current access boundary** section to Books. It
  identifies counter sales, cached catalogue/stock and the device-local sales
  queue as till capabilities, while the existing reports and accounting rows
  remain secure-sign-in states.
- Updated the manual checklist to cover the new boundary copy. No API,
  permission, schema, migration, ledger, tax or posting behavior changed.
- Commit `edb16e1` was pushed to `feat/p2-books-boundary`.
- Android workflow run `38285004395` passed
  `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` and uploaded
  stable-signed artifact `hisab-ui-debug-37`.
- The owner confirmed the Books device acceptance pass: the boundary rows,
  secure-sign-in dialogs, scrolling and displayed access states work as
  expected. No posting or report-data success was claimed.

### Android purchase-return access-state slice — 2026-10-12

- Added a locked **Purchase returns & debit notes** row to the Books document
  section. Its dialog explains that linked supplier returns require secure admin
  access and that the till cannot post a debit note.
- Updated the Books manual check to include purchase-return/debit-note access
  state. No API, permission, schema, migration, ledger, tax or posting behavior
  changed.
- Commit `fbe7dca` was pushed to `feat/p2-client-foundation`. Cloud run
  `38242953204` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  and uploaded stable-signed artifact `hisab-ui-debug-36`.

### Codespaces handoff synchronization — 2026-10-12

- Updated the reviewed Codespaces continuation prompt in `prompt.txt` with the
  current Phase 2 checkpoint, branch-specific Android workflow instructions,
  and the exact local-only exclusions.
- Updated `RESUME-HERE.md` to point to the current Phase 2 checkpoint rather than
  the historical 2026-10-07 handoff.
- Reviewed `AGENTS.md` contains the current Worker, Android, branch, migration,
  and approval rules and is included in this documentation sync.
- Protected items remain intentionally unsynced: `main`, migration `0006`,
  applied-migration edits, `.cloud-verification/`, agent worktrees, and local
  runner scripts other than the reviewed `prompt.txt`.
- Documentation sync commit `e6e03d8` pushed the reviewed `AGENTS.md`,
  `PROGRESS.md`, `RESUME-HERE.md`, and `prompt.txt` files to the Phase 2 branch.

### Android rejected-sale recovery slice — 2026-10-12

- Added a bounded local-client recovery action for retained rejected sales. The
  queue dialog now offers **Retry rejected** only when the till API is
  configured; unconfigured builds remain review-only and do not change local
  rejected rows.
- Confirmation reuses the existing Room `retryFailed()` operation and
  `SyncWorker` queue. No endpoint, schema, ledger, tax, numbering or migration
  behavior changed; the server's existing `client_ref` remains the idempotency
  boundary.
- Added `QueueRecoveryPolicy.kt` and `QueueRecoveryPolicyTest.kt` covering an
  empty queue, configured retry, and unconfigured review-only states. Added
  item 12 to `docs/frontend-manual-checks.md`.
- Android cloud verification is required after synchronization because the WSL
  checkout has no local Gradle/Kotlin toolchain. The push-triggered workflow
  must pass `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`.
- The first push-triggered Android run `38239138776` caught an Android resource
  compiler error in the new queue-status string. Commit `e1a3ec7` removed the
  problematic apostrophe wording; corrective run `38239865537` passed Android
  unit tests, debug assembly and lint and uploaded `hisab-ui-debug-35`.

### Split-payment editor improvement — 2026-10-10

- Resumed frontend work with the bounded Phase 2 payment slice previously
  identified under spec §§6, 8 and 13. The editor now pre-fills the last
  confirmed allocation values when reopened, shows an exact paise-based
  Remaining/Over by/total-matches status while typing, and keeps the dialog open
  when Apply receives malformed or mismatched input. A cancelled edit leaves the
  confirmed draft unchanged.
- Added `SplitPaymentEvaluation` and regression tests for exact allocation,
  remaining balance, malformed input preservation and over-allocation. Money
  display now uses `BigDecimal` formatting, including long-paise balances, rather
  than binary floating-point conversion.
- Updated `docs/frontend-manual-checks.md` with the reopened-editor, live-balance
  and invalid-input acceptance checks. No sale posting, payment API, ledger,
  tax, schema or migration behavior changed.
- Commit `fc4128c` was pushed after scoped diff checks. Cloud Android run
  `38080670008` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  and uploaded artifact `hisab-ui-debug-26` (run URL:
  `https://github.com/saikatx21/hisab/actions/runs/38080670008`).
- Manual follow-up: install `hisab-ui-debug-26`, create a split draft, reopen the
  editor, verify prefilled values and Remaining/Over by feedback, then enter an
  invalid amount and confirm the dialog stays open and the prior confirmed split
  remains unchanged.

### Baseline evidence at frontend resume — 2026-10-10

- `cd worker && POS_API=http://127.0.0.1:8801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test`
  ran **394 tests: 261 passed, 133 failed**. The failures are pre-existing
  environment/fixture problems: HTTP tests could not connect to the stopped
  local Worker, and the six debit-note cases used `2026-10-08` while their newly
  created purchases were dated `2026-10-10`, producing the expected date-order
  validation error. No Worker or accounting code was changed for this frontend
  slice.

### API connection status explanation — 2026-10-10

- Made the More → API configuration row actionable. It now opens a truthful
  explanation of whether the build has the till connection, what Stock/Sell can
  do online, and why Books/admin actions still require separate secure access.
- The unconfigured debug build explicitly explains that cached data remains
  available but catalogue refresh and new-sale sync require a configured build.
  No credentials are entered, stored or exposed by this UI.
- Commit `073f01f` was pushed after scoped diff checks. Cloud run
  `38082287920` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  and uploaded artifact `hisab-ui-debug-27` (run URL:
  `https://github.com/saikatx21/hisab/actions/runs/38082287920`).
- Manual follow-up: install `hisab-ui-debug-27`, open More, tap API
  configuration, and verify the unconfigured explanation is displayed.

### GitHub Actions stable debug signing — 2026-10-10

- Updated `.github/workflows/android-verify.yml` to accept the same
  `hisab-debug-key` as four encrypted GitHub Actions secrets. Push/workflow
  builds decode the keystore only under the runner's temporary directory and
  export the existing `CM_DEBUG_*` variables already consumed by Gradle.
  Pull-request builds do not receive signing secrets and intentionally retain a
  temporary signer.
- Updated `docs/frontend-manual-checks.md` with the secret names and the
  package-signature boundary. No keystore, password or base64 material was
  added to the repository.
- Commit `286954b` was pushed. Cloud run `38083100282` passed Android tests,
  debug assembly and lint. Because the four secrets were not configured at run
  time, the workflow logged the safe fallback and artifact `hisab-ui-debug-28`
  still uses the temporary runner signer; it is not yet update-compatible with
  the Codemagic stable debug APK.
- Required owner action: add `HISAB_DEBUG_KEYSTORE_B64`,
  `HISAB_DEBUG_KEYSTORE_PASSWORD`, `HISAB_DEBUG_KEY_ALIAS` (`hisab-debug`) and
  `HISAB_DEBUG_KEY_PASSWORD` under the `saikatx21/hisab` repository's **Settings
  → Secrets and variables → Actions**, using the exact same keystore as
  Codemagic's `hisab-debug-key`. Then push any Android/workflow change or use
  **Run workflow** to produce the stable-signed artifact.
- The owner added the four secrets and the manually triggered run
  `38084958509` confirmed the `CM_DEBUG_*` signing variables were populated;
  Gradle validation, Android tests, assembly and lint all passed. The resulting
  stable-signed artifact is `hisab-ui-debug-29`:
  `https://github.com/saikatx21/hisab/actions/runs/38084958509/artifacts/11682580580`.
- This is the first GitHub Actions debug artifact intended to update the
  Codemagic `com.hisab.pos.debug` package, assuming the uploaded keystore is the
  exact same `hisab-debug-key` certificate.

### Actionable dashboard queue metrics — 2026-10-10

- Home's pending-sync and rejected-sale metrics are now accessible controls.
  Tapping either opens the existing full-screen Sell activity, where the local
  queue/status is visible; no retry, sale posting or financial mutation occurs
  from the dashboard tap. Cached catalogue remains linked to Stock.
- Updated content descriptions and the manual checklist so TalkBack and visual
  users are told what each metric opens. Added minimum touch targets and
  selectable feedback to the two queue metrics.
- Commit `219306e` was pushed after scoped diff checks. Cloud run
  `38085788160` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  with the stable GitHub debug signer and uploaded artifact `hisab-ui-debug-30`
  (run URL: `https://github.com/saikatx21/hisab/actions/runs/38085788160`).
- Manual follow-up: install `hisab-ui-debug-30`, create local pending/rejected
  state only in an approved disposable environment if needed, and tap each Home
  queue metric to confirm Sell opens without an automatic retry or post.

### Dashboard zero-count visibility fix — 2026-10-10

- Fixed the fresh/unconfigured Home state so Device snapshot always shows the
  three local metrics, including zero values. Awaiting sync and Needs attention
  are therefore visible tap targets even when there is no queued sale; the
  previous empty-state card hid them entirely.
- Removed the now-unused empty snapshot copy while retaining the data-read error
  state. No sale, sync, retry, ledger or API behavior changed.
- Commit `15cfda0` was pushed after scoped diff checks. Cloud run
  `38086826778` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  with stable debug signing and uploaded artifact `hisab-ui-debug-31` (run URL:
  `https://github.com/saikatx21/hisab/actions/runs/38086826778`).
- Manual follow-up: install `hisab-ui-debug-31`; Home should show 0 Saved
  catalogue, 0 Awaiting sync and 0 Needs attention, and both queue metrics
  should open Sell when tapped.

### Local sales queue review — 2026-10-10

- Added an actionable local queue-status line to Sell. Tapping it opens a
  device-local dialog listing pending and rejected sale client references, or a
  clear empty state. The dialog explicitly says it does not retry or post a
  sale; no sale row, sync state or ledger record is changed.
- Added the queue status touch target/content description and updated the manual
  dashboard checklist. This is a client presentation/review feature only; no
  API, schema, posting or tax behavior changed.
- Commit `ef830e4` was pushed after scoped diff checks. Cloud run
  `38087742285` passed `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
  with stable debug signing and uploaded artifact `hisab-ui-debug-33` (run URL:
  `https://github.com/saikatx21/hisab/actions/runs/38087742285`).
- Manual follow-up: install `hisab-ui-debug-33`, open Sell and tap the sales
  queue status line. Confirm the local queue dialog opens without retrying or
  posting a sale.

### Saved resume handoff — 2026-10-07

- The owner requested saving progress and updating the next-session prompt in
  `typescript`. That plain-text file now contains the current Phase 2 checkpoint,
  replacing its older Codemagic queue handoff; the updated Current resume prompt
  below points to the same task.
- Rechecked `git status --short --branch` and `git log --oneline -10`: branch
  `feat/p2-client-foundation`, HEAD `7b010f9` (`docs: record cloud payment draft
  verification`), with no ahead/behind marker. Inherited changes remain preserved.
- Recorded results remain: real local D1 split-payment acceptance **21/21**,
  full Worker suite **388/388**, and cloud Android tests **70/70**, assembly and
  lint passed for `71da84b` in run `37673376658`. These are prior verified results,
  not new test runs during this documentation handoff.
- `worker/test/split-payment-live.test.js`, `docs/local-phase2-verification.md`,
  the latest `PROGRESS.md` edits and `typescript` remain uncommitted. Saving this
  handoff does not authorize a commit, push, deployment or new migration.
- The local verification server was stopped after the successful run; persistence
  and logs remain in `.cloud-verification/`. Replay instructions are in
  `docs/local-phase2-verification.md`; the prior local-D1 approval was bounded to
  that completed verification slice.
- The Stock-screen catalogue refresh is now cloud-verified in run
  `37970561469`. Continue with the pending physical-device/signing checks or
  select another bounded Phase 2 client slice.
- Handoff verification: read back both edited files;
  `git diff --check -- PROGRESS.md` and
  `git diff --no-index --check -- /dev/null typescript` passed.

### Supplier return/debit-note implementation — 2026-10-08

- The owner approved the linked-only supplier-return/debit-note contract and
  confirmed: one Worker/D1 deployment is currently one company boundary,
  changed request bodies under an existing `client_ref` must return 409, and
  the CA confirmed the proposed input-tax reversal treatment.
- Added new migration `worker/migrations/0008_supplier_returns.sql`. It adds
  server-owned purchase company/tax evidence, frozen line-level GST and stock
  returnable counters, configurable debit-note numbering, debit-note headers and
  lines, and source-lot return allocations. Migration `0006` was not modified or
  applied; `0008` remains unapplied to production.
- Updated `worker/src/index.js` with admin-only `POST /debit-notes`. The route is
  linked-purchase-only, derives all amounts from frozen purchase evidence and
  current source lots, rejects standalone/unsupported/legacy-evidence returns,
  scopes source purchases to the server-side `COMPANY_ID`/D1 boundary, and
  freezes a SHA-256 request fingerprint for exact idempotent retries and changed
  `client_ref` conflict detection.
- Updated `worker/src/fifo.js` with exact FIFO purchase-line removal planning and
  stale-lot assertions. Updated `worker/src/ledger.js` with the balanced
  debit-note journal builder:
  **Dr 2000 Sundry Creditors; Cr 1200 Stock; Cr 1300/1310/1320 Input GST**.
- Updated `POST /purchases` to store supplier state, registration/ITC snapshot,
  line CGST/SGST/IGST components, stock cost and returnable counters. Existing
  legacy purchase rows retain zero returnable evidence and are rejected rather
  than reconstructed from mutable settings.
- Added `worker/test/debit-note-http.test.js` with six real-SQLite HTTP-handler
  scenarios: intra/inter-state journals, non-creditable treatment, exact
  333/334/333 conservation, retry/fingerprint conflict, sold/cross-company/
  standalone rejection and stale-batch rollback.
- Updated the opt-in local-D1 test to include one real HTTP/D1 debit-note flow.
  The local allowlist now contains exactly `0001`–`0005`, `0007` and `0008`; no
  deferred `0006` tables are present.
- Verification evidence:
  - `npm run test:unit`: **267/267** passed.
  - `node --test test/debit-note-http.test.js`: **6/6** passed.
  - Full Worker HTTP suite against native Windows Worker/local D1:
    **394/394** passed, zero failures/skips.
  - Opt-in local-D1 split/debit-note suite:
    **22/22** passed, zero failures/skips. The new debit-note flow verified
    `DN/...` numbering, exact **333 stock + 30 CGST + 30 SGST = 393** journal,
    stock/counter/allocation persistence and exact retry behavior.
  - `node --check` passed for `src/index.js`, `src/fifo.js`, `src/ledger.js`,
    `test/debit-note-http.test.js` and `test/split-payment-live.test.js`.
  - The native verification Worker was stopped after the run; loopback returned
    connection refused. Local D1 persistence and logs remain for inspection.
- No production migration, deployment, commit or push was performed in this
  slice. The implementation and new tests/docs are uncommitted alongside the
  inherited worktree changes.

### Frontend catalogue refresh slice — 2026-10-09

- Added an explicit **Refresh catalogue** action to the native Android Stock
  screen. It uses the existing authenticated `GET /items` client path and the
  transactional Room `replaceCatalog` cache update; it does not write stock,
  call valuation/report APIs or change ledger/posting behavior.
- A successful refresh replaces the device cache and redraws the current
  search/filter view. A failed refresh preserves the last known cache and shows
  an honest failure message. An unconfigured build explains why refresh is not
  available.
- Changed only `StockFragment.kt`, `fragment_stock.xml` and `strings.xml` for
  the implementation. Scoped `git diff --check` passed before the handoff.
- Commit `ebed76d` was pushed after approval. Cloud run `37970561469` passed
  `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` and uploaded
  artifact `hisab-ui-debug-23` (run URL:
  `https://github.com/saikatx21/hisab/actions/runs/37970561469`). Physical-device
  acceptance remains a separate manual step.

### Supplier-return follow-up review — paused 2026-10-09

- Before treating the supplier-return implementation as production-ready,
  reproduce and resolve two review questions: whether credit purchases settle
  against Sundry Creditors in every purchase path, and whether stock-history
  reporting includes supplier-return movements. No fix has been made and no
  production migration/deployment is authorized.

### Device feedback and navigation/lock fix — 2026-10-09

- The owner reported that the installed debug APK passed the other manual checks
  but failed the Back/lock check: Android Back appeared to leave the app and
  reopening required the fingerprint/device credential again. The owner said
  this occurred from every tested screen; the reported device model and Android
  version were not supplied.
- The first fix, commit `3fff5de`, launches the Android device-credential prompt
  automatically when the inactivity overlay appears, while keeping its button
  as a retry path. Its first cloud attempt hit a transient existing KSP plugin
  resolution failure; rerunning that job passed, but the later navigation fix
  supersedes its APK for acceptance.
- The current fix, commit `dcf10da`, treats Shell → full-screen Sell as an
  internal activity transition instead of app backgrounding. Returning with
  Back therefore returns to the shell without immediately requesting a second
  credential. Real app backgrounding still requires unlock, and the Home Back
  exit behavior remains protected.
- Added a regression for internal activity transitions in
  `SecurityPolicyTest.kt`. Scoped diff checks passed before commit. Cloud run
  `37984332339` passed `:app:testDebugUnitTest :app:assembleDebug
  :app:lintDebug`; artifact is `hisab-ui-debug-25`.
- The owner installed `hisab-ui-debug-25` and reported that the automatic
  credential prompt and Back behavior now work correctly. Device model and
  Android version were not supplied, so the result is owner-reported rather
  than a reproducible device record.
- Frontend debug acceptance is complete for this checkpoint. The next build
  step is the Codemagic `android-fast-verify` signed release APK using
  `hisab-upload-key`; it must not be replaced by a debug-signed APK. Commit
  `0c374fb` now triggers that workflow only for pushed `v*` version tags.
- Android `version.json` currently declares version `1.0.0` / code `1`, so the
  first intentional release trigger is tag `v1.0.0`. It was created and pushed
  to `origin` at `d96bc1f`; Codemagic must now receive the tag webhook and run
  `android-fast-verify`.

### Remaining Phase 2 after supplier-return slice

- Supplier-linked debit notes are implemented and locally verified. Production
  rollout still needs a separately approved migration/deployment operation.
- Separate damage/loss/write-off vouchers with automatic ITC reversal remain
  unimplemented. GST-adjusting sales credit notes remain disabled pending the
  existing recorded policy decisions. GSTR-2A/2B reconciliation and some GSTR
  classifications remain incomplete.
- Next work must be a new bounded Phase 2 contract and approval for either the
  damage/ITC-reversal slice or the remaining GSTR work. Do not begin Phase 3,
  M6/RBAC or shared-database multi-company support under this checkpoint.

### Supplier-return/debit-note planning — 2026-10-08

- Resumed from the saved prompt and rechecked the branch/worktree. The branch is
  `feat/p2-client-foundation`, HEAD is `7b010f9`, and inherited tracked/untracked
  changes remain preserved. No commit, push, deployment, migration or test
  server was started for this planning slice.
- Reviewed the current purchase writer in `worker/src/index.js`, FIFO source
  provenance in `worker/src/fifo.js`, ledger accounts/builders in
  `worker/src/ledger.js`, the sales-return foundation in `worker/src/refunds.js`,
  migrations `0002`, `0004`, `0005`, and the related Worker tests.
- Added the planning contract at
  [`docs/phase2-supplier-return-contract.md`](docs/phase2-supplier-return-contract.md).
  It specifies the proposed linked-only v1 request, exact integer-paise journal
  entries, FIFO lot depletion, returnable counters, atomic batch ordering,
  numbering, idempotency and the acceptance matrix.
- The design deliberately does not invent missing evidence: current purchases
  do not persist supplier state, original registration/ITC status or line-level
  CGST/SGST/IGST splits, and the current schema has no server-side tenant
  context. Legacy tax-bearing purchases, standalone returns and a new public
  route therefore need explicit review before implementation.
- Exact proposed regular intra-state example: returning one of three units from
  a 1000-paise stock-cost / 90-CGST / 90-SGST purchase uses FIFO cost 333 and
  posts **Dr 2000 Sundry Creditors 393; Cr 1200 Stock 333; Cr 1300 Input CGST
  30; Cr 1310 Input SGST 30**. Non-creditable purchases credit Stock for the
  full source-lot cost and do not reverse an Input GST asset.
- Approval gate remains active. Before implementation, obtain posting/API,
  schema/migration, numbering, tenant-boundary and CA/tax-policy decisions listed
  in the new contract. No supplier-return code has been written.
- Documentation verification after the update: `git diff --check -- PROGRESS.md`
  and `git diff --no-index --check -- /dev/null typescript` passed. The new
  contract document should receive the same scoped diff check before it is
  staged or committed.

### Phase 2 local D1 verification complete — 2026-10-07

- The owner chose to finish Phase 2 rather than advance to Phase 3, then
  explicitly approved applying only `0001`–`0005` and `0007` to a disposable
  local D1 and running split-payment HTTP verification.
- Reviewed the six migration files and copied them unchanged into the isolated
  `.cloud-verification/local-migrations/` directory. Applied exactly those six
  migrations to dummy database `pos-local-phase2-verify`, ID
  `00000000-0000-0000-0000-000000000007`. The new test independently checked
  their names in `d1_migrations`. Migration `0006` was not applied or modified.
- WSL Wrangler initially failed due to its Windows-only workerd package.
  Installing the already-locked Linux optional package timed out, leaving a
  truncated binary. A clean `npm pack` download matched the lockfile SHA-512;
  the restored full Linux binary still hung under the current WSL1 runtime.
  No dependency versions were added to the manifests. Used the installed
  Windows Node.js 24 and Windows workerd instead; `workerd --version` returned
  `workerd 2026-09-21`.
- Native Windows Wrangler 4.136.3 successfully applied the local migrations,
  then started the Worker on `http://127.0.0.1:8817`. The config, dummy D1 and
  optional test R2 bucket were local-only; persistence is
  `.cloud-verification/local-d1/`. Commands were launched from `worker/` via
  PowerShell `Start-Process` with file-backed logs:

  ```text
  node_modules/wrangler/bin/wrangler.js d1 migrations apply pos-local-phase2-verify --local --persist-to ../.cloud-verification/local-d1 --config ../.cloud-verification/local-wrangler.jsonc
  node_modules/wrangler/bin/wrangler.js dev --local --ip 127.0.0.1 --port 8817 --persist-to ../.cloud-verification/local-d1 --config ../.cloud-verification/local-wrangler.jsonc
  ```

- Added `worker/test/split-payment-live.test.js`, an opt-in real HTTP/D1 check.
  It pins the loopback endpoint and dummy config, creates fixtures through
  existing ledger-posting APIs, and performs read-only SQL inspection.
  Its initial Node-major guard rejected the installed Windows Node 24; corrected
  the guard to Node 22+ to match the supported runtime requirement.
- With Windows Node, `POS_API=http://127.0.0.1:8817`, `POS_TOKEN=test-token` and
  `POS_ADMIN_TOKEN=admin-token-x`,
  `node --test test/split-payment-live.test.js` passed **21/21**, zero failures
  or skips. Exact sale allocation/journal/stock rows, all per-voucher balances,
  trial-balance equality, retry identity and rejected-request atomicity passed.
- Exact zero-rated fixture sale, integer paise: **Cash Dr 200 + Bank Dr 300;
  Sales Cr 500; COGS Dr 1000 / Stock Cr 1000**. Opening fixtures also posted
  **Stock Dr / Opening Stock Adjustment Cr** through the existing API.
- From `worker/`,
  `POS_API=http://127.0.0.1:8817 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test`
  passed **388/388**, zero failures or skips. The first run had **380 passed /
  8 failed** solely because the isolated config lacked image storage. Adding
  a local `IMAGES` R2 binding resolved all eight image-test failures; application
  code and assertions were not changed.
- Added `docs/local-phase2-verification.md` with replayable Windows setup,
  exact allowlist/config, execution order and cleanup instructions. Independent
  review found no blocking assertion/target issues and confirmed replayability.
  `node --check worker/test/split-payment-live.test.js` and scoped diff checks
  passed. No posting/tax/numbering implementation changes were made.
- Stopped only this verification process tree after matching its PID/command
  line. Windows required forced process termination; a loopback probe confirmed
  `ECONNREFUSED` afterward. Test persistence and logs remain for inspection;
  no database was reset or deleted. New tests/docs are uncommitted.
- Local result logs: `.cloud-verification/local-migrations.{stdout,stderr}.log`,
  `.cloud-verification/local-worker.{stdout,stderr}.log`, and
  `.cloud-verification/split-payment-live.{stdout,stderr}.log`.

### Remaining Phase 2 work and next action

- The latest frontend slice is cloud-verified, and live split-payment D1
  acceptance is now verified locally. These results do not complete Phase 2.
- Supplier purchase returns/debit notes are not implemented in the active API.
  Separate damage/loss vouchers with ITC reversal are also missing.
- GST-adjusting sales credit notes remain explicitly disabled pending the
  recorded CA decisions on original supply evidence and tax eligibility.
  GSTR-2A/2B reconciliation and some GSTR export classifications remain incomplete.
- Migration `0007` remains unapplied to production; production migration and
  deployment require separate approval. No remote migration or production
  sale occurred during this verification.
- Next bounded task: prepare the supplier-return/debit-note contract and exact
  journal/stock acceptance plan (spec §3.5), then obtain posting/API/schema and
  any applicable tax-policy approvals before implementation. Stay in Phase 2.
  Existing compliance questions remain open; this verification adds none.

### Active frontend slice — split-payment draft preservation — 2026-10-07

- The owner requested resumed frontend development and parallel work on the
  proposed Phase 2 slice (spec §§6, 8, 13): preserve confirmed payment mode and
  split allocations across rotation/theme recreation; clear allocations after
  checkout is queued. Native Android remains the selected frontend.
- Source review found that `MainActivity.kt` saves the cart and pricing snapshot
  but omits `splitPayments` from its explicit saved state. A device reproduction
  has not been run in this session.
- Parallel preparation added 13 JVM tests in
  `android/app/src/test/java/com/example/pos/PaymentDraftTest.kt` and item 11 in
  `docs/frontend-manual-checks.md`. The tests cover exact paise restoration,
  corrupt/missing allocations, changed totals, overflow, and single-mode state.
- The owner subsequently authorized autonomous command execution. Repository
  status/log checks confirmed `feat/p2-client-foundation` at `4e2a590`, with
  inherited changes preserved. At that local checkpoint, no commit or push had
  been made; the subsequently approved cloud handoff is recorded below.
- Observed the tests-first compilation failure for unresolved `PaymentDraft`,
  `PaymentDraftSnapshot`, and restoration functions using the existing cached
  Kotlin 2.0.20 compiler. This establishes missing restoration support, not a
  runtime Activity/device reproduction.
- Implemented `payment/PaymentDraft.kt` with independent primitive snapshots
  and restoration through the existing exact-paise split validator. Invalid
  saved splits retain SPLIT with empty allocations, leaving Charge disabled.
- Integrated explicit mode/allocation state in `MainActivity.kt`. Restore the
  cart/settings first, then validate allocations and select the payment mode
  before attaching the spinner listener. Disable competing spinner hierarchy
  state. Clear allocations alongside cart cleanup after checkout is queued.
- Java 17 and already-cached Kotlin/JUnit dependencies provide a lightweight
  local verification path. `KOTLIN_CP` contains Kotlin compiler 2.0.20 and its
  cached runtime dependencies; `TEST_CP` contains Kotlin stdlib 2.0.20, JUnit
  4.13.2, Hamcrest 1.3 and JetBrains annotations 13.0. Both classpaths were set
  in the same shell invocation. An initial rerun using prior-call variables
  failed with `ClassNotFoundException`; same-invocation setup resolved it.
- From the project root, the following compilation passed, followed by JUnit
  **16/16 passed** (13 new draft cases and 3 existing payment cases):

  ```bash
  java -Xmx512m -cp "$KOTLIN_CP:$TEST_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$TEST_CP" -d .cloud-verification/payment-draft-tests.jar android/app/src/main/java/com/example/pos/payment/Payment.kt android/app/src/main/java/com/example/pos/payment/PaymentDraft.kt android/app/src/test/java/com/example/pos/PaymentTest.kt android/app/src/test/java/com/example/pos/PaymentDraftTest.kt
  java -cp "$TEST_CP:.cloud-verification/payment-draft-tests.jar" org.junit.runner.JUnitCore com.example.pos.PaymentTest com.example.pos.PaymentDraftTest
  ```

- From `worker/`, `npm run test:unit` passed **261/261**, matching the recorded
  passing baseline. The full HTTP-suite missing-server/platform limitations
  remain as recorded below.
- Independent source review found no blocking issues; scoped diff checks
  passed. Subsequent full Activity compilation, Android unit tests, debug APK
  assembly and lint passed as recorded below.
- Next verification: item 11 of `docs/frontend-manual-checks.md` on a connected
  physical device. Device acceptance is pending. No new compliance questions
  were introduced.

### Android draft build and lint verification — 2026-10-07

- Following the owner's request to perform the remaining checks autonomously,
  used the already-installed Windows JDK 17, Gradle 8.9 and Android SDK against
  the current local working tree. Native Java was launched with PowerShell
  `Start-Process` and file-backed stdout/stderr to avoid the known WSL console
  handle issue. The Gradle heap was limited to 768 MB and workers to one.
- From `android/`, the initial Gradle task arguments were:

  ```text
  :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline --no-daemon --max-workers=1 --console=plain -Dorg.gradle.jvmargs=-Xmx768m -Pkotlin.compiler.execution.strategy=in-process -PapiBase= -PapiToken= -PbuildOut=C:/Users/swastika/OneDrive/Desktop/pos-hybrid/.cloud-verification/android-draft-build
  ```

- Full app/resource compilation, unit tests and debug assembly passed. The
  initial invocation then failed at `:app:generateDebugAndroidTestLintModel`
  because four existing transitive dependencies were unavailable offline.
  Retried only lint with normal dependency resolution and the same settings:

  ```text
  :app:lintDebug --no-daemon --max-workers=1 --console=plain -Dorg.gradle.jvmargs=-Xmx768m -Pkotlin.compiler.execution.strategy=in-process -PapiBase= -PapiToken= -PbuildOut=C:/Users/swastika/OneDrive/Desktop/pos-hybrid/.cloud-verification/android-draft-build
  ```

- Lint finished **BUILD SUCCESSFUL** with exit code zero. The XML report
  contains **0 fatal/errors and 68 warnings**. Existing dependency declarations
  were used; no source/build configuration change was needed for this retry.
- Parsed all eight unit-test XML reports and matched declared counts against
  actual test cases: **70 tests, 0 failures, 0 errors, 0 skipped**. This includes
  **13 PaymentDraftTest** and **3 PaymentTest** cases.
- APK: `.cloud-verification/android-draft-build/app/outputs/apk/debug/app-debug.apk`.
  `aapt2 dump badging` confirms `com.hisab.pos.debug`, version `1.0.0`/code `1`,
  min/target SDK `24`/`34`. API build properties were explicitly empty.
- `apksigner verify --verbose --print-certs-pem` passed (v2, one signer).
  The public certificate is `CN=Android Debug, O=Android, C=US`, SHA-256
  `b1fe4c5cec43e842aee0e58125b8ff2642bf23226a97e6086989473e52ab3ca1`.
  It is a local debug artifact; stable Codemagic signer/update compatibility
  was not established. APK SHA-256:
  `58a74cf272235741ef47f08a4590a6eccb361f8146b0ff9f9ed907cd8f6c6021`.
- Reports: `.cloud-verification/android-draft-build/app/reports/` and
  `.cloud-verification/android-draft-build/app/test-results/testDebugUnitTest/`.
  Process logs:
  `.cloud-verification/android-draft-build.stdout.log`,
  `.cloud-verification/android-draft-build.stderr.log`,
  `.cloud-verification/android-draft-lint.stdout.log`, and
  `.cloud-verification/android-draft-lint.stderr.log`.
- Room's build processor generated the existing database version-3 export at
  `android/app/schemas/com.example.pos.data.PosDb/3.json`. Preserve this generated
  untracked output; it was not manually edited or staged.
- `/mnt/c/Users/swastika/tools/android-sdk/platform-tools/adb.exe devices -l`
  returned an empty device list. No model/Android version or rotation/theme
  acceptance result can be recorded yet. Next input is a connected physical
  device with USB debugging enabled and this computer authorized.
- Scoped diff checks passed. At this local-build checkpoint, changes were still
  uncommitted; no APK installation, app data change, push or deployment had been
  performed. The subsequent approved commit/push is recorded below.

### Local session baseline — 2026-10-07

- `pwd` confirmed `/mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid`.
  Read `AGENTS.md`, the full functional spec, the current resume card,
  `docs/android-update-policy.md`, and `docs/frontend-manual-checks.md`.
- `node --version` returned `v22.23.3`; `which omnirush` returned
  `/usr/bin/omnirush`; `omnirush --version` returned `2.2.1`.
  `omnirush doctor` reported signed-in authentication and all checks `ok`.
- `git status --short --branch` and `git log --oneline -10` confirmed the Phase 2
  branch and local HEAD above. `git log -1 --oneline
  origin/feat/p2-client-foundation` returned `a8b61a4`. The index is empty;
  inherited tracked/untracked changes, including migration differences, remain
  preserved.
- From `worker/`, `npm run test:unit` passed **261/261**, with zero failures.
- With the HTTP target explicitly pinned to loopback,
  `POS_API=http://127.0.0.1:8801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test`
  recorded **261 passed / 127 failed**. A TCP preflight returned `ECONNREFUSED`;
  HTTP tests reported no server at `http://127.0.0.1:8801`. This is a missing-server
  baseline, not a passing real-D1 integration result.
- `node -e "require('workerd')"` reproduced the existing platform mismatch:
  `@cloudflare/workerd-windows-64` is installed, but WSL requires
  `@cloudflare/workerd-linux-64`. No dependency reinstall or migration application
  was performed.
- `node --check src/index.js && node --check src/client-update.js && node --check src/ledger.js`
  passed. Repository APK search found no `*.apk`; no device result is claimed.
- The owner clarified that routine development stays local. Any required
  account/machine-specific operation, such as `gh`, `ssh`, `aws`, or `osascript`,
  must be handed to the owner's separate AI console with its exact command and
  required working directory. No such tool, push, or deployment was used here.
- Next input: the latest successful stable-signed Codemagic `android-ui-verify`
  APK and its build URL/commit, followed by the device model, Android version,
  and manual-check results. Full HTTP verification also needs the existing
  dependencies installed for Linux and a disposable Worker database using only
  reviewed migrations. This session establishes startup evidence; it does not
  implement a new product slice or resolve existing compliance questions.

### Cloud Android verification complete — 2026-10-07

- The owner approved committing/pushing the focused frontend change on
  `feat/p2-client-foundation` and downloading its cloud-built test APK.
- The fix preserves payment mode and exact split allocations across Activity
  recreation, rejects invalid saved allocations, and clears them after checkout.
- Local Android verification passed 70 tests, debug assembly and lint (0 errors,
  68 warnings). The existing Worker unit suite passed 261/261.
- Published source commit `71da84b` and previously verified overflow guard
  `4e2a590` on `feat/p2-client-foundation` with the owner's approval.
- GitHub Actions run **#21** / `37673376658` passed against source
  `71da84bc3fa41aaa3b0f365322977b5d427f1f37`:
  https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37673376658
- `.github/workflows/android-verify.yml` ran
  `gradle :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon`.
  Cloud reports show **70 tests, 0 failures, 0 ignored/skipped**; lint passed
  with **0 errors and 69 warnings**. PaymentDraftTest passed **13/13**.
- Downloaded artifact `hisab-ui-debug-21` / `11506035963` into
  `.cloud-verification/hisab-ui-debug-21/`. GitHub artifact download:
  https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37673376658/artifacts/11506035963
  It expires at `2026-10-10T19:21:11Z` under the existing three-day retention.
- Test APK:
  `.cloud-verification/hisab-ui-debug-21/outputs/apk/debug/app-debug.apk`.
  `aapt2 dump badging` confirms `com.hisab.pos.debug`, `1.0.0`/version code `1`,
  min/target SDK `24`/`34`. `apksigner verify --verbose --print-certs` passed.
- APK SHA-256:
  `99668be84dc1192df41a378cae92c0cc936bd95afe09b0bacaa9006cb0bf77e7`.
  Public CI Android Debug certificate SHA-256:
  `145b8abd29a80df3434356f588678e45ae92532d9dff5ec8c6dd01ceafce3225`.
  This is a CI debug-signed APK, not verified as the stable Codemagic signer.
  No API credentials were supplied by this workflow. Device acceptance remains
  pending because no physical device is connected.
- Generated artifacts and inherited differences remain unstaged.

### Saved continuation — 2026-10-07

- Stable Codemagic debug signing is implemented in `4285b27`; the owner reports
  uploading `hisab-debug-key`. Release `com.hisab.pos` uses `hisab-upload-key`;
  debug `com.hisab.pos.debug` uses the separate stable debug key.
- M4 client hardening is implemented in `0918deb`. GitHub Android verification
  run `37528487343` passed debug unit tests, assembly and lint. R8/resource
  shrinking is configured for release; these debug results do not verify a
  minified release build or physical-device lock behavior.
- Private update notices and versioned plain-text announcements are implemented
  in `aa1f1db`. This is a bounded update/content channel; new native functionality
  still requires a signed APK. Google Play distribution is not selected.
- The owner reported the preceding frontend APK working. Device model, Android
  version and detailed results for the newer M4/update-notice APK remain unrecorded.
- The new Worker endpoint and `CLIENT_UPDATE_*` variables have not been deployed
  or configured in production. No website/direct APK download URL has been supplied.
- Inherited tracked/untracked changes remain in the worktree, including applied
  migration differences and the draft `0006`; preserve them. The index was empty
  when this checkpoint was resumed. GitHub CLI authentication worked for the
  previous approved pushes; recheck it before any future approved cloud operation.

### Instruction-file punctuation — 2026-10-07

- Read `instructions` and `AGENTS.md`; added a full stop after “take it seriously”
  and capitalized “And” at the start of the next sentence in `instructions`.
- Verification: re-read the edited `instructions` file and this checkpoint.
- The owner will run any needed shell commands, as requested in `instructions`.

### Stable Codemagic APK verification attempt — 2026-10-07

- The local stable keystore backup exists at
  `C:\Users\swastika\Downloads\hisab-debug.keystore`, but no APK produced by
  Codemagic with that identity is available locally, so the stable signer cannot
  be matched yet.
- Inspected local GitHub artifacts with Android SDK build-tools. All are the
  debug package but use different generated Android Debug certificates:

  | Artifact | Package | Certificate SHA-256 |
  |---|---|---|
  | `hisab-ui-debug-7` | `com.hisab.pos.debug` | `53e34a5398b30b7c45f0c0701c41e2c9ce9c2363c81b5318dc839653e8592209` |
  | `hisab-ui-debug-12` | `com.hisab.pos.debug` | `58f145c5e0d6350a4083ce00e253267b94d5170fceea763e2b3a4a8854e84f81` |
  | `hisab-ui-debug-14` | `com.hisab.pos.debug` | `268386c11c6269f720804fe3a0d9ba6da45c7601f9995a3248697bd2327a9c15` |
  | `hisab-ui-debug-15` | `com.hisab.pos.debug` | `0098ac47f67fe6be77a676e10e2c973a19d8f73a0bcbaad6385fe3e78e95dce1` |

- The inspection commands confirmed package metadata with `aapt2 dump badging`
  and certificates with Windows `apksigner.bat verify --print-certs`. These
  artifacts are not evidence of `hisab-debug-key`; do not install one for
  persistent update testing.
- `adb devices -l` found no attached physical device. No device UI, inactivity
  lock, update popup, catalogue refresh, or in-place update result is claimed.
- Next required input is a successful Codemagic `android-ui-verify` artifact
  signed with `hisab-debug-key`, plus a connected device and its model/Android
  version/checklist results. No local Gradle, emulator, APK install, production
  request, or Worker deployment was run.

### Automated APK handoff — 2026-10-07

- The Codemagic `android-ui-verify` workflow is configured to trigger on every
  push to `feat/p2-client-foundation`, cancel older queued/running builds, use
  the `posapi` group and stable `hisab-debug-key`, then publish
  `android/app/build/outputs/apk/debug/*.apk` as a build artifact.
- No manual Codemagic **Start new build** action is needed after a push. The
  routine handoff is now: wait for the successful build, download its APK, and
  install it through Android's normal package installer.
- This automation creates and publishes the APK; it cannot invent physical
  device model/version/UI results. Device acceptance remains an optional
  evidence step requiring a real device and must not be claimed automatically.

### Phase 2 verification run — 2026-10-07

- Stable APK preflight found only the private keystore at
  `C:\Users\swastika\Downloads\hisab-debug.keystore`; no Codemagic APK was
  available in the project or Downloads, so the stable signer could not be
  inspected.
- `adb devices -l` returned no attached devices. No device model, Android
  version, update popup, lock behavior, or in-place update result is claimed.
- From `worker/`, `npm run test:unit` passed **254/254** with zero failures.
- `node --check src/client-update.js && node --check src/index.js` passed.
- `codemagic.yaml` parsed successfully as YAML.
- Phase 2 verification is therefore technically green for the Worker and build
  configuration, but remains blocked on a successful stable-signed Codemagic
  artifact and a connected Android device for the manual evidence checklist.
- Free GitHub Actions Android verification run `37598192770` (workflow run
  `#18`, commit `3d6c0cb`) passed Android unit tests, debug APK assembly and
  lint. Artifact: `hisab-ui-debug-18`. It is a CI debug-signed artifact, not
  evidence of the stable `hisab-debug-key` signer or physical-device behavior.

### Phase 2 code slice — 2026-10-07

- Hardened `worker/src/client-update.js` so latest/minimum version codes accept
  only canonical non-negative decimal integers. Values such as `1.0` and `1e3`
  now disable the update manifest instead of being silently coerced.
- Applied the same strict parsing to announcement versions, so malformed values
  cannot create a false “new announcement” state.
- Hardened the HTTPS download validator to reject URL fragments, which are not
  sent to the download server and therefore cannot be part of a reliable APK
  handoff.
- Added regression cases to `worker/test/client-update.test.js`. The new tests
  failed before each implementation change and passed after it.
- Verification: `node --test test/client-update.test.js` passed **10/10**;
  `npm run test:unit` passed **257/257**; and both Worker entrypoint syntax
  checks passed.

### Phase 2 split-payment foundation — 2026-10-07

- Implemented the approved first slice of multi-payment settlement. `POST /sales`
  accepts `payments: [{ payment_mode, amount_paise }]` while preserving the
  legacy single `payment_mode` payload.
- Added `worker/migrations/0007_sale_payments.sql` with one immutable allocation
  row per sale/payment mode and a positive integer-paise check. Migration 0007
  is new and pending review/application; migration 0006 remains untouched.
- Split settlement debits each mapped account exactly once, stores `sales.payment_mode`
  as `split` for multiple modes, and keeps GST/FIFO/revenue lines unchanged.
- Input rejects unknown/duplicate modes, non-positive or unsafe amounts, mixed
  legacy/new payment fields, and allocations that do not equal the server-
  computed invoice total. Sale rows, allocations, stock, and journal lines stay
  in one atomic batch; retries remain idempotent by `client_ref`.
- Domain tests cover exact Cash/Bank debits, malformed and mismatched input,
  atomic no-write rejection, retry behavior, and a zero-net trial balance.
- Added a ledger-level safe-integer guard so direct callers cannot overflow the
  accumulated split-settlement amount before balancing.
- Verification: targeted ledger/API tests passed **25/25**; `npm run test:unit`
  passed **260/260**; Worker syntax checks passed; `git diff --check` passed.
- Local follow-up verification: `node --test test/ledger.test.js` passed **14/14**;
  `npm run test:unit` passed **261/261**; and `node --check` passed for the
  changed Worker files.
- The full HTTP `npm test` flow was not run because the existing `node_modules`
  contains the Windows `workerd` binary and cannot run Wrangler under WSL. The
  serverless and in-memory D1/API coverage passed.

### Android split-payment client — 2026-10-07

- Android checkout now offers a Split payment mode with exact decimal-to-paise
  validation for Cash, UPI, Card, Bank, and Credit allocations.
- Split allocations are stored in the offline Room sale queue through migration
  `MIGRATION_2_3`, then sent as the server `payments` array when synchronized.
  Legacy single-mode queued sales continue to send `payment_mode` unchanged.
- Added JVM coverage for exact paise parsing, unique supported modes, positive
  amounts, and exact allocation totals.
- Free GitHub Actions Android verification run `37609110948` (workflow `#20`,
  commit `96895d2`) passed Android tests, debug APK assembly, and lint. Artifact:
  `hisab-ui-debug-20`.

### Next actions

1. Verify the latest stable-signed Codemagic build and record M4/update-notice
   device results using `docs/frontend-manual-checks.md` and
   `docs/android-update-policy.md`. Use a disposable environment for posting
   scenarios; preserve pending/rejected sales during in-place APK updates.
2. Once a controlled HTTPS download location is supplied, review package/channel,
   signer and monotonically increasing version codes, then request approval for
   Worker deployment and update-variable configuration. Test announcements and
   the browser download popup before claiming the update channel is live.
3. For further product development, present a bounded next-slice plan first.
   M5 Books shells already exist; M6 server sign-in/RBAC is a separate Phase 5
   plan requiring phase, API and schema approval. Do not activate draft auth
   routes or apply migration `0006`.

### Fast startup

Run this from WSL in the repository before choosing work:

```bash
node --version
which omnirush
omnirush --version
omnirush doctor
git status --short --branch
```

Then read `AGENTS.md`, this card, and the relevant spec section. Use the local
Worker checks first:

```bash
cd worker
npm run test:unit
node --check src/<changed-file>.js
```

The full HTTP suite needs a disposable local Worker server and reviewed
migrations only. Do not apply the unfinished `worker/migrations/0006`.

### Latest verified cloud result

- GitHub Actions run `37532882883` passed Android unit tests, debug APK assembly
  and lint for implementation commit `aa1f1db`:
  https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37532882883
- Artifact: `hisab-ui-debug-15`. Downloaded APK:
  `C:\Users\swastika\Downloads\hisab-ui-debug-15\outputs\apk\debug\app-debug.apk`.
- GitHub artifacts use the CI debug signer and have no API credentials. Stable
  update-compatible debug APKs come from Codemagic `android-ui-verify`; release
  APKs come from `android-fast-verify`. Do not use a GitHub artifact to establish
  that the configured production catalogue/update endpoint works.
- Latest recorded Worker checks: `npm run test:unit` passed **254/254**;
  `node --check src/client-update.js` and `node --check src/index.js` passed.
  Full HTTP-suite verification still requires a disposable local Worker server;
  the earlier no-server baseline was **247 passed / 127 HTTP failures**.

### Current resume prompt

The full copy-paste prompt is saved in [`typescript`](typescript).

> Resume Hisab Phase 2 completion from the top Current resume card in PROGRESS.md
> and the saved prompt in typescript. Read AGENTS.md fully, then the relevant
> sections of Indian-BookKeeping-Software-Functional-Spec.md and
> docs/local-phase2-verification.md. Work at
> /mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid on feat/p2-client-foundation.
> Recheck git status and recent commits; saved HEAD is 7b010f9. Preserve all
> inherited tracked/untracked changes and offline sales.
>
> Split-payment draft preservation is cloud-verified at 71da84b: run 37673376658
> passed 70 Android tests, debug assembly and lint. Real local D1 split-payment
> acceptance passed 21/21 and the full Worker suite passed 388/388. The local
> server is stopped; Windows Node/workerd is the working runtime on this WSL1
> host. New live tests, replay docs and checkpoint changes remain uncommitted.
>
> Supplier-linked debit notes are implemented and verified. Read the supplier
> contract and the implementation evidence in PROGRESS.md. Targeted tests passed
> 6/6, Worker unit tests 267/267, the full local HTTP suite 394/394, and the
> real local-D1 split/debit-note suite 22/22. Migration 0008 is applied only to
> disposable local D1; production has not been migrated or deployed. The local
> server is stopped. Preserve inherited changes and stay on
> feat/p2-client-foundation. Choose and approve one new bounded Phase 2 slice:
> damage/loss/write-off with ITC reversal or remaining GSTR work. Do not begin
> Phase 3, M6/RBAC or shared-database multi-company support. Do not apply
> migration 0006, submit production sales, reset/stash/batch-stage inherited
> changes, or commit/push/deploy without explicit approval. Record exact checks
> and the next checkpoint in PROGRESS.md.

### Replay-ready completion rule

A session is complete only when it changes real project files, includes
meaningful tests or verification, runs the relevant checks, and records exact
evidence here. Read-only exploration or chat-only planning is not completion.
Avoid account-specific tools for routine work; use them only for an explicitly
approved push or cloud verification step.

### Android package conflict diagnosis — 2026-10-06

- The conflict is a signing mismatch between debug APKs, not a malformed APK.
  `hisab-ui-debug-7` and `hisab-ui-debug-12` both use package
  `com.hisab.pos.debug`, but their Android debug certificate SHA-256 digests
  differ (`53e34a...` versus `58f145...`). Android correctly refuses the
  update.
- Codemagic `android-ui-verify` previously did not use a stable signing key.
  Each earlier cloud debug build may therefore have received a different
  generated debug certificate.
- The registered `hisab-upload-key` is configured for `android-fast-verify`,
  which builds the persistent release package `com.hisab.pos`. Use that signed
  release workflow for updates; it is a different package from the disposable
  debug build.
- `android-ui-verify` is now configured to use a separate Codemagic identity
  named `hisab-debug-key`, with explicit `CM_DEBUG_*` variables. Upload that
  second keystore in Codemagic before starting the next debug build. Generate
  it privately with keytool using alias `hisab-debug`; keep a separate backup
  and never commit the keystore or passwords. Future Codemagic debug APKs will
  then share one stable signer.
- The stable debug keystore was generated with alias `hisab-debug`, verified as
  a non-empty file, and moved to the Windows Downloads folder for Codemagic
  upload. It is not stored in this repository.
- Do not remove `com.example.pos`. Remove an old `com.hisab.pos.debug` only for
  a disposable UI test after confirming its local data is not needed. The first
  stable-key debug build cannot update an old generated-key debug installation,
  so this is a one-time migration. The exact package/certificate inspection
  commands are recorded in `AGENTS.md`.

### Frontend follow-up — display names, parsing error, and icon — 2026-10-06

- Display-only name formatting now presents lowercase words in title case, so
  `Saikat das` is shown as `Saikat Das`. Stored catalog/legal-name values and
  sale/refund payloads are unchanged; mixed-case branding and acronyms remain
  unchanged.
- The browser report page had a JavaScript parsing error in two `forEach`
  callbacks. Both callbacks now use valid function bodies. The browser refund
  test harness also loads the shared display-name helper used by the page.
- The supplied `web/assets/media/1000354173.png` icon is used as the Android
  launcher icon and `1000354174.svg` is linked as the favicon on the till,
  admin, and reports pages.
- Package identity remains side-by-side: release `com.hisab.pos`, debug
  `com.hisab.pos.debug`, and the old `com.example.pos` package is untouched.
  Install guidance for parsing/conflicting-signature errors is recorded in
  `docs/frontend-manual-checks.md`.
- Verification: `npm run test:unit` passed **247/247**; the full
  `npm test` command passed **247** and had **127 expected HTTP failures** because
  no local Worker server was running at `127.0.0.1:18801`; JavaScript syntax
  checks, browser formatter checks, icon checks, and package/icon metadata checks
  passed. Cloud Android run `37514558241` then passed Android tests, debug APK
  assembly and lint; no local Gradle or emulator was started.

### Automatic Codemagic APK trigger — 2026-10-06

- `codemagic.yaml` workflow `android-ui-verify` now triggers automatically on
  pushes to `feat/p2-client-foundation` and cancels older queued/running builds
  when a newer push arrives.
- The GitHub repository webhook for Codemagic is already active for `push`
  events and its latest recorded response was `202 OK`.
- This configuration takes effect after `codemagic.yaml` is committed and
  pushed to the feature branch. The `posapi` variable group remains required;
  no credentials are stored in the repository.

### M4 client hardening — 2026-10-06

- The owner reports that the stable-signed APK and the Phase 2 frontend device
  checks are working. Device model, Android version and individual checklist
  results were not supplied, so this remains owner-reported evidence.
- M4 adds optimized R8/resource shrinking for release builds, an explicit
  system-trust network policy that rejects cleartext traffic, a device-credential
  inactivity lock for the shell and till, and a warning-only modified-device
  signal check. The lock preserves the underlying draft view and does not create
  an app password or change server authentication.
- The default inactivity policy is 15 minutes and is kept in one configurable
  policy class. Certificate pinning, biometric dependency, app login and root
  enforcement remain out of scope pending their separate reviewed policies.
- Android unit tests for timeout, background locking, activity reset, invalid
  timeout and warning signals were added. Cloud Android verification is required;
  no local Gradle or emulator was started.

### Private update manifest — 2026-10-06

- The next approved client slice uses private signed APK distribution rather
  than Google Play. A low-privilege `/client-update` response carries only
  version metadata, an HTTPS download URL and bounded release notes.
- Android compares the response with its compiled version, shows a user-facing
  download notice, and opens the browser. It never downloads or installs code,
  DEX/JAR/SO files or an APK itself. Native changes continue through signed
  `com.hisab.pos` releases.
- Deployment variables and the package/update boundary are documented in
  `docs/android-update-policy.md`. The website/direct-link URL can be supplied
  later through `CLIENT_UPDATE_URL` without changing the APK.
- The same manifest supports bounded plain-text announcements through
  `CLIENT_UPDATE_ANNOUNCEMENT_*`; no HTML, script, executable resource, or
  financial behavior can be supplied remotely.
- Verification: `npm run test:unit` passed **254/254**; Worker syntax checks and
  Android XML checks passed. Cloud Android run `37532882883` passed Android
  unit tests, debug APK assembly and lint for commit `aa1f1db`; verification
  artifact `hisab-ui-debug-15` was downloaded to
  `C:\Users\swastika\Downloads\hisab-ui-debug-15`. No local Gradle or emulator
  was started.

### Phase 2 frontend expansion — 2026-10-06

- Added six persisted display palettes: Hisab Navy/Teal, Ocean Blue, Forest
  Emerald, Saffron Amber, Plum Violet, and Graphite. Light, Dark, and Device
  appearance modes remain independent and all palette choices use semantic
  light/dark resources with contrast checks.
- Expanded Home with a responsive device-local snapshot card for cached items,
  sales awaiting sync, and rejected sales, including loading, empty, error, and
  accessibility states. It does not present company-wide ledger figures.
- Added a read-only Parties access shell that explains secure server sign-in is
  required and performs no party reads or writes. The Phase 6 party data,
  authentication, RBAC, tenant, and audit implementation remains separate.
- Static validation passed for 68 Android XML resources and their local
  references; the Worker unit suite remains 245/245. Cloud run `37439552422`
  passed Android compilation, unit tests, and debug APK assembly, then found
  one lint error in the new Parties dialog: `UseAppTint` requires `app:tint`
  instead of `android:tint`. Corrective commit `4165b3a` passed the complete
  Android verification run `37448010704`, including tests, debug APK assembly,
  and lint. The Codemagic Gradle 8.14.1 toolchain then identified two
  API-level lint errors for the intentional `windowLightNavigationBar` API-27
  theme attribute; commit `5b3ce0c` added explicit `NewApi` suppression to all
  seven base/palette theme items. GitHub verification run `37450015356` passed
  tests, debug APK assembly, and lint; device acceptance remains pending.

### Current Codemagic queue handoff — 2026-10-06

- Latest pushed commit is `98a0d47` (`ci: retry Codemagic Android build`). It is
  an intentionally empty CI-only commit; no application files were changed by
  the retry request.
- GitHub delivered that push to the active Codemagic webhook at
  `2026-10-06 10:50:05 UTC` with delivery `3846752681722913000`. The branch
  and commit are correct: `feat/p2-client-foundation` / `98a0d47`.
- The Codemagic build is queued before any Gradle step starts. This indicates
  free `mac_mini_m2` runner capacity/plan scheduling, not a source or lint
  failure. Do not create additional retry commits while it is queued.
- A passing equivalent cloud verification is available from GitHub run
  `37450015356`; artifact `hisab-ui-debug-11` is available for manual checks:
  https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37450015356/artifacts/11405112441
- Current options are to wait for the free M2 runner, use the already-passing
  GitHub artifact, or explicitly approve a billed Codemagic machine such as
  `linux_x2`. No billing-machine change has been made.
- Manual device acceptance remains pending. Do not submit a production sale;
  use `docs/frontend-manual-checks.md` and record device model, Android version,
  selected theme, navigation, catalogue, dashboard, Parties message, and issues.

## Session paused — 2026-10-05

The frontend batch is paused at the owner's request. Resume from this section.

- Branch: `feat/p2-client-foundation`; latest pushed commit: `fd8144a` (`docs: record frontend pause point`).
- Latest cloud run: [GitHub Actions run 37384300111](https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37384300111), head `ea2e08d`, **passed** Android unit tests, debug APK assembly and lint after removing GitHub's obsolete `cache-provider` warning.
- Previous complete cloud run: [37383624061](https://github.com/saikat212567-cell/pos-hybrid/actions/runs/37383624061), **passed** Android unit tests, debug APK assembly and lint. Artifact `hisab-ui-debug-7` was downloaded to the owner's local `Downloads` folder at `C:\Users\swastika\Downloads\hisab-ui-debug-7` and is available from GitHub for 3 days.
- Manual device acceptance is the next product action. Use `docs/frontend-manual-checks.md`; do not make a production sale during UI checks. Record device model, Android version, theme and any issue.
- Cloud configuration fix: `codemagic.yaml` no longer references the unavailable `github` variable group. GitHub Release publishing is skipped safely if `GH_TOKEN` is not configured; APK artifacts remain available. The Codemagic manual workflow still uses the existing `posapi` group.
- No Robolectric dependency was added. No further local Gradle build or emulator should be started; use GitHub Actions/Codemagic for heavy Android verification.
- The working tree still contains inherited unrelated tracked/untracked differences listed by `git status`; preserve them and do not use `git add .`, reset, stash, migration `0006`, or broad cleanup.

### Resume prompt

Paste this in the next session:

> Resume Hisab frontend work from the `Session paused — 2026-10-05` section at the top of `PROGRESS.md`. Read `AGENTS.md`, `PROGRESS.md`, `RESUME-HERE.md`, and `Indian-BookKeeping-Software-Functional-Spec.md`. Stay on `feat/p2-client-foundation`; do not use local Gradle/emulator, `git add .`, reset, stash, migration 0006, production sale, or push to main. The latest cloud run 37384300111 already passed; guide me through installing the debug APK from the latest successful artifact and performing `docs/frontend-manual-checks.md`. Only after my manual results, plan the next approved frontend slice. Preserve the Navi fonts, Hisab navy/teal light/dark theme, ledger-first boundaries, truthful secure-sign-in states, and update `PROGRESS.md` with actual evidence.

## Combined frontend checkpoint — implementation ready for cloud verification

The owner requested **everything in one update**, chose installing the APK and manually checking the UI, and approved the feature-branch commit/push in that context. No Robolectric or new application/test dependency is added. Heavy Android build/test/lint work now runs in the cloud. The owner requested `gh auth login -h github.com` and completed browser sign-in; Windows GitHub CLI authentication now passes, and the repository is confirmed public.

### Implemented in the combined Phase 2 frontend batch

- **M1 — workspace navigation:** `ShellActivity` is the launcher; Home / Sell / Stock / Books / More use phone bottom navigation and a tablet rail. Sell opens the existing full-screen till. Saved destination is authoritative across recreation; navigation view state is disabled to prevent a competing restoration, and fragment selection completes synchronously before Back/save observes it.
- **M2 — device dashboard:** Home reads the existing Room cache/queue queries in one read transaction and shows cached-item, pending-sale and rejected-sale counts with loading/error states. It refreshes when returning to Home and explicitly distinguishes device information from company-wide ledger balances/collections.
- **M3 — cached catalogue:** Stock uses a recyclable list, name/code/barcode/HSN-SAC search, All/Goods/Services/Out of stock filters, saved-price/quantity metadata dialogs and empty/error states. Services and unknown goods quantities are distinguished. Prices are displayed with fixed-scale `BigDecimal` conversion from stored integer paise. This screen never writes stock/prices or calls admin stock/report APIs.
- **M5 — accounting UI preparation:** Books groups financial reports, invoice/document workspaces and GSTR entries; each explains the secure server sign-in boundary. Purchases, credit-note posting and report data are not connected. No admin credential or financial figure is fabricated.
- Existing Navi native fonts, navy/teal Light / Dark / Device themes, cart-preserving till, application identity/version and screenshot/backup boundaries are retained. Shared Material surfaces/container text now resolve through the semantic palette, including correct dark-theme contrast for secondary content. The temporary Hisab wordmark remains until the owner supplies the logo.

### Cloud build and manual verification

- `.github/workflows/android-verify.yml` now targets this feature branch using the existing standard Ubuntu runner, runs `gradle :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon`, and retains an APK/test/lint artifact for **3 days**. GitHub build has no API credentials and makes no production API calls.
- `codemagic.yaml` adds a **manual** `android-ui-verify` workflow using `mac_mini_m2`, existing Gradle cache and the existing secure `posapi` group, producing a debug APK plus reports. Use the individual plan's remaining free M2 allowance. Signed builds retain the existing `android-fast-verify` workflow/signing identity.
- Codemagic validation reported an unknown `github` variable group in the existing signed workflow. The group reference is now removed; tag publishing proceeds only when an externally configured `GH_TOKEN` is available and otherwise retains the signed APK as a Codemagic artifact. No token was added to source or the APK.
- `docs/frontend-manual-checks.md` explains both APK paths and the owner acceptance checklist. Actual Activity lifecycle, visual accessibility, authenticated refresh and physical-device checks are owner-manual verification, not claimed from JVM compilation.

**Checks run before cloud verification:** resource/string/manifest/CI validation passed for **43 XML files** and both YAML configurations. `npm run test:unit` from `worker/` passed **245/245** again. The inherited full Worker baseline remains **245 passed / 127 HTTP failures** without a local server. Cloud run `37382425510` compiled and assembled the debug APK and executed unit tests, but failed at lint with two API-level errors for `windowLightNavigationBar`; the fix is included in this corrective commit. No further local Android build or emulator was started after the owner's cloud instruction.

**Current progress:** foundation + M1 + M2 + M3 + M5 are implemented (**5 of 7 code slices**). Corrective cloud run `37383624061` passed Android unit tests, debug APK assembly and lint; its artifact is `hisab-ui-debug-7` and is available from the run for 3 days. Manual device acceptance remains pending. This is frontend milestone progress, not full-spec or security completion. M4 full client hardening and M6 server sign-in/RBAC remain separately scoped later-phase work. Existing CA questions on GST-adjusted credit notes and damage/ITC remain open. No backend, new query, posting, tax, numbering, schema, migration, credentials-in-source or deployment change is included.

## Earlier execution checkpoint — M1a verified; remaining Android verification moves to cloud

The owner approved **M1a/M1b** through the milestone approval prompt. M1a is implemented and verified. During the proposed lifecycle-test dependency discussion, the owner requested **free, fast cloud verification** because the PC cannot handle heavy Android builds. Do not start further local Gradle builds or emulators.

### Completed in this session: M1a resource readiness

- Added the missing navigation, quick-action, Stock, Books, connection-setup and About text to `android/app/src/main/res/values/strings.xml`, completing the inherited shell's resource references.
- Books explicitly says server-side accountant sign-in is not connected. Stock says the catalogue browser is a later milestone. API setup text describes build configuration, not a verified live connection. No financial figures were invented.
- Retained the uploaded Navi native fonts and the existing navy/teal light/dark styles and temporary Hisab wordmark. No logo asset was created.
- Reproduced the missing-resource failure before the resource fix. A native `Start-Process` invocation with file-backed stdout/stderr resolved the Windows/WSL console-handle issue without changing Windows execution policy.
- Android `:app:testDebugUnitTest :app:assembleDebug -PbuildOut=C:/Users/swastika/tools/pos-build --console=plain --no-daemon` then finished **BUILD SUCCESSFUL in 3m 33s**. Result XML reports **39 tests, 0 failures/errors**: 34 totals, 2 theme, 3 destination tests. This verifies resource linking, compilation, existing unit behavior and APK assembly; it does not verify live Activity navigation/recreation or device appearance.

| Check | Actual result |
|---|---|
| Resource failure reproduction using the native file-backed Gradle process | `:app:processDebugResources` failed with missing `home_quick_actions` and `nav_*` strings, before the source fix |
| Android unit tests and debug assembly after the M1a fix | **Passed**, 39 tests and debug APK assembly; logs `/tmp/omnirush/hisab-m1a.stdout.log` and `.stderr.log` |
| Worker unit baseline | **245 passed, 0 failed** |
| Full Worker baseline against localhost | **245 passed, 127 failed** because the local HTTP server is absent |
| Activity lifecycle/device checks | Not run; no emulator is installed. An `adb devices -l` probe timed out. |
| Lint and final Android verification | Pending cloud execution per owner instruction |

### Cloud direction and remaining decisions

- Existing `codemagic.yaml` already uses **`mac_mini_m2`** and caches Gradle. Official pricing checked this session: the individual plan includes **500 free M2 build minutes/month**; use remains free within that allowance. Do not switch to paid Linux X2, M4 or app-preview runners. Actual queue/build times have not been measured for this new shell.
- Existing `.github/workflows/android-verify.yml` is another standard-runner option. GitHub documents standard public-repository runner usage as free; this workflow currently targets the older refund branch rather than `feat/p2-client-foundation`. No workflow change or cloud run has happened here.
- Recommended next verification setup: a bounded debug-only Codemagic job using the existing M2 cache, running `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`. Keep the signed-release workflow for owner device builds. A separate job avoids requiring signing/API secrets merely to validate shell presentation.
- Robolectric was proposed as a **test-only** dependency for meaningful Activity recreation/navigation tests on a cloud JVM. **Dependency approval was not received**, so it has not been added. The owner answered with cloud/speed requirements, not dependency approval.
- **Push approval was not received.** The owner answered the cloud/push prompt with a request for a free, fast service. Do not interpret this as permission to commit or push. `gh` is unavailable in this Linux shell; Codemagic UI/manual triggering remains an owner-side option.
- Next: confirm cloud test setup and explicit push permission, run failing lifecycle tests in the cloud, complete M1b launcher/navigation restoration, rerun tests/build/lint there, and update this tracker with actual cloud evidence.

**Progress:** the design/till foundation is complete; M1a is complete within the second frontend milestone; M1b is pending. **1 of 7 implementation milestones is fully complete (~15% by milestone count)**. No new commit, push, cloud execution, deployment, dependency or accounting/tax change occurred in this session.

## Frontend client request recheck — 2026-10-05

Read `AGENTS.md`, this tracker, `RESUME-HERE.md`, and the actual root specification, `Indian-BookKeeping-Software-Functional-Spec.md`. `docs/SPEC.md` is absent. Native Android remains the selected client; active specification scope remains **Phase 2**. The owner's request is professional UI/UX, uploaded fonts, light/dark themes, staged backend integration, security per the specification, and progress updates. **Ask before pushing** remains required.

### Actual completion and inherited draft

- The Navi typography, navy/teal palettes, Light / Dark / Use device setting selector, and till redesign are already **locally committed** in `96a5865`. This corrects the earlier uncommitted status below; the current feature branch has no upstream.
- The working tree contains an inherited **untracked app-shell draft**: `ui/shell/`, phone/tablet shell layouts, navigation menu, shared cards/rows/empty states, styles, icons, and `ShellDestinationTest.kt`. It has not been completed or counted as a verified milestone.
- The draft references missing resources in `res/values/strings.xml`, and `ShellActivity` is not declared in the manifest; `MainActivity` is still the launcher. Selection restoration across recreation also needs review. Preserve and continue this work only under the approved bounded plan.
- Other tracked differences have no substantive changes in `git diff --ignore-space-at-eol --stat`. Preserve inherited line endings, assets, private/local artifacts, and the inactive migration `0006`; do not batch-stage.

### Current-session baseline

| Exact command | Actual result |
|---|---|
| `npm run test:unit` from `worker/` | **245 passed, 0 failed** |
| `POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test` from `worker/` | **245 passed, 127 failed**; HTTP tests cannot reach the local server. Key error: `No server at http://127.0.0.1:18801`. No production calls. |
| Windows Gradle 8.9 via PowerShell: `:app:testDebugUnitTest :app:assembleDebug -PbuildOut=C:/Users/swastika/tools/pos-build --console=plain --no-daemon` from `android/` | **Blocked before compilation:** `Could not determine if Stdout is a console: could not get handle file information (errno 1)`. This is current toolchain evidence, not an Android source pass. |

At the initial discovery checkpoint, only this tracker was updated. The subsequently approved M1a implementation and verification are recorded above. Historical Android build passes do not verify the inherited shell draft.

### Bounded frontend plan — M1a/M1b approved; cloud/dependency/push decisions pending

**Goal:** complete the inherited native app shell with Home / Sell / Stock / Books / More, phone bottom navigation, tablet rail, shared Navi-styled components, and working theme settings. Use the temporary Hisab text wordmark until the owner provides the logo.

**Phase / specification:** Phase 2 presentation; §§3.1, 3.3, 5–8, 9.3, 10.1–10.2, 13. No journal entries are posted by the shell.

Split implementation into independently verifiable slices:

1. **M1a — shell resource readiness (complete):** complete `res/values/strings.xml`, review the inherited shared layouts/styles, resolve confirmed compilation/resource issues, and run Android unit tests/debug assembly. Verified above.
2. **M1b — navigation activation:** register the shell in `AndroidManifest.xml`; complete `ui/shell/ShellActivity.kt` restoration/back navigation with targeted navigation tests. Verify Sell opens the existing till, theme changes retain the selected destination, and phone/tablet navigation remains consistent.
3. **M2 — local dashboard:** add separately approved read-only device/queue information with explicit scope, loading/empty/error states, and pending/rejected distinctions. Device data must not be presented as company-wide ledger balances or confirmed payment collection.
4. **M3 — items and stock:** separately approve a read-only cached-catalog browser with search, goods/service distinction and cache provenance. This is not ledger-valued stock reporting.
5. **M4/M5 — security and accounting surfaces:** separately approve Phase 2 report/purchase/credit-note UI preparation and appropriate client hardening. Authentication, RBAC, MFA, encrypted financial storage, biometric dependency, pinning policy and full Phase 5/6 security require their own reviewed plans and phase approval.

**Acceptance for M1:** resources compile; launcher registration is correct; navigation and theme restoration are tested; both responsive layouts use the supplied Navi fonts and semantic light/dark colours; books clearly indicate that secure server sign-in is not connected; no fabricated financial figures or security claims; progress evidence records actual commands and device checks separately.

**Assumptions / risks:** native Android and the existing navy/teal direction remain selected; owner has font embedding rights; device/emulator verification is still needed. The Windows/WSL build bridge was resolved for M1a, but future heavy Android verification must use cloud runners per owner instruction. The inherited compiled till token and plaintext offline Room queue do not meet the full §10 security requirements. The existing GST credit-note and damage/ITC compliance questions remain open; this UI plan makes no new tax-policy decision.

**Decision needed:** M1a/M1b are approved. Confirm the cloud test setup, any test-only dependency, and explicit commit/push permission. Later-phase functional features and full security implementation need separate phase approval.

## Frontend client milestone tracker — 2026-10-05

Owner reports the theme/till slice works on device (owner-reported; not independently verified here) and requests the full client app per the spec. Split into milestones per AGENTS.md §7. The execution checkpoint above records this session's M1a source change and supersedes earlier working-tree/commit assumptions.

| Milestone | Scope | Status |
|---|---|---|
| Native design foundation + till redesign | Navi fonts, navy/teal light/dark, theme selector, till UI | **Locally committed in `96a5865`** |
| M0 | Local commit of the slice above (no push) | Complete (`96a5865`); push permission pending |
| M1 | App shell: bottom nav (Home · Sell · Stock · Books · More), tablet rail, shared components | M1a resources/build verified; M1b launcher/navigation pending cloud testing; inherited draft remains untracked |
| M2 | Home dashboard using on-device data only | Not started |
| M3 | Stock & Items read-only views from cached catalogue | Not started |
| M4 | Client hardening: R8, network security config, inactivity lock, root warning | Not started |
| M5 | Books/Reports/GSTR/Purchases/Credit-note UI shells ("secure sign-in required") | Not started |
| M6 | Server sign-in + RBAC (Phase 5, separate approval) to connect M5 | Not started |

Approximate client progress against this plan: **1 of 7 implementation slices complete (~15%)**; M0 is a commit checkpoint, not another feature slice. The foundation is locally committed; the shell draft is not counted as complete. This is milestone-count progress, not completion of the full specification or security certification.

**Earlier foundation-only verification (recorded before this recheck):** `cd worker && npm run test:unit` → **245 passed, 0 failed**. Windows Gradle 8.9 `:app:testDebugUnitTest :app:assembleDebug -PbuildOut=C:/Users/swastika/tools/pos-build --console=plain --no-daemon` → **BUILD SUCCESSFUL** (4m 39s), run from a PowerShell session. The newer M1a verification is recorded in the current execution checkpoint above.

**Decisions pending:** confirm cloud testing and any test-only dependency; review later-phase/security scope and any `androidx.biometric` dependency before implementation; confirm a pinning/rotation policy for the deployed domain; approve any commit/push. M1a/M1b approval and the existing M0 commit are recorded above. Admin-only routes stay out of the APK; no admin token will be embedded.

## Historical foundation implementation — 2026-10-04 (subsequently committed in `96a5865`)

The first bounded native Android client foundation is implemented locally, with no commit or push. The active Phase 2 scope is the till presentation only; later-phase reports, party workflows, AI, RBAC/MFA and tax-policy changes remain deferred.

### Completed in this slice

- Added the Hisab display foundation under `android/app/src/main/res/`: semantic navy/teal light and dark palettes, Material 3 theme resources, 48dp touch targets, rounded panels, responsive catalog/cart layout, and the uploaded Navi native font resources.
- Added a persisted Light / Dark / Use device setting selector in `ui/ThemeManager.kt` and `ui/ThemeDialog.kt`. An Activity recreation preserves the cart's product snapshot, paise prices, GST metadata, pricing mode, registration mode and round-off setting; it does not silently reprice an active sale.
- Redesigned the active till presentation without changing the existing API contract or ledger flow: search/scanner entry, catalog cache, product tiles, cart quantity controls, payment selection, charge, print and share remain available.
- Separated connection state from the local sales queue. The UI now distinguishes unconfigured API, authentication/access rejection, unavailable server with cached catalog, refreshed catalog, pending queue and rejected sales.
- Added client boundaries appropriate to this screen: `FLAG_SECURE` blocks OS screenshots/screen recording, app backup is disabled, no new credential storage or external font/CDN dependency was introduced, and no admin/report/refund route is exposed from the till.

### Verification for this slice

| Command | Result |
|---|---|
| `cd worker && npm run test:unit` | **245 passed, 0 failed** |
| Windows Gradle 8.9: `:app:testDebugUnitTest :app:assembleDebug -PbuildOut=C:/Users/swastika/tools/pos-build --console=plain --no-daemon` | **BUILD SUCCESSFUL**; Android unit tests and debug APK assembly passed |
| Debug artifact | `/mnt/c/Users/swastika/tools/pos-build/app/outputs/apk/debug/app-debug.apk` produced; device installation and authenticated API flow not run |
| Resource XML parse and supplied native font signatures | **Passed** |

The Android build is compile/test evidence only. No physical device or emulator is available in this shell, no production test sale was made, and no production API call was made from this session. Do not treat the banking-style presentation as banking-grade security certification; the inherited compiled till-token model remains a known limitation.

## Current Handoff — Read This First

### Native Android Priority — Selected; first frontend foundation implemented

The owner has selected **native Android first**, not web: Hisab, release package
`com.hisab.pos`, supplied Navi fonts, professional banking-style presentation,
light/dark themes, the deployed backend, and the existing Android/versioning
structure. This supersedes the web-first recommendation and client-choice question
below. No web preview should be built for this request. Keep the existing instruction
to **ask before pushing**.

**Discovery:** active scope remains spec Phase 2; relevant sections are §§3.1,
3.3, 5, 6, 8, 9.3 (requested presentation only), 10.1–10.2 (security boundaries),
and 13 in `Indian-BookKeeping-Software-Functional-Spec.md`. `docs/SPEC.md` is
absent. Branch is `feat/p2-client-foundation`. Existing tracked differences other
than this tracker are line-ending-only (`git diff --ignore-space-at-eol --stat`);
preserve all inherited/untracked work.

- Native stack is Kotlin, XML/Material 3, ViewBinding, Room, WorkManager and
  OkHttp. Retain it; no Compose, WebView shell, or new application scaffold.
- Release application ID is already `com.hisab.pos`; debug uses
  `com.hisab.pos.debug`. Internal source/Room namespace remains `com.example.pos`;
  do not rename it or disturb the old installed POS app/data for visual branding.
- `android/version.json` already drives Gradle: `1.0.0`, code `1`. Keep it as the
  only version source; do not make an arbitrary release bump during discovery.
- Existing `PosApi` uses `/items`, `/shop`, `/sales`, and bill reprints with
  build-injected `API_BASE`/`API_TOKEN`. Reuse the deployed URL
  `https://pos-api.saikat212567.workers.dev` and secure Codemagic `posapi` group.
  Never embed an admin token or grant the till access to admin reports/refunds.
- The supplied Navi assets are now loaded as native Android TTF resources under
  `android/app/src/main/res/font/`; their signatures were checked and no external
  font dependency was added. Font embedding rights remain an owner-provided
  assumption.
- Connection state and sales-sync state are now separate UI fields. The API
  contract, deployed endpoint and secure build injection remain unchanged.
- Theme changes preserve the live cart's pricing snapshot during Activity
  recreation. Existing sale queue/idempotency and server-side numbering remain
  unchanged.

**Next bounded implementation sequence:**

1. **Native design foundation — complete:** theme fallback tests, native Navi
   resources, semantic light/dark palettes, Material styles, persisted display
   preference and lifecycle-safe application.
2. **Till presentation — complete:** responsive catalog/cart cards, temporary Hisab
   wordmark, navy/teal styling, accessible contrast, 48dp controls, truthful state
   messaging and existing sales/print/share flow preservation.
3. **API readiness and device verification — next:** install the debug APK on an
   approved emulator/device, run an authenticated catalog refresh and offline/pending/
   rejected sale flow, then use the existing Hisab signing workflow when credentials
   and the owner-provided logo are ready. No production test sale without approval.

**Acceptance:** native Hisab identity/versioning unchanged; Navi really loaded
rather than silently substituted; light/dark/system survive relaunch without losing
an in-progress cart when switched; readable, usable till at phone widths; real API
catalogue/settings with explicit error and cached-data states; no invented financial
or security claims. Device/authenticated checks must be reported separately from
compilation. No production test sale without separate approval.

**Out of scope:** web changes, posting/tax/numbering/schema changes, migration 0006,
new refund/report permissions, RBAC/MFA/biometric hardening, deployment, signing-key
creation/rotation, or dependency additions without approval. Banking-style UI does
not certify banking-grade security: legacy APK till tokens remain extractable.
Existing CA questions on GST-adjusted credit notes and damage/ITC stay open/disabled.

**Baseline in this Android discovery pass:**

| Command | Result |
|---|---|
| `cd worker && npm run test:unit` | **245 passed, 0 failed** |
| `cd worker && POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test` | **245 passed, 127 failed**; local HTTP tests report `fetch failed`, no production calls |
| `cd android && gradle test assembleDebug --no-daemon` | Blocked: `gradle: command not found` in the Linux shell |

**Latest request recheck:** native Android remains the selected client. On
`feat/p2-client-foundation`, `npm run test:unit` again passed **245/245**; the
localhost-only full command above again returned **245 passed, 127 failed**.
A direct fetch probe of `http://127.0.0.1:18801` reported `fetch failed`,
`ECONNREFUSED`. No production API calls were made. Font signatures and the absence
of Linux `fontTools`, `brotli` and `woff2_decompress` were reconfirmed.

Windows JDK 17, Gradle 8.9 and Android SDK exist under
`C:\Users\swastika\tools`; the prior direct Windows `java.exe -version` passed.
The PowerShell bridge now reaches Gradle but stops before compilation with:
`Could not determine if Stdout is a console: could not get handle file information (errno 1)`.
The same error occurred with `--console=plain`; stopped after those two attempts.
This points to the Windows/WSL process-output bridge rather than an established
Android source failure. A native Windows terminal run is the next toolchain check;
old cloud results are not a current build pass.

Exact Windows baseline invocation from this Linux shell (retried once with
`--console=plain` appended before `; exit`):

```bash
powershell.exe -NoProfile -NonInteractive -Command '$env:JAVA_HOME = "C:\Users\swastika\tools\jdk-17.0.20.1+1"; $env:ANDROID_HOME = "C:\Users\swastika\tools\android-sdk"; Set-Location -LiteralPath "C:\Users\swastika\OneDrive\Desktop\pos-hybrid\android"; & "C:\Users\swastika\tools\gradle-8.9\bin\gradle.bat" test assembleDebug "-PbuildOut=C:/Users/swastika/tools/pos-build" --no-daemon; exit $LASTEXITCODE'
```

No dependency installation, credential access, deployment, migration or push has
occurred in this pass. The local Android UI slice above is implemented and verified;
inherited working-tree changes remain preserved and uncommitted. Device/authenticated
API verification, owner logo placement and signing remain next. Do not push without
asking the owner.

### Previous Web Proposal — Superseded by Native Android Selection (2026-10-03)

- Owner reports the existing app is working and requests a professional client UI,
  light/dark themes, the uploaded fonts, later backend integration for complex
  features, and progress tracking. Logo will follow. **Ask before pushing**;
  no commit, push, deployment, credential change, or migration was performed.
- Read `AGENTS.md`, this tracker, the current `RESUME-HERE.md` checkpoint, and the
  relevant actual spec sections in `Indian-BookKeeping-Software-Functional-Spec.md`.
  `docs/SPEC.md` does not exist. Active scope remains **spec Phase 2**; historical
  roadmap percentages below are not new verification or permission to skip phases.
- Existing clients are plain HTML/CSS/JavaScript in `web/` and native Android in
  `android/`. Confirm **responsive web first or native Android first** before
  implementation. Recommended first milestone is a separate web preview so the
  working till/admin/report pages remain unchanged. No framework/dependency change
  is proposed.
- Found valid WOFF2 files in `web/assets/fonts/` and `android/assets/fonts/`:
  `Navi_Headline_Regular (1).woff2`, `Navi_Body_Regular.woff2`, and
  `Navi_Body_DemiBold.woff2`. The owner now explicitly requests using these fonts.
  Web can self-host them; native Android needs suitable TTF/OTF assets rather than
  assuming these WOFF2 files are usable native font resources. Font redistribution
  rights are assumed to be held by the owner, not independently verified.
- Proposed visual direction: deep navy, teal accents, off-white light surfaces,
  slate dark surfaces, readable tabular amounts, keyboard focus and mobile layouts.
  Use a temporary **Hisab** text wordmark; do not invent a permanent logo.

**Proposed first milestone — not implemented or approved yet:**

1. Add failing client tests for theme selection, storage-unavailable fallback,
   accessible navigation, and truthful disconnected states.
2. Add `web/client.html`, `web/client.css`, and `web/client.js`: responsive
   application shell, overview/shortcuts to existing Phase 1/2 surfaces, locally
   hosted Navi typography, and light/dark/system selection. No invented balances,
   successful-posting messages, working-login claims, or new financial writes.
3. Use `worker/test/web-client.test.js` with the existing Node test tools; include
   it in the existing package test scripts when implementing. Verify desktop/mobile,
   keyboard use and both colour themes; update this tracker with actual results.

**Security and phase boundaries:**

- New preview: no embedded credentials, external font/CDN dependency, financial
  data persistence, or production API calls. Persist only the non-sensitive theme
  preference; apply CSP and safe rendering appropriate to the preview.
- UI controls are not authorization. Server login, MFA, session revocation,
  tenant/RBAC enforcement, encryption, audit hardening and VAPT require separately
  approved Phase 5/6 work. Current legacy tokens are not banking-standard security.
  Do not activate draft migration `0006` or promise production security certification.
- Backend integration and redesign of existing workflows follow as separately
  reviewed milestones. No posting, numbering, tax, schema or public API changes
  are included in the first milestone. Later-phase service/party/AI functionality
  remains deferred, not simulated as completed features.
- Existing CA questions on GST-adjusted credit notes and damage/ITC remain open;
  those actions remain disabled. No new tax assumption was made.

**Current-session baseline (re-run on 2026-10-03; before any UI changes):**

| Command | Actual result |
|---|---|
| `cd worker && npm run test:unit` | **245 passed, 0 failed** |
| `cd worker && npm exec --no -- wrangler --version` | Failed: installed `@cloudflare/workerd-windows-64`, but this Linux session needs `@cloudflare/workerd-linux-64` |
| `cd worker && POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test` | **245 passed, 127 failed**; HTTP baseline unavailable without the local Worker. A preceding TCP probe confirmed `ECONNREFUSED` on this port. No production calls. |
| Lint / format / type-check scripts | Not configured in `worker/package.json` |

No dependency reinstall was attempted; use the existing Windows toolchain or
approve an isolated Linux test setup before the full integration verification.
No test servers were started in this verification pass. Existing tracked differences
were inspected with `git diff --ignore-space-at-eol --stat`: only the inherited
`PROGRESS.md` update had substantive differences; other tracked differences were
line-ending-only. Unrelated changes, untracked drafts and private/local artifacts
were preserved.

**Acceptance criteria for the proposed first milestone:**

- The separate `web/client.html` preview works at desktop and mobile widths without
  page-level horizontal overflow; the existing working client pages are unchanged.
- Light, dark and system themes work, survive reload when storage is available,
  and remain usable when storage is blocked. Only the theme preference is persisted.
- The three uploaded Navi fonts load locally, with readable fallback fonts, visible
  keyboard focus, labelled controls and accessible navigation. Use the temporary
  Hisab text wordmark until the owner supplies the logo.
- Overview and workflow shortcuts distinguish existing legacy pages from disconnected
  new UI. No fabricated balances, posting confirmations, authentication or security badges.
- The preview makes no production API calls, accepts no secrets and performs no
  financial writes. No posting, tax, numbering, schema, dependency or API changes.
- Client regression tests run through the existing Node test tooling. Browser checks
  must be recorded separately; unit tests alone do not establish visual accessibility.

**Plan scope:** spec Phase 2, referencing §§3.1–3.6, 5–8, 9.3 (requested presentation),
10.1–10.2 (security boundaries), and 13. New UI files: `web/client.html`,
`web/client.css`, `web/client.js`; tests: `worker/test/web-client.test.js`;
test-script wiring: `worker/package.json`; evidence: this tracker. Start with failing
client tests, implement the isolated shell/theme, then verify and record actual
results. Existing uploaded fonts are reused, not converted or replaced. Font usage
rights remain an owner-provided assumption. Full spec implementation is not one
milestone; service/party/AI features and full security hardening remain deferred.

**Progress for this frontend request:** discovery, plan and baseline recheck complete;
**0 implementation milestones complete**. Only this tracker changed in this pass;
no commit, push, deployment, migration or credential change. Next decision: approve
the responsive web-first milestone above, or select native Android first (which
needs suitable native font assets). `AGENTS.md` requires approval before this
multi-file implementation. Do not push without asking the owner.

### API Connection — Verified; APK Rebuild Pending

- Current Worker is deployed at `https://pos-api.saikat212567.workers.dev`,
  version `ce03d335-655f-4e2f-bd11-4b6228efbe8a`.
- The user explicitly approved production migrations `0002`–`0005`. They were
  applied using a temporary Wrangler allowlist (`migrations_pattern:
  migrations/000[2-5]_*.sql`); that filter was removed immediately afterward.
  Remote migration list now shows only `0006_user_rbac_audit.sql` pending.
- Migration `0006` remains an unreviewed Phase 5 draft with placeholder owner
  credentials. Never apply it or run default migration apply while it is present.
- Production D1 now has 10 products and 0 sales. The original 8 items remain,
  with two services seeded by `0002`. Current product schema includes catalog,
  tax, item code, image-key and active fields.
- R2 `pos-images` exists in account `d5012374c363cd6c6c537da611edd9ff`,
  Standard/APAC, currently empty (0 objects / 0 B). Worker binds D1 `pos` and R2
  `pos-images`.
- `wrangler secret list` confirms `POS_TOKEN` and `POS_ADMIN_TOKEN` exist;
  values were never read. Unauthenticated GET `/items` returns expected HTTP 401.
- The owner rotated `POS_TOKEN` and locally verified authenticated `/items`
  returns HTTP 200 plus catalog JSON. The response contains products; a prior
  PowerShell count of `1` was a parsing/counting issue, not an empty API catalog.
- Codemagic `API_TOKEN` must now be updated to the new `POS_TOKEN`, then rebuild
  `android-fast-verify`; the installed APK still has whichever token was present
  at build time. `API_BASE` remains the deployed Worker URL.
- Admin-token rotation was requested, but completion is not confirmed. If not
  rotated yet, handle `POS_ADMIN_TOKEN` separately and store it securely; never
  add it to Codemagic or the Android APK.
- Owner-side PowerShell check (prompts without echoing the token; never paste it
  into chat):
  ```powershell
  $secure = Read-Host "Enter POS_TOKEN" -AsSecureString
  $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
  try {
      $t = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
      $r = Invoke-WebRequest -Uri "https://pos-api.saikat212567.workers.dev/items" -Headers @{ Authorization = "Bearer $t" } -UseBasicParsing
      $items = @($r.Content | ConvertFrom-Json)
      "HTTP STATUS: $($r.StatusCode)"
      "ITEM COUNT: $($items.Count)"
  } catch {
      if ($_.Exception.Response) { "HTTP STATUS: $([int]$_.Exception.Response.StatusCode)" }
      else { "CONNECTION ERROR: $($_.Exception.Message)" }
  } finally {
      [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
      Remove-Variable t -ErrorAction SilentlyContinue
  }
  ```
- API code and schema are deployed. Do not repeat token, bucket, migration or
  deploy setup unless the authenticated check fails.

### Android Package Versioning / Signing

- User chose the side-by-side path and named the new app **Hisab**; do not
  modify the existing `com.example.pos` install or its local data.
- New package identity is `com.hisab.pos`, visible label `Hisab`, version
  `1.0.0` / code `1`. `android/version.json` drives Gradle versioning. Debug
  builds use `com.hisab.pos.debug`; signed release builds use `com.hisab.pos`.
- The old POS signer was unrecoverable. The new Hisab package needs a new
  permanent keystore that the user creates and uploads to Codemagic as reference
  `hisab-upload-key`; future Hisab releases must reuse it. This new certificate
  intentionally will not match the old POS app's certificate.
- Codemagic's `android-fast-verify` is configured to require that identity and
  build/test `assembleRelease`, reporting the Hisab certificate. It is manual
  only until user uploads the key. No signed Hisab APK has been produced yet.
- GitHub Android run `37124271350` passed tests and `assembleDebug` for commit
  `8ad0790` (debug package `com.hisab.pos.debug`). This verifies compilation only;
  it does not sign a release APK or publish an artifact. Codemagic's signed
  release workflow remains manual and requires the user's uploaded key.
- The unrelated `SankarTeaShop.apk` and `sts-permanent.keystore` are excluded.
- Historical inspection: old `app-debug.apk` was `com.example.pos`, version
  1.0/code 1; two old debug APKs had inconsistent signatures. Do not install any
  of them as an update to the old app.

### What Is Done

- Phase 2 refund/reversal foundation is implemented and tested.
- Atomic `POST /credit-notes` creation is implemented in
  `worker/src/index.js` as `recordCreditNoteAtomic()`.
- Credit-note creation uses one D1 batch for numbering, document rows, return
  counters, stock restoration, allocation evidence, and the balanced voucher.
- Credit-note retries are idempotent through `client_ref`; partial refunds
  conserve invoice totals, round-off, and FIFO cost; stale plans roll back the
  entire batch.
- Legacy till/admin authorization and report HTTP adapters are repaired and
  covered by regression tests.
- The staged till Stock/Ledger/Refund panels were removed because they used a
  till credential for admin-only routes and sent an incompatible refund payload.
  Existing `admin.html` and `reports.html` remain the supported admin surfaces.
- Project guidance and this handoff were previously committed in `45222ce`.
- Admin-only commercial refund flow is now implemented in `web/admin.html` and
  `web/admin.js`. It loads numeric sale-line IDs and returnable counters through
  `/admin/sales/:ref`, freezes the request body and `client_ref` across unknown
  result retries, prevents duplicate clicks, invalidates stale sale selections,
  and requires explicit confirmation before posting.
- The writer now validates normalized calendar dates in IST, conserves cumulative
  invoice round-off across partial notes, and aborts stale invoice totals even
  when concurrent notes affect different lines.
- The catalog table is horizontally scrollable within its card on narrow screens;
  mobile browser verification had found the table made the whole admin page
  overflow horizontally.

### Verified Results

| Command | Result |
|---|---|
| `cd worker && npm run test:unit` | **244 passed, 0 failed** |
| Latest unit suite after optional R2 handling | **245 passed, 0 failed** |
| `node --test test/api-recovery.test.js` | **14 passed, 0 failed** |
| Full `npm test` against disposable Wrangler/D1 using migrations `0001`–`0005` only | **371 passed, 0 failed** |
| Production D1 migration status | `0002`–`0005` applied with temporary allowlist; `0006` is the only pending migration |
| Production D1 row counts | 10 products, 0 sales |
| Production Worker deploy | Success, version `ce03d335-655f-4e2f-bd11-4b6228efbe8a`; D1 and R2 bindings confirmed |
| Production API checks | No-token `/items` returns expected 401; owner's new till token returns HTTP 200 and catalog JSON |
| Tabbit end-to-end admin refund flow | Created isolated test item/stock/sale, loaded sale, submitted 1-of-2 commercial return; UI showed `CN/26-27/0001` |
| Disposable D1 post-check | Credit note 300 paise; tax adjustment 0; original-lot return; COGS reversed 500 paise; returned stock qty 1 / cost 500; credit-note voucher Dr=Cr=800 paise |
| Till credential authorization | `GET /admin/sales/:ref` and `POST /credit-notes` each returned 401 with till token |
| Tabbit desktop/mobile widths | At 1440px desktop, no horizontal overflow. At 390px mobile, document width 375px; catalog table scrolls in its 319px container (table content width 549px) |
| `node --check src/index.js` plus `node --check` new tests | Passed in prior implementation verification; no JS source changed in this responsive fix |
| `git diff --cached --check` before commit | Passed |
| Branch push | Implementation and handoff updates are pushed; see `git log` for the exact tip |

### GST / Admin Reminders and Cloud Build

- **GST adjustment requires CA confirmation** for statutory cutoff and annual
  return rules, original-supply registration/date evidence, commercial-note
  treatment, and damaged/write-off ITC reversal. Keep GST-adjusted and
  damage/ITC posting disabled until confirmed and separately reviewed.
- When the page is live, the owner expects username/password admin login. The
  current page only has a `POS_ADMIN_TOKEN` gate, so do not tell the owner
  username/password login is available until a server-side auth design is built
  and verified. Leave live deployment and credentials unchanged for now.
- Android cloud verification is configured in
  `.github/workflows/android-verify.yml`: Java 17, Gradle 8.9, Android SDK 34,
  unit tests and debug APK assembly. It runs on standard GitHub-hosted Linux
  runners for this public repository and stores no APK artifact. Trigger only on
  Android/workflow changes pushed to the feature branch. First run `37060833326`
  exposed a removed `sdkmanager tools` package from setup-android v3; corrected
  to setup-android v4. Retry `37061589888` succeeded: SDK setup, Android tests,
  and debug APK assembly all passed (2m51s). APK was not uploaded/published.
- Codemagic's `android-fast-verify` workflow now uses `mac_mini_m2`, which is
  available on the free individual plan. The faster `linux_x2` machine is
  metered at **$0.045/minute** and requires billing. Connect the repository in
  Codemagic UI and select `android-fast-verify`; no Codemagic build was triggered
  from this session. The user-observed build passed the API-configuration and
  Android test/debug-APK steps.
- The initial Codemagic APK had an empty catalog because it was built before
  API credentials were configured. The workflow imports secure group `posapi`,
  fails if either value is absent, and injects `API_BASE`/`API_TOKEN` into
  `BuildConfig`. Worker is now deployed; rebuild only if the installed APK was
  created before adding those variables.

The browser flow used a fresh disposable D1 under
`C:/Users/swastika/AppData/Local/Temp/kilo/refund-browser-d1` initialized by
applying migrations `0001`–`0005` individually. No production or default local
database was used. Migration `0006` was not applied. Wrangler and the static
web server were stopped after testing. A browser extension's notification
overlay appeared in screenshots but did not prevent form interaction or checks.

### Intentionally Excluded Local Artifacts

These remain untracked locally and were not committed or pushed:

- `worker/migrations/0006_user_rbac_audit.sql`: unfinished Phase 5 RBAC/audit
  draft with placeholder credentials and unresolved retention/auth policy.
- `.claude/worktrees/*`: worktree gitlink/recovery metadata, not product code.
- `__agent__/`: temporary agent patches and planning state.
- Font assets were previously excluded. The 2026-10-03 frontend request now
  explicitly authorizes using the three uploaded Navi WOFF2 fonts identified above.
  They were inspected but not modified or staged during discovery; do not
  batch-stage `android/assets/`, `web/assets/`, or unrelated assets.

Do not run `git add .`. Do not apply migration `0006` without a separately
approved schema/auth/audit plan.

### Known Limitations

- **CA REMINDER — GST adjustment:** before enabling GST-adjusted credit notes,
  ask a Chartered Accountant to confirm the applicable cutoff and annual-return
  rules, historical registration/supply-date evidence, commercial-note treatment,
  and damage/write-off ITC reversal. Keep commercial notes only; tax adjustment
  and damage/ITC posting remain disabled until reviewed.
- **Admin login follow-up:** when the admin page is made live, the owner wants to
  access it with a username and password. Current `web/admin.html` is not live and
  does not support username/password; it prompts for `POS_ADMIN_TOKEN`. Do not
  expose or rotate credentials during this follow-up; design and approve actual
  server-side user authentication before promising that flow.
- GST-adjusting credit notes remain disabled because original-sale registration,
  historical date evidence, GST cutoff/commercial-note policy, and CA review are
  still unresolved.
- `new_lot` and `none` stock-return modes remain disabled in the HTTP writer;
  damage/write-off and ITC reversal require a separate reviewed implementation.
- Active auth is still the legacy till/admin-token boundary. JWT, API-key, MFA,
  RBAC, and immutable audit behavior are not enabled or production-certified.
- Android build/test passed on free GitHub-hosted Actions run `37061589888` and
  the user-observed Codemagic run. Physical-device, printer, and deployment QA
  remain unexercised.
- No lint, format, or type-check scripts are configured in `worker/package.json`.
- The owner must run one authenticated `/items` request locally to verify HTTP 200
  and catalog output. Wrangler confirms secret names, but cannot reveal values;
  do not ask the owner to share a token in chat.

### Next Session Plan

1. Read `AGENTS.md`, this current handoff, `RESUME-HERE.md`, and the relevant
   Phase 2 spec sections before editing anything.
2. Confirm branch/status and run the unit suite. Use a fresh disposable D1 with
   migrations `0001`–`0005` for integration checks; never use default migration
   commands blindly because `0006` is present locally.
3. If continuing credit-note work, first obtain approval for the GST/history,
   commercial-note, damage, and ITC policy decisions. Add a failing endpoint
   test before changing posting logic or schema.
4. Plan a separate Android emulator/device verification pass for existing
   workflows; do not extend the app into unsupported refund/tax paths without
   first stabilizing the corresponding API and policy.
5. Owner: copy the newly verified till token into Codemagic `posapi.API_TOKEN`,
   run `android-fast-verify`, install that freshly built APK, and check catalog.
   The workflow uses free `mac_mini_m2` and does not publish a release.
6. Obtain CA confirmation for the GST reminder above before enabling tax
   adjustment or damage/ITC posting behavior.
7. When deployment/admin-login work is scheduled, design a server-side
   username/password flow with an approved auth schema/session/security plan;
   current token gate is not username/password authentication.
8. Keep RBAC/MFA/audit migration work separately scoped. Do not activate or
   push migration `0006` as part of Phase 2 stabilization.
9. After any change, run targeted tests, the full disposable suite, review the
   diff, update this section, and push only the intended commit.

---

## Historical Checkpoint — 2026-10-01

The atomic credit-note writer is present in committed `f9dff91` and the focused
endpoint tests are present in `worker/test/credit-note-http.test.js`.

### Verification

| Check | Result |
|---|---|
| `cd worker && npm run test:unit` | **236 passed, 0 failed** |
| Disposable Wrangler/D1 run using migrations 0001–0005 only | **363 passed, 0 failed** |
| Owned Wrangler process | Stopped after verification |

The full run exercised sales, reports, GSTR, authentication boundaries, FIFO,
credit-note creation, idempotency, partial-return conservation, stale-plan
rollback, and ledger balance. Migration 0006 was not applied. No commit or push
was made during this resume pass.

### Remaining scope

- GST-adjusting notes and non-`original_lot` stock modes remain disabled pending
  reviewed historical evidence and CA-confirmed GST, commercial-note, and damage
  ITC policy.
- The working tree contains inherited staged and untracked changes. Preserve
  them; do not use `git add .`, reset, stash, or push as a completion claim.
- UI/device verification remains outstanding.

---

## Historical Session Parked — 2026-09-30, 02:53 IST

**User instruction:** push only if everything is complete; otherwise update the resume files. The full refund feature is
**not complete**, so no commit or push was performed. The verified reversal foundation is finished; implementation stopped
before the atomic credit-note writer. This checkpoint is saved **locally only**, not backed up to the Git remote.

Resume on `fix/refund-reversal-foundation`, preserving all staged, unstaged and untracked project files.
The original index is unchanged (`22731cc4a63a2fedb6aa9268dfea26d68e108aeb`), including five `.claude/worktrees/` gitlinks
and the inactive migration 0006. Never run `git add .` or commit the whole index as the completed repair.

**First next-session actions:**

1. Read `AGENTS.md`, the current checkpoint below, and the top of `RESUME-HERE.md`. Read the actual root-level functional
   spec §§2, 3.5, 3.6, 4.4, 5 and 8, then `docs/phase3-refund-design.md`; its contradictions are recorded below.
2. Run `git status --short --branch`, `git log --oneline -10`, and `cd worker && npm run test:unit`.
    Re-establish the full baseline with a disposable local DB using only unchanged migrations 0001–0005.
3. The atomic writer now lives in `recordCreditNoteAtomic()` in `worker/src/index.js`; retain the tested planner and ledger helper.
4. Before further posting or tax changes, obtain a separate bounded approval for the remaining GST/history/ITC policy questions.
5. Any future writer change needs a failing endpoint regression first, exact Dr/Cr and stock assertions, idempotency and numbering
    checks, and a fresh disposable full-suite run. UI repair follows separately; never grant till access to refunds.

Only after the selected implementation is verified and inherited changes are separated into reviewable commits should a push
be reconsidered. Do not push to main/master/production, apply migration 0006, or treat green helper/report tests as refund-creation coverage.

---

## Historical Checkpoint — approved refund reversal foundation verified

**Scope:** spec Phase 2, §§2, 3.5, 4.4, 5 and 8. User approved the bounded reversal-foundation plan;
this does **not** activate or complete `POST /credit-notes`, decide GST eligibility, or fix cumulative invoice refund rounding.

### Implemented

- `worker/src/ledger.js`: refund voucher settlement now credits the actual `refundMode`, not the original sale's payment mode.
  Cash refunds of card sales therefore credit Cash (1000), not Bank (1010). Missing/unknown/coerced/prototype-property modes are rejected.
  Existing revenue, GST, COGS and signed-round-off branches remain unchanged; their templates are tested, not certified as tax policy.
- `worker/src/refunds.js`: `planReturn` validates positive safe-integer IDs/quantities before DB preparation, validates stored
  remainders, takes final costs exactly, and rejects unsafe intermediate multiplication, rounding addition and accumulated cost.
- Each selected allocation gets a transaction-local snapshot assertion before its counter decrement. A changed or missing
  id/line/lot/quantity/cost snapshot triggers the existing CHECK through a conditional invalid INSERT; a fresh snapshot inserts no row.
  All statements **must** run in the caller's single `DB.batch()`: CHECK aborts the statement, and batch supplies whole-transaction rollback.
  Original allocation quantity/cost/provenance are never rewritten. Planner output does not itself restore physical lots or post a document.
- `worker/test/refunds.test.js`: 23 tests cover settlement modes, exact journal lines, 333+334+333 remainder conservation,
  unsafe inputs/arithmetic, stale/missing/changed-owner snapshots, replay, multi-allocation rollback, physical-stock prefix rollback,
  later-statement failure, original evidence/sequence preservation and separate per-shop DB bindings.
- `worker/package.json`: includes the foundation tests in both standard test scripts. No dependency/schema/migration/HTTP writer change.

### Verification (2026-09-30)

Commands run from `worker/` unless an absolute path is shown:

| Check | Result |
|---|---|
| Fresh isolated baseline `npm test` with explicit local fixture credentials | 334 passed |
| Regression tests before source fixes | 8 passed, 13 failed; later added malformed-mode and two extra rollback cases |
| `node --check src/refunds.js && node --check src/ledger.js && node --check test/refunds.test.js` | Passed |
| `node --test test/refunds.test.js test/ledger.test.js` | **35 passed** (23 refund + 12 ledger) |
| `npm run test:unit` | **230 passed** |
| `POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test` | **357 passed, 0 failed** |
| `node C:/Users/swastika/AppData/Local/Temp/tmp.Ht8lITyd6Z/d1-foundation-probe.mjs` | Passed actual local D1.batch stale/missing-row rollback and 333+334+333 checks |
| `git diff --check` | Passed for recovery edits |

The API suite used disposable state `C:/Users/swastika/AppData/Local/Temp/tmp.Ht8lITyd6Z`, initialized with unchanged
migrations 0001–0005 only (96 statements), using the isolated Wrangler commands recorded in the previous checkpoint.
The D1 probe used the already-installed Miniflare/workerd dependency and its disposable database, not production or default local state.
Its initial setup failed because the bundled README's constructor shape was stale; the installed source/export
`convertV4MiniflareOptions` resolved the probe setup, after which all assertions passed. No package was installed.
Both the probe runtime and the owned Wrangler server/Windows descendants were stopped.
No lint/format/type-check scripts exist; UI/Android/hardware and deployment were not exercised.

### Next scope and remaining limits

- Allocation concurrency protection assumes original sale allocations are immutable and guards selected snapshots, not arbitrary insertion
  of new allocation evidence after planning. The writer must separately protect sale-line and invoice-level settlement remainders.
- The refund HTTP writer is still broken and unchanged. Next requires a separately reviewed atomic writer/idempotency/numbering plan,
  plus cumulative settlement rounding, historical registration/date evidence and CA-confirmed GST/commercial-note/damage ITC policies.
- Do not enable the draft tax helper that returns `true`, or claim the tested financial/write-off voucher templates settle those policies.
- No commit/push: inherited staged work remains untouched (index tree `22731cc4a63a2fedb6aa9268dfea26d68e108aeb`).
  New recovery changes remain unstaged; a clean commit split is still needed. Migration 0006 remains inactive.

---

## Previous checkpoint — legacy API and report recovery verified

**Scope:** spec Phase 2 stabilization, §§3.5, 7, 8, 10.2 and 13. This is not completion of RBAC/MFA or a production-compliance sign-off.
The user approved restoring legacy authentication, repairing report integration, and running the full suite against reviewed isolated local state.

### Completed (2026-09-30)

- Active authentication accepts only the established till/admin credentials, without JWT configuration or auth-table reads.
  Till access is limited to catalog, sale creation, display settings, images, and single-bill reprints; books and writes remain admin-only.
  Unknown/malformed credentials fail closed. Header/raw-token compatibility and legacy 401 responses are retained.
- Route matching now precedes authorization; parameter decoding follows authorization. Image URLs accept only the till token,
  never an admin credential, and malformed query values cannot become header exceptions. CORS includes PATCH.
- Unimplemented identity/API-key/audit routes are no longer active. Settings use the legacy transaction without the draft's
  separate, schema-dependent audit insert. Draft helper code remains for future reviewed work; no claim of immutable auditing.
- Fixed a newly exposed sale-line INSERT defect: nineteen columns had twenty placeholders. Stored returnable values and exact
  sale journal lines are regression-tested; tax arithmetic, account mappings and voucher allocation rules were not changed.
- All nine accounting-report routes now return JSON Responses, use omitted-date defaults, and map invalid dates to 400.
  Stock keeps `qty`, `value_paise`, and `totalValuePaise` for existing clients, alongside detailed reconstruction/reconciliation.
- Calendar-date trial balance uses half-open IST bounds through an additive `to_exclusive` option; valid raw timestamp callers retain
  their inclusive-end legacy contract. Malformed dates are rejected, not silently treated as unbounded reports.
- Reports now include signed stored credit notes, commercial versus GST-return amounts, zero-closing-account period earnings,
  original/new-lot return movements at note dates, and zero-stock-delta written-off dispositions. Return lots do not inflate purchases.
- Added `auth-legacy.test.js` (15), `api-recovery.test.js` (13), `report-recovery.test.js` (16), and `api-report-http.test.js` (27).
  Retained all earlier assertions and included all report/auth/route tests in package scripts. Per-shop database-binding separation is tested;
  this is not shared-database multi-tenant isolation.

### Verified results

| Command/check | Result |
|---|---|
| Baseline full suite, on fresh local migrations 0001–0005 | 148 passed, 100 API tests failed at the JWT/auth setup hook |
| Auth regressions before fix | 1 passed, 14 failed |
| Report regressions before fix | 1 passed, 13 failed; subsequently expanded to 16 tests |
| New Worker route regressions before route fixes | 3 passed, 10 failed |
| `node --test test/api-recovery.test.js test/report-recovery.test.js test/reports.test.js test/auth-legacy.test.js test/worker-load.test.js` | 67 passed |
| `npm run test:unit` | **207 passed, 0 failed** |
| Full suite with explicit local fixture environment (command below) | **334 passed, 0 failed, twice consecutively** |
| `node --check` for changed source and new tests | Passed |
| `git diff --check` | Passed for recovery edits; inherited staged whitespace findings are separate |
| Real Wrangler/D1/R2 flow | Sales, purchases, settings, reprints, images, reports, auth refusals, GST, FIFO, balanced books and idempotent retries exercised |

Commands ran from `worker/`. The test database was created under
`C:/Users/swastika/AppData/Local/Temp/tmp.ByNueQkLl6`, not the default local database or any remote database.
Its `baseline.sql` was assembled from exactly the unchanged migrations `0001_initial.sql`, `0002_foundation.sql`,
`0003_items_images.sql`, `0004_refunds.sql`, and `0005_actor_identity.sql`; 96 statements applied successfully using:

```bash
npm exec -- wrangler d1 execute pos --local --persist-to <disposable-directory> --file <reviewed-baseline.sql> --yes
npm exec -- wrangler dev --port 18801 --inspector-port 19229 --local \
  --var POS_TOKEN:test-token --var POS_ADMIN_TOKEN:admin-token-x \
  --persist-to <disposable-directory>
# Separate shell:
POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test
```

Migration 0006 was **not** applied. No migration file was edited; no new dependency was added.
Owned dev servers and residual Windows process trees were stopped. No lint/format/type-check scripts are configured.
Android, browser UI, hardware, and deployment were not verified in this step.

### Credit-note investigation — foundation subsequently approved and completed above

A fresh isolated baseline on 2026-09-30 passed **334/334** using unchanged migrations 0001–0005 under
`C:/Users/swastika/AppData/Local/Temp/tmp.OfgY4mcOdK`. No production code was changed during this investigation.
An in-memory SQLite reproduction created a real sale through the Worker, then submitted an authenticated,
well-formed refund. It returned 500 with `ReferenceError: getOriginalSupplyDate is not defined`.
The failed refund left notes, stock, returnable counters, series and journals unchanged.

Additional deterministic probes found:

- `creditNoteVoucherLines()` credits Bank (1010) for a card-origin sale refunded in cash, ignoring `refundMode`.
  A balanced voucher is not sufficient: this must credit Cash (1000).
- Independent per-note rupee rounding can refund 600 paise against a 500-paise invoice (two 250-paise parts
  each round to 300). Preserve cumulative original settlement/round-off rather than copying this draft behavior.
- Nonnegative counters alone do not reject every stale plan: three plans reading quantity 3/cost 1000 can each
  subtract 1/333 and leave quantity 0/cost 1. Require transaction-aborting stale-plan detection, not a zero-row UPDATE.
- The design's six-character series prefix produces a 17-character number with its stated suffix; total length
  and sequence growth need validation. No new legal threshold or tax rule has been assumed.

**Approved and completed first medium-sized step: verified reversal foundations only (see current checkpoint).**

- Files: `worker/src/refunds.js` (validated, exact allocation plan and stale-plan rejection),
  `worker/src/ledger.js` (settlement uses actual refund mode), new `worker/test/refunds.test.js`,
  `worker/package.json` (run the regressions), and `PROGRESS.md`.
- Test first: exact refund account, reverse allocation order, 1000/3 returning 333+334+333, zero-cost lots,
  invalid/unsafe amounts, stale-plan rollback, and preservation of original allocation evidence.
- Journal template for later activation: Dr goods/service revenue; Dr applicable output GST or separately approved
  nonrecoverable-tax expense; Cr the actual refund settlement account; Dr restored Stock / Cr COGS; signed Round Off.
  The foundation does not decide GST eligibility or activate the HTTP writer.
- No schema change, new dependency, migration 0006, UI change, refund endpoint activation, or tax-policy change in this step.
- Follow with a separately approved atomic writer/idempotency/numbering step and then client contract repair.

### Open Compliance Questions — credit-note repair

1. Confirm the cumulative settlement/rounding policy before partial refunds: the recommended invariant is that full
   reversal returns exactly the original stored `total_paise` and signed round-off, never more due to per-note rounding.
2. Confirm with a CA the applicable effective-dated GST cutoff/B2CL rules, annual-return facts, historical registration/date
   evidence policy, and explicit commercial-note treatment. Sales lack original registration snapshots; do not substitute current
   settings or use the placeholder `isTaxAdjustedAllowed() => true`. Refund settings are not yet writable through the settings API.
3. Determine damaged-return ITC treatment and any commercial-note GSTR-3B consequences before enabling `none`/financial-note paths.
   Do not assume the draft's Dr 5100 / Cr 5000 alone satisfies the specification's ITC-reversal requirement.

The web refund payload also lacks a stable `client_ref`, uses string line IDs/per-line modes, reads the wrong sale envelope,
and uses the till credential. Keep admin authorization; repair the client contract separately rather than relaxing access.
Owned investigation servers and their Windows child processes were stopped. Prior Git staging remains untouched.

### Next — separately scoped posting repair, not more authentication features

1. **Credit-note creation remains a blocker.** Read-only report tests use schema-valid stored credit notes and balanced voucher fixtures;
   they do not prove the existing POST `/credit-notes` writer works. Code review found undefined helpers (`getOriginalSupplyDate`,
   `isTaxAdjustedAllowed`, `divRound`, `planReturn`), mismatched migration-0004 column names, `goods` versus `good`, and placeholder
   numbering. Repair this with a dedicated failing end-to-end test, exact journal/stock assertions and an approved posting plan.
2. Sales do not yet have frozen registration/GSTR-bucket columns. Report output leaves those unknown (`null`) rather than inventing
   historical values from current settings. The old bill-reprint registration issue is not resolved by this recovery.
3. Web panel/admin-credential wiring and real-device flows still need their own verification. Do not make reports till-readable to fix UI errors.
4. Keep remaining Phase 2 work ahead of expanded Phase 5/6 identity. Keep migration 0006 inactive until schema, password hashing,
   session/MFA behavior, actor attribution, tenant model and atomic immutable auditing receive dedicated review.

Original staged work (including five worktree gitlinks and migration 0006) was preserved without staging changes.
Recovery edits remain unstaged; no commit/push was made to avoid bundling inherited unfinished changes. A clean checkpoint/PR split remains necessary.
Audit-rule applicability and the draft's seven-year versus spec eight-year retention conflict still need CA confirmation.

---

## Previous checkpoint — module/build recovery only (superseded)

This earlier checkpoint superseded the older completion estimates and Task 1 resume order below.
The user delegated the recovery choice after reviewing the broken baseline.
**Active scope: stabilize the existing spec Phase 2 integration before expanding Phase 5/6 RBAC/MFA.**
Relevant spec sections: 7 (reports), 8 (integrity), 10.2 (authorization), 13 (phasing).
The specification is `Indian-BookKeeping-Software-Functional-Spec.md`; `docs/SPEC.md` does not exist.
Historical labels such as "Phase 3 reports" are not the specification's phase numbering.

### Completed in this recovery step

- Created `fix/worker-module-load` without changing HEAD or the pre-existing staged work.
- Repaired `putSettings()`'s premature closing brace/duplicate write block. Existing FY-start,
  invoice-series, and empty-update checks now run before any database access.
- Exported the existing JSON helper for `auth.js`; response behavior is unchanged.
- Corrected two invalid JavaScript comment separators in `auth.js`.
- Fixed the TOTP counter's `const` reassignment, which prevented Wrangler from building.
  An RFC 6238 SHA-1 vector covers the correction; this does **not** certify the unfinished MFA implementation.
- Added eight serverless regression tests in `worker/test/worker-load.test.js` and included
  them in both package test commands. The original seven failed before the syntax/link repairs;
  the additional TOTP test failed with `Assignment to constant variable` before its one-line fix.
- No new dependency, migration application, permission-policy change, posting change, or tax-calculation change.

### Verification

Commands below run from `worker/` unless noted otherwise:

| Check | Result |
|---|---|
| Baseline `npm run test:unit`, before new tests | 133 passed; FY test file failed to import |
| `node --check src/index.js` and `node --check src/auth.js` | Pass after repair |
| `node --check test/worker-load.test.js` | Pass |
| `node --test test/worker-load.test.js test/fy.test.js` | 15 passed |
| `npm run test:unit` | 148 passed |
| `node --test test/reports.test.js` | 15 passed; in-memory builder tests only |
| `npm run dev:test -- --persist-to <temporary-directory>` | Builds and reports ready; default-port HTTP probe timed out with two local listeners |
| Full `npm test`, explicitly pinned to local port 8801 and fixture tokens | 148 passed, 100 API tests failed in setup after the HTTP timeout |
| Isolated Worker on port 18801, inspector 19229 | Builds; live OPTIONS `/settings` returns 200/CORS; unauthenticated GET `/products` returns 401 JSON |
| Legacy till-token GET `/products` on port 18801 | 500; runtime confirms `JWT_SECRET must be at least 32 characters` |
| Full suite rerun on port 18801 | 148 passed, 100 API tests failed at the shared setup hook parsing the auth error HTML as JSON |
| `git diff --check` at repository root | Pass for recovery edits; pre-existing staged whitespace findings remain |

Isolated runtime commands (replace the placeholder with a disposable directory outside the repo):

```bash
npm exec -- wrangler dev --port 18801 --inspector-port 19229 --local \
  --var POS_TOKEN:test-token --var POS_ADMIN_TOKEN:admin-token-x \
  --persist-to <temporary-directory>
# Separate shell, explicitly local fixture credentials:
POS_API=http://127.0.0.1:18801 POS_TOKEN=test-token POS_ADMIN_TOKEN=admin-token-x npm test
```

No lint/format/type-check scripts are configured. Android and browser/device flows were not rerun.
No migrations were applied. The isolated database intentionally had no schema; the API hook was blocked by
legacy authentication before database access, so this is **not** a migrated-database integration result.
All owned dev servers and residual Windows child processes were stopped; no listeners remained on the test ports.
The pure/unit and report checks do **not** establish that the HTTP API or the overall application is working.

### Remaining blockers — next small tasks, in order

1. Restore the existing till/admin authorization boundary with regression tests. Confirmed serverlessly:
   `Bearer test-token` with the documented test environment throws `JWT_SECRET must be at least 32 characters`
   before legacy fallback or database access. Also review null permissions, route matching before authorization,
   image query-token access, and the draft's unintended till `sales.read` access. Do not hide these by changing test credentials.
2. Repair report HTTP adapters and compatibility: builders currently return objects instead of Responses,
   the trial-balance route calls the wrong handler signature, default dates/error mapping need review,
   and stock response fields differ from the existing API contract. Report tests omit credit-note tables;
   their passing result does not verify returns-aware reporting or half-open date boundaries.
3. Re-establish full API verification in disposable local state with a reviewed migration set. Never run
   `migrate:local` blindly: it currently includes the unreviewed staged `0006_user_rbac_audit.sql`.
4. Finish remaining Phase 2 work in separately planned changes. Leave additional Phase 5/6 features deferred.

The auth draft still references sixteen undefined route handlers. Password hashing is PBKDF2 labelled as
scrypt, MFA verification/secret generation need review, settings persistence and audit insertion are separate
writes, and tenant isolation/immutable auditing are not established. Do not deploy or call this draft compliant.

### Git/checkpoint safety

The original fourteen staged paths include five `.claude/worktrees/` gitlinks and unfinished auth/report/UI work.
They were preserved; this recovery's edits are unstaged. No commit/push is safe while the API gate is failing
and a commit would bundle unrelated, unreviewed staged work. Do not use `git add .`.

### Open Compliance Questions

- F-74 Discount Report cannot be accurate from current records: `sale_lines` stores price/taxable/tax values but no applied discount or original-price snapshot, while `products.sale_discount` is only catalog metadata. Historical discount totals cannot be reconstructed from current item settings. Before adding fields that affect invoice taxable value and ledger posting, obtain CA confirmation on per-line vs invoice discount and applicable GST taxable-base treatment.
- Confirm audit-rule applicability and retention with a CA before enabling the audit migration: its seven-year
  setting conflicts with the specification's eight-year Companies Act requirement. No retention decision was made.
- Before enabling local inbound stock adjustments, confirm with a CA the total-cost evidence for `found`/`recount_up`, treatment of zero-cost inbound stock, and production/WIP cost source and contra account for `production_in`. Local implementation currently excludes all inbound adjustment reasons.
- For damage, loss, theft, write-off, gift and free-sample vouchers, CGST Act §17(5)(h) blocks ITC for the listed goods under current law; ICAI guidance distinguishes qualifying Schedule I supplies and discusses proportional treatment for inputs, while capital-goods loss has a separate Rule 44 question. The 57th GST Council recommended relaxing §17(5) for legally required expiry write-offs, but PIB describes this as a recommendation requiring an Act amendment; it is not an operative exemption as of 2026-12-21. Correction after backend audit: D1 does retain purchase-line GST components, the purchase's `input_tax_creditable` snapshot, returnable tax balances, and `stock_lots.purchase_line_id`, so invoice-linked stock can be traced to its original input-tax amount. However, the backend does not record whether eligible ITC was actually claimed in a return; opening/legacy lots may have no purchase line; the offline Room lot snapshot has no purchase-tax attribution. That evidence does not establish a complete or safe reversal amount for every damage case. Keep the ITC posting gate closed pending a reviewed actual-claim/legacy-evidence rule and CA confirmation for partial quantities, capital goods, scrap, and insurance recoveries. Sources: [CBIC CGST Act §17(5)(h)](https://cbic-gst.gov.in/hindi/CGST-bill-e.html), [ICAI Handbook on Blocked Credit under GST](https://kb.icai.org/pdfs/PDFFile664ad680845c73.57216179.pdf), [PIB 57th GST Council recommendations](https://www.pib.gov.in/PressReleasePage.aspx?PRID=2320934&lang=1&reg=48).
- Research update (2026-12-21): Ind AS 2 paragraph 11 defines purchase cost as purchase price, non-recoverable taxes, directly attributable acquisition costs, less discounts/rebates; it does not select the provisional GRN cost source or this company's invoice-variance true-up policy. Keep GRN posting held for that accounting-policy choice. Source: [MCA Ind AS 2](https://www.mca.gov.in/Ministry/pdf/IndAS2_2020_10112020.pdf).
- Current credit-note GST research: the 2025 amendment to CGST §34(2) conditions output-tax reduction on recipient ITC reversal where claimed for a registered recipient, and on tax incidence not having been passed on in other cases; Notification 16/2025 makes it effective 2025-10-01. Finance Act 2026 amendments to §§15(3)(b) and 34(1) took effect 2026-11-01 and expressly cover post-supply discounts against credit notes with attributable ITC reversal. Current Worker route records the relevant evidence; Android local notes remain tax_adjusted = false. Sources: [Finance Act 2025, §126](https://egazette.gov.in/WriteReadData/2025/268403.pdf), [Notification 16/2025-Central Tax](https://egazette.gov.in/WriteReadData/2025/266213.pdf), [Finance Act 2026, §§153–154](https://egazette.gov.in/WriteReadData/2026/271439.pdf), [Notification 03/2026-Central Tax](https://egazette.gov.in/WriteReadData/2026/277441.pdf).
- Before treating local customer on-account receipts as GST-complete, confirm with a CA how an advance identified for taxable services should be handled. CGST Act §13(2)(a) sets the service time of supply using the earlier invoice/payment date, while Notification 66/2017-Central Tax concerns outward supplies of goods. The current local receipt entry (Dr settlement / Cr 2010 Customer Advances) has no service classification or output-tax calculation, so this checkpoint must not be represented as handling GST on service advances. Sources: [CBIC CGST Act §13](https://cbic-gst.gov.in/pdf/CGST-Act-Updated-01082021.pdf#page=33), [CBIC Notification 66/2017-Central Tax](https://cbic-gst.gov.in/hindi/pdf/central-tax/notfctn-66-central-tax-english.pdf).
- The draft's "MCA compliant" / "immutable" labels are not verified compliance evidence.

---

## Historical roadmap snapshot (2026-09-28; estimates and completion claims not revalidated)

## 📊 Overall Completion Status

| Phase | Spec Phase | Status | Features Done / Total |
|-------|------------|--------|----------------------|
| **Phase 1** | Core ledger, CoA, sales/purchase, GST, simple inventory, cash/bank | ✅ **Done** | ~25 / 25 |
| **Phase 2** | Multi-payment, returns/credit notes, ITC reversal, GSTR, Reports | ⚠️ **~80%** | ~16 / 20 |
| **Phase 3** | Service module — projects, timesheets, WIP, recurring billing | ❌ Not started | 0 / ~25 |
| **Phase 4** | E-invoice, e-way bill, TDS, multi-godown, batch/serial | ❌ Not started | 0 / ~20 |
| **Phase 5** | Advanced reporting, budgeting, audit trail, RBAC, offline sync | ⚠️ **~30%** | Audit trail started |
| **Phase 6** | Party module, security hardening, VAPT | ❌ Not started | 0 / ~25 |
| **Phase 7** | AI features — bank OCR, geofencing, forecasting | ❌ Not started | 0 / ~15 |

**Overall: ~12% of spec features, ~25-30% of total effort** (core ledger/FIFO/GST/double-entry are the hard structural parts and are DONE).

---

## ✅ What's Completed (This Session)

### Phase 3 Reports (Completed)
- **Worker**: 9 new report endpoints in `worker/src/reports.js` (496 lines)
  - `/reports/stock` — FIFO stock register with reconciliation
  - `/reports/trial-balance` — Debit/credit control report
  - `/reports/profit-loss` — P&L with goods/services/COGS breakdown
  - `/reports/balance-sheet` — Balance sheet with unclosed earnings
  - `/reports/sales-register` — Invoices + credit notes (signed)
  - `/reports/purchase-register` — Supplier purchases with stock cost
  - `/reports/cash-book` — Cash receipts/payments with running balance
  - `/reports/day-book` — Chronological voucher headers
  - `/reports/integrity/stock` — FIFO lot value vs Account 1200 reconciliation
- **Tests**: `worker/test/reports.test.js` — 15 tests, all passing
- **Routes**: Added to `worker/src/index.js` with RBAC permissions
- **Web UI**: 3 new panels in `web/index.html` + handlers in `web/app.js`
  - **Stock Panel** — View stock, add opening stock
  - **Ledger Panel** — Trial Balance, Day Book, Cash Book with date prompts
  - **Refund Panel** — Load sale by ref, select lines/mode, create credit note

### Compliance Floor — Started (Task 1 of 14)
- **Migration**: `worker/migrations/0006_user_rbac_audit.sql`
  - `users` table with password hash, MFA secret, role, lockout tracking
  - `roles` table with 6 system roles (owner, accountant, sales, inventory, auditor, admin)
  - `permissions` reference table (24 permissions across 8 categories)
  - `audit_log` — immutable, append-only (MCA 2023 compliant)
  - `api_keys` — for programmatic access with scopes
  - `sessions` — for web admin panel
  - Seeded default roles with permission matrices
- **Auth Module**: `worker/src/auth.js` (400+ lines)
  - Password hashing (scrypt via Web Crypto)
  - JWT HS256 (access + refresh tokens)
  - TOTP MFA (RFC 6238)
  - RBAC permission checking with caching
  - Audit logging helper
  - API key management
  - Session management
- **Index.js Integration**:
  - New RBAC-based route helpers (`route`, `routeId` with permissions)
  - Legacy route helpers for backward compatibility (till token)
  - Request metadata capture (requestId, IP, User-Agent) for audit

---

## 🔄 In Progress (Task 1: Compliance Floor — ~40% done)

### Remaining for Task 1
| Item | Status | Est. Effort |
|------|--------|-------------|
| Update 8 existing handlers (`recordSale`, `recordPurchase`, `recordCreditNote`, `createItem`, `updateItem`, `deactivateItem`, `uploadItemImage`, `addOpeningStock`) with auth params + audit logging | ⏳ Pending | 2-3 hrs |
| Update read handlers (`listSales`, `listProducts`, `listItems`, `getSettings`, `getShop`, 9 report handlers) for RBAC | ⏳ Pending | 1 hr |
| 10 new auth route handlers (login, register, MFA setup/verify, refresh, logout, me, users CRUD, API keys CRUD, audit log reader) | ⏳ Pending | 2-3 hrs |
| Test auth end-to-end (login → JWT → protected route → audit entry) | ⏳ Pending | 1 hr |
| Run migration + unit tests | ⏳ Pending | 30 min |

**Task 1 ETA: 4-6 more hours**

---

## 📋 Remaining 13 Tasks (Full Roadmap)

### Task 2: Party Master Module (9.1) — HIGH PRIORITY
**Spec Sections:** 9.1 Party Master
- Multi-address (billing, shipping, registered office) with per-address GSTIN
- Multiple contact persons per party
- Bank account details with penny-drop verification
- Credit terms: limit, period, overdue interest
- Price list assignment (retail/wholesale/dealer)
- Party grouping (region, industry, sales zone, salesperson)
- Opening balance (Dr/Cr) with as-on date
- KYC document storage (PAN, GST cert, MSME, cancelled cheque)
- MSME/Udyam flag → auto-calculate 45-day interest
- TDS applicability flag per party
- Blacklist/hold flag
- Duplicate detection (PAN/GSTIN)

**Effort:** 2-3 weeks
**Depends on:** Task 1 (audit trail for party changes)

---

### Task 3: Party Ledger & Statements (9.2) — HIGH PRIORITY
**Spec Sections:** 9.2 Party Ledger & Statements
- Real-time running ledger per party with running balance
- Auto-generated party statements (PDF/WhatsApp/Email)
- Scheduled statements (e.g., 1st of every month)
- Ledger confirmation/reconciliation requests
- Aging-wise outstanding (0-30/31-60/60-90/90+)
- Payment/collection reminders (auto SMS/WhatsApp/Email)
- Party-wise profitability (customer margin, vendor volume)
- Duplicate-party detection
- Merge-party utility with audit trail

**Effort:** 2 weeks
**Depends on:** Task 2

---

### Task 4: Service Module — Phase 3 (Spec §4) — HIGH PRIORITY
**Spec Sections:** 4.1-4.5 Service Module
- **4.1 Service Master**: Service code, SAC, GST rate, billing basis (fixed/hourly/milestone/retainer), rate cards
- **4.2 Projects/Engagements**: Budget, dates, team, timesheets (billable vs non-billable), WIP tracking (Ind AS 115), expense capture
- **4.3 Service Billing**: Milestone (% completion), Time & Material, Retainer/AMC (recurring auto-invoice), Advance/Retainer as liability, Revenue recognition (over time vs point in time), TDS receivable tracking
- **4.4 Service Credit Notes**: No physical return, but credit notes for disputes/discounts
- **4.5 Recurring/Subscription**: Auto-generate on schedule, annual escalation, dunning workflows, pause/resume/cancel with pro-rata

**Effort:** 4-6 weeks
**Depends on:** Task 1 (RBAC for project access), Party Master for client linkage

---

### Task 5: E-invoice / E-way Bill Integration (Phase 4) — MEDIUM PRIORITY
**Spec Sections:** 3.3, 7 (Tax/Compliance)
- GSP/ASP integration (sandbox → production)
- IRN generation + QR code embedding
- E-way bill generation for goods movement > threshold
- E-invoice/IRN register, e-way bill register reports
- Cancel/amend IRN within 24h window

**Effort:** 3-4 weeks
**Depends on:** Task 1 (audit trail), GST registration settings

---

### Task 6: TDS Automation — MEDIUM PRIORITY
**Spec Sections:** 4.3, 6, 7 (Tax/Compliance)
- TDS deduction on payments (194J professional, 194C contractor, 194I rent, etc.)
- TDS receivable tracking (client deducts TDS from your invoices)
- Form 26AS reconciliation (auto-match deducted vs deposited)
- Challan generation (Form 26Q/27Q)
- TDS certificate (Form 16/16A) generation
- Section 194Q/206C (TCS on sales of goods > ₹50L)

**Effort:** 2-3 weeks
**Depends on:** Party Master (TDS flags), Task 1

---

### Task 7: Multi-godown + Batch/Serial/Expiry Tracking — MEDIUM PRIORITY
**Spec Sections:** 3.1, 3.2, 3.2
- Godown master + stock_lots.godown_id
- Inter-godown transfer voucher (in-transit status)
- Batch tracking (batch_no, mfg_date, exp_date) per lot
- Serial number tracking (IMEI, unique ID per unit)
- Expiry reports + FEFO (First Expired First Out) for pharma/FMCG
- Stock valuation per godown

**Effort:** 3-4 weeks
**Depends on:** Core FIFO engine (done), migration

---

### Task 8: Damage/Write-off Voucher with ITC Reversal — HIGH PRIORITY
**Spec Sections:** 3.6, 7 (Tax/Compliance)
- Separate voucher type (not sale/purchase)
- Reduces stock qty/value → "Loss on Damaged Goods" expense
- **Auto ITC reversal** per Section 17(5)(h) — critical GST compliance
- Reason codes: transit damage, expiry, theft, fire, defect, free sample
- Insurance claim tracking (optional)
- Report: Damage/write-off with ITC reversal amount

**Effort:** 1-2 weeks
**Depends on:** Task 1 (audit trail), stock_lots schema

---

### Task 9: Split Payments + Advances + PDC Management — MEDIUM PRIORITY
**Spec Sections:** 6 Multi-Payment Options
- Split payment: one invoice across multiple modes (₹5K cash + ₹15K UPI)
- Advance/token payment → liability, adjusted against invoice (GST on advance for services per Section 13)
- PDC register: maturity alerts, bounce/re-presentation, bounce charges
- Partial payment & payment schedule (installments/EMI)
- Auto-reconciliation via payment gateway webhook / bank statement import
- TDS-adjusted receipt: Bank Dr + TDS Receivable Dr against full invoice

**Effort:** 2-3 weeks
**Depends on:** Task 1, Party Master

---

### Task 10: Advanced Reporting — MEDIUM PRIORITY
**Spec Sections:** 7 Reports
- **Financial**: Cash Flow Statement, Notes to Accounts, Ratio Analysis (current ratio, DSO, inventory turnover)
- **Inventory**: Reorder report, fast/slow/dead stock, batch expiry, damage/write-off with ITC reversal
- **Sales/Purchase**: Party/item/salesperson/project-wise analysis, return summary with reasons, outstanding aging
- **Service**: Project profitability, timesheet utilization, WIP/unbilled revenue, recurring schedule, TDS reconciliation
- **Tax**: GSTR-2A/2B reconciliation, ITC reversal (17(5)), TDS/TCS challan reports
- **Payments**: Mode-wise collection, PDC register, advance received/adjusted

**Effort:** 2-3 weeks
**Depends on:** Tasks 1-9 (data sources)

---

### Task 11: Security Hardening (Phase 6) — MEDIUM PRIORITY
**Spec Sections:** 10 Security Architecture
- **Client**: Certificate pinning (mobile), biometric app-lock, FLAG_SECURE screens, jailbreak/root detection, obfuscation (R8/ProGuard), CSP/SRI (web), auto-logout
- **Server**: Argon2 password hashing, mandatory MFA for admin/high-value, short-lived JWT + refresh rotation + revocation list, RBAC enforced server-side, row-level tenant isolation, AES-256 at rest, field-level encryption (PAN, bank), Vault secrets, parameterized queries only, CSP/XSS/CSRF protection, rate limiting, idempotency keys, dependency scanning
- **Infra**: WAF, network segmentation (DB private), DDoS protection, encrypted geo-redundant backups with tested restore, immutable audit logs to separate system
- **Process**: Anomaly monitoring, VAPT, bug bounty, SOC 2/ISO 27001 alignment
- **Compliance**: DPDP Act 2023 consent/breach notification, RBI/NPCI for UPI, GST/Companies Act retention with tamper-evident storage

**Effort:** 2-3 weeks (ongoing)
**Depends on:** Task 1 (foundation)

---

### Task 12: Android App Parity — HIGH PRIORITY
**Spec Sections:** 2, 5, 8 (Offline-first)
- All web features on Kotlin/Room/WorkManager
- Room schema export (`room.schemaLocation`) for migration testing
- Fast entry: tiles + keyboard + barcode scanner
- Thermal printing (Bluetooth/USB), share sheet (PDF/WhatsApp)
- Offline-first: Room → WorkManager sync → idempotent `client_ref`
- Geofenced party auto-selection (Phase 7 preview)
- Biometric lock, certificate pinning
- Build: `gradle assembleDebug -PapiBase=... -PapiToken=...`

**Current State:** Compiles, 34 tests pass, **never run on real device**
**Effort:** 6-8 weeks
**Depends on:** Backend API stability

---

### Task 13: Ease-of-Use Features (9.3) — LOW PRIORITY
**Spec Sections:** 9.3 Ease-of-Use Features
- WhatsApp integration (Twilio/Gupshup) — invoices, receipts, reminders
- Voice-to-invoice / quick entry (minimal-tap)
- Smart auto-suggest (recent/frequent first)
- Bulk import (parties, items, opening balances) via CSV/Excel with validation preview
- Duplicate invoice/voucher warning real-time
- One-tap "collect payment" with UPI QR at counter
- Dashboard: today's sales, collections, top overdue, low-stock, cash-in-hand
- Multi-language (Hindi + regional)
- Dark mode, offline mode, simple/advanced UI toggle
- Undo/edit window (short window before hard-lock)
- Smart reminders: AMC renewal, PDC maturing, GST return due, low stock

**Effort:** 3-4 weeks (can be done incrementally)

---

### Task 14: AI Features (Phase 7) — LOW PRIORITY
**Spec Sections:** 12 AI/Smart Automation
- **12.1 Geofenced Party Intelligence**: GPS capture, geofence auto-selection (50-100m), multi-party proximity handling, route optimization, geo-stamped proof, offline geofencing, DPDP Act compliance
- **12.2 Bank Statement AI Extraction**: PDF/CSV/OCR parsing, narration fuzzy-match to parties, UTR auto-fill, voucher matching by amount/date, anomaly flagging, learning loop
- **12.3 Other AI**: Vendor bill OCR, voice-to-voucher, predictive reordering, cash flow forecasting, anomaly/fraud detection, smart GST reconciliation, natural-language reports, automated reminders with tone, receipt capture via photo, duplicate detection

**Effort:** 8-12 weeks (requires ML pipeline, external APIs)

---

## 🗂️ File Changes Summary (This Session)

### New Files
| File | Lines | Purpose |
|------|-------|---------|
| `worker/migrations/0006_user_rbac_audit.sql` | ~200 | Users, roles, permissions, audit_log, api_keys, sessions |
| `worker/src/auth.js` | ~450 | Password, JWT, MFA, RBAC, audit, API keys, sessions |
| `worker/src/reports.js` | 496 | 9 report endpoints (Phase 3) |
| `worker/test/reports.test.js` | 347 | 15 report tests |

### Modified Files
| File | Changes |
|------|---------|
| `worker/src/index.js` | New RBAC route structure, auth integration, 9 report routes, updated handler signatures |
| `web/index.html` | +60 lines: Stock/Ledger/Refund panels |
| `web/app.js` | +200 lines: Panel handlers, API calls, UI logic |

### Git Status
```bash
# Committed (806a8eb):
# - Phase 3 GSTR, Refunds, Seams Foundation merges
# - Reports dashboard commit (d026480)

# Uncommitted (working tree):
M  web/index.html
M  worker/src/index.js
?? worker/src/reports.js
?? worker/test/reports.test.js
?? worker/migrations/0006_user_rbac_audit.sql
?? worker/src/auth.js
```

---

## Next session

Follow **Current checkpoint** above, not the old Task 1 sequence. Safe serverless checks:

```bash
cd worker
npm run test:unit
node --test test/reports.test.js
```

Do not apply migration 0006, batch-stage the workspace, or start implementing the missing auth routes.
Legacy authentication and report integration are now verified. Next, separately plan the credit-note writer/posting repair described at the top.

**Historical priority order after Task 1 (superseded by phase-first recovery):**
1. Task 2: Party Master (unlocks receivables, statements, credit terms)
2. Task 8: Damage/Write-off + ITC Reversal (legal requirement §17(5)(h))
3. Task 4: Service Module (differentiator — Tally/Busy weak here)
4. Task 5: E-invoice (mandatory above turnover threshold)
5. Tasks 3, 6, 7, 9, 10, 11, 12, 13, 14 in parallel as resources allow

---

## ⚠️ Key Technical Decisions (Do Not Change Without Discussion)

1. **Money = Integer Paise** — `divRound(n, d) = floor((n + floor(d/2)) / d)` only rounding
2. **FIFO = Cost Remaining** — lot stores `cost_remaining_paise`, not unit cost
3. **Ledger-First** — every module generates journal entries via `buildVoucher()`; nothing bypasses ledger
4. **Two Tokens** — till token (public, catalog-read + sale-insert) vs admin token (books + settings, never in URL)
5. **Concurrency = CHECK Constraints** — not locking; loser gets 409 retryable
6. **Business Date = India Calendar** — all reports use IST midnight boundaries, half-open intervals `[from, to_exclusive)`
7. **Invoice Series = Per Device** — `A/26-27/0001` format, gapless within series
8. **Audit Trail = Immutable** — append-only, shipped to separate system eventually

---

*Original roadmap generated by Kilo Orchestrator. Resume from the current checkpoint at the top, not this historical task order.*

- Title Case follow-up (2026-12-06): item category, party-group name and group-label editors now title-case on blur using the existing `displayName` helper. Existing validation and save normalization remain authoritative; IDs, stored codes and ledger behavior are unchanged. Audit remains 26 Exists / 33 Partial / 7 Missing. `git diff --check` and XML parsing pass; Android compilation remains unavailable locally because Java is missing.
- Party Groups list recovery (2026-12-06): replaced the one-shot text dialog with a refreshable list using the existing company-scoped `GET /party-groups` path, request generation/session/admin guards, loading/empty/error states, and retry. Creation remains on the existing write flow. F-07 remains Partial; no business data or APIs changed. `git diff --check` passes; Android compilation has not been run.
- Item report recovery (2026-12-06): item activity, stock and item-by-party report dialogs can refresh in place and retry after a failed read; share actions stay disabled until a report loads. Existing report endpoints and presentation remain unchanged. F-07 remains Partial. Static diff check passes; Android compilation has not been run.
- Global Search recovery (2026-12-06): null/exception party fetches are no longer presented as “No matches.” Item/party errors offer retry, same-session saved results remain visible, and party results are cleared if the company/session changes. `git diff --check` and XML parse pass; Android compilation has not been run.
- Item details stock transactions (2026-12-06): added an inline read-only current-month movement report for the selected item, reusing company-scoped `/reports/stock` plus existing posted adjustment rows and the current report renderer. It is labeled This Month · All Godowns because the existing report has no location per movement; no movements or balances are recalculated. F-46 remains Partial for location-specific transaction filtering. Android compile unavailable locally.
- Linked-company list recovery (2026-12-06): company switcher now has refresh, loading, empty and retry states while retaining the existing link and switch actions. Empty results are no longer shown as a fetch error; requests are session-guarded. F-97 remains Partial. Android compilation unavailable locally.
- Shared Title Case application (2026-12-06): `Sections.section`, `Sections.row` titles and empty-state titles now use the shared `displayName` formatter; added `FY` and `P&L` acronym preservation. This extends formatting to shared list/detail/report surfaces without changing subtitles, amounts, identifiers or stored data. F-95 remains Partial for direct chips/buttons and remaining dynamic inputs.
- Name-input continuation (2026-12-06): company legal name, merchant UPI name and company-user display name fields now title-case on blur as well as on save. Usernames, VPA addresses and company codes retain original spelling. F-95 remains Partial for other direct inputs and standalone controls.
- Item default stock-location editor also title-cases on blur; the saved location value remains handled by the existing normalization path.
- Party balance report recovery (2026-12-06): incomplete party/balance responses remain an error state, and now include a visible Retry row that reruns the existing server report requests. The current search text remains in the search field and is reapplied after results load. No zero balances are synthesized on request failure.
- Title Case audit continuation (2026-12-06): linked-company names in the company switch dialog, business-card editor values, saved UPI beneficiary names, stock-movement event labels, and party-group labels now use displayName(); company codes, IDs and usernames retain their original text. Targeted source review and git diff --check pass. Android build verification is unavailable locally because Java is missing. F-95 remains Partial until all dynamic text surfaces are audited.

- Pull-to-refresh slice (2026-12-06): added approved AndroidX SwipeRefreshLayout 1.2.0 wrappers for Home, Items and the shared pushed-page container; Home reloads its company-scoped cache/server snapshot, Items refreshes the existing Room/server catalogue path, Dashboard reloads report snapshots, Item Details refreshes its existing server-backed inventory snapshot, and Parties, Services, Global Search and Bank Accounts rerun their existing list loaders. Refresh indicators stop on success, error, cancellation and early exits. F-07 remains Partial because other dynamic detail/report lists are not wired. Android layout XML parsing and git diff --check pass; Android compilation is unavailable locally because Java is missing.
- F-14 open sale-order Home feed (commit `5f1de64`, compile fix `cade094`, 2026-12-10): Home fetches/caches the company-scoped open sale-order report and renders open sale orders as `SO : Open · Pre-Tax`, with a direct Order Transaction Report action. Added policy regression coverage. Android CI run `48538928070` passed; the immediately preceding run failed, and the follow-up passed after making the status policy nullable-safe. Payout/payin remains open because current saved payments do not identify specific invoices reliably.
- F-97 Stock scope-safety slice (commit `050e811`, 2026-12-10): inactive-item refreshes now apply only to the company/login that requested them; bulk activate/deactivate/soft-delete work stops starting subsequent batches after a company/session switch and discards stale UI results. Existing in-flight server writes are not rolled back. No ledger or stock valuation behavior changed. Android CI run `48615243893` passed unit tests, signed Release assembly, API-token check, APK signature validation, and artifact upload; the PR-only debug assembly was skipped on branch push. `git diff --cached --check` passed. Feature audit totals remain 36 Exists / 29 Partial / 1 Missing.
- F-97 stock-adjustment scope guard (commit `5a49738`, 2026-12-11 local): the stock adjustment dialog now checks the captured company/login immediately before posting and discards the response after a scope switch. It does not alter adjustment validation or voucher behavior. GitHub Android CI run `48617323322` passed unit tests, signed Release assembly, API-token check, APK signature validation, and artifact upload. No production release was published.
- F-97 item bulk-import scope guard (commit `f1df839`, 2026-12-11 local): the item import preview, confirmation and apply flow now captures the initiating company/login. It blocks confirmation after a scope switch and discards apply results before showing messages or refreshing the catalogue in another company. A clear restart-import message is shown. Matching, reconciliation, and posting behavior are unchanged. `git diff --cached --check` passed; Android CI run `48618979943` passed unit tests, signed Release assembly, token check, APK signature validation and artifact upload.
- F-97 stock reconciliation scope guard (commit `cef0c75`, 2026-12-11 local): stock-count preview/apply now stays attached to the initiating company/login. Scope changes close/deny stale previews and prevent old results from refreshing the selected company's catalogue. The existing stock reconciliation endpoint and ledger posting behavior are unchanged. `git diff --cached --check` passed; GitHub Android CI run `48620884663` passed tests, signed Release assembly, token check, APK signature validation and artifact upload.
- F-97 item creation/photo/export scope guards (commits `9cc6f2b`, `906f53f`, 2026-12-11 local): item creation and follow-up photo upload are fenced to the company/login that opened the create flow; stale results are discarded before changing the catalogue. Stock CSV export is no longer shared after a company/login switch. GitHub Android CI run `48623714165` passed Android unit tests, signed Release assembly, token check, APK signature validation, and artifact upload. No ledger or valuation behavior changed.
- F-38 Dashboard all-time outstanding summary (commit `14e12a3`, 2026-12-11): approved additive extension to company-scoped `/reports/party-invoice-balances` returns total all-time FIFO outstanding plus up to five oldest unpaid invoices, while preserving the financial-year `invoices` array for existing callers. Android Dashboard consumes the summary and labels it all-time. No migration or posting changes. Worker baseline passed 763/763; targeted `party-ledger-http.test.js` passes 23/23 and full `npm run test:unit` passes 764/764. `node --check src/reports.js` and `git diff --check` pass. Pushed to `feat/p6-secure-onboarding`.
- Production delivery (2026-12-11): tag `v1.1.46` release workflow `48637914896` passed Android unit tests, signed APK assembly and signature validation, OTA publication, and GitHub Release upload. Asset: `https://github.com/saikatx21/hisab/releases/download/v1.1.46/hisab-v1.1.46-release.apk` (5,053,036 bytes). Worker `pos-api` deployed with Wrangler version `49352c35-8f2f-4dff-a360-7959c19f56bc`; no migration was applied. Authenticated live report smoke test is unavailable because this machine has no API_TOKEN. Feature count is 36 Exists / 29 Partial / 1 Missing; F-38 remains Partial because opening balance is not included in invoice rows.
- F-13 Home open purchase-order card slice (commits `e134658`, `c208c6b`, 2026-12-11): Home's existing cached company-scoped open-order request now includes both order types, avoiding a second request. It renders open Purchase Order cards with party/date/reference and an explicit `PO : Open · Pre-Tax` label, and opens the existing order register. The cache read falls back to the prior sale-only key so older installs retain sale-order data offline. Policy tests cover open/cancelled states and report navigation. GitHub Android run `48642828579` passed the initial change; follow-up run `48644096852` completed successfully with Android unit tests, signed Release APK assembly, signature validation, API-token check and artifact upload. No Worker/API, schema, ledger, or posting behavior changed. F-13 remains Partial; audit totals unchanged at 36 Exists / 29 Partial / 1 Missing.

### Slice 2 Worker and Android verification attempt (2026-12-19)

- Worker unit suite command `npm run test:unit -- --test-concurrency=1` passed **841/841**. Offline verifier checkpoint retries (including a lost response), complete-day prefix checks, tenant scope, signature validation, and primary-writer fencing passed in the registered suite.
- Android focused verification passed 46/46 across local sale posting, calculation, FIFO, numbering, bill snapshots, history, retry identity, schedule/readiness, sequence manifests, and device signatures. Gradle 8.13/JDK 17 completed `:app:testDebugUnitTest` with build output redirected outside OneDrive.
- Current worktree has uncommitted admin device enrollment/assignment UI and client changes in `MoreFragment.kt` / `PosApi.kt`; keep them as user-owned work and do not stage them without review.
- `adb devices -l` found no connected Android device, and this SDK has no emulator executable. Airplane-mode checkout/print/history and Android-to-Worker runtime recovery remain unverified end to end.
- **Slice 2 remains 72% implementation; 1/8 end-to-end slices complete.** No percentage increase is claimed from verification alone.

### Slice 2 whole-day verification capacity fix (2026-12-19)

- Test-first regression: 101 valid sequential sales were rejected with HTTP 400 by the verifier's 100-entry guard. Removed the count guard from Worker validation, Android WorkManager precheck, and Room's `LIMIT 101`; complete-day signed manifest and FIFO replay now retain all rows. The existing 3.5 MB Worker request limit remains; Android caps unsigned payload at 3.49 MB so the signed company/device envelope fits.
- Android Room regression confirms all 101 sequenced outbox rows are returned in order and excludes foreign-tenant rows plus a post-cutoff sale; focused `:app:testDebugUnitTest` passed 10/10 across Room outbox, scheduling, and sequence manifest tests. Worker verifier file passed 19/19, then `npm run test:unit -- --test-concurrency=1` passed 842/842. `node --check worker/src/index.js` and `node --check worker/src/local-verification.js` passed.
- Graphify refreshed after source changes: 4,925 nodes, 13,731 edges, 268 communities. SQL extraction remains unavailable because `tree_sitter_sql` is not installed.
- This checkpoint was extended by the Android manifest count-cap regression above. **Slice 2 is now 77% implemented; overall end-to-end remains 1/8.** Physical airplane-mode checkout/print/history and Android-to-Worker runtime recovery remain unproven; no emulator was installed or run.
