# POS Hybrid — Development Progress Tracker

**Last Updated:** 2026-10-24

## Current resume card — customer lookup, credit attribution, and Android checkout integrated

**Branch:** `feat/p6-customer-integration`, isolated worktree
`pos-hybrid-customer-integration`, based on `1e67d2a` from
`feat/p4-einvoice-primitives`. Both earlier worktrees and their unrelated edits
were left untouched. The reviewed lookup/migration/Android slices are committed
and pushed (`3c51d96`, `cbd3ce4`, `b41c2ba`, `c0f8626`). Android cloud verification
passed. The subsequently approved backend credit-attribution slice is also
pushed (`791c1f0`, `e65b854`). The approved Android checkout/Room slice is pushed
as `8701d79` plus schema evidence `a87417b`. Nothing has been deployed or
applied to remote D1.
Push approval does not authorize production migration or deployment.

**Approved scope:** local integration of the read-only customer lookup (Phase 6
party master + Phase 5 RBAC, spec §§9.1 and 10.2). The owner explicitly approved
restoring the unchanged historical party migration and writing/testing the new
permission-data migration. The subsequent "do next" continues local Android
entity/session integration as an online, read-only customer list. On "push and do
next phase", the owner then explicitly chose **Approve backend slice**: restore
historical 0021 and add entity-safe credit attribution in the existing sale
transaction, test and push locally, without production actions. Phase 6/spec
§§9.1–9.2 and existing ledger/security boundaries apply. Android scope also
follows §10.1. No new dependencies or tax/numbering calculations. Other party
APIs, Room cache refresh and offline customer caching remain separate.

### Completed in this worktree

- Restored `worker/migrations/0019_parties.sql` byte-for-byte from the beta
  branch. Its Git blob matches `feat/p5-auth-foundation` exactly. This supplies
  the existing party-master schema for clean local fixtures, not the complete
  historical beta migration set. The original file is not edited/re-numbered.
- Added `worker/migrations/0036_customer_lookup_permission.sql`: registers
  `customers.read` and grants it only to existing system Sales roles. Custom
  roles are not silently widened, and per-user revocations remain unchanged.
  Backfilled grants get entity-scoped migration audit events with a null actor,
  before/after permission evidence, and migration name. Repeat execution does
  not duplicate the grants or audit events. No financial rows are written.
- `worker/src/userauth.js` gives future system Sales roles the same permission;
  the permission catalogue also allows an administrator to explicitly grant it
  through the existing audited custom-role flow.
- `GET /customers` in `worker/src/index.js` requires a named session and selected
  entity, checks the resolved permission and active entity/company binding, and
  returns only active customer `{id, code, name}` rows with `Cache-Control:
  no-store`. Legacy tokens are rejected. Default-company rows, suppliers and
  private party fields are not exposed. No party write endpoint was added.
- Regression tests exposed an existing disabled-role session bug: the membership
  still supplied a role ID even when the active-role join failed. Session
  resolution now checks the joined role's active flag in both query variants.
  Disabled-role sessions fail authentication, including on `/auth/me`.

### Lookup verification (before the credit-attribution slice)

- Baseline `npm run test:unit` from `worker/`: **447/447**.
- Tests first: new lookup suite initially **4 passed / 18 failed**, principally
  missing-route 404 responses and absent migration grants. A subsequent test
  fixture mistake read a role response without its `{role}` wrapper; corrected
  the fixture to match the unchanged API contract.
- `node --test --test-reporter=dot test/customers-entity-http.test.js test/userauth.test.js test/auth-session-http.test.js`:
  **57/57 passed**.
- Final `npm run test:unit`: **472/472**, zero failures/skips (25 new tests).
- `node --check src/index.js`, `node --check src/userauth.js`, and
  `node --check test/customers-entity-http.test.js` passed.
- Coverage includes Entity A → B → A, forged company filters, inactive entity,
  mismatched company binding, inactive user/membership/role, expired/revoked
  sessions, custom-role access, per-entity revocation, minimal fields, read-only
  behavior, existing/new Sales roles, repeatable migration and rollback on
  permission-grant or audit failure. SQLite fixtures enforce foreign keys.
- The tests apply migration SQL only to disposable in-memory SQLite. They do not
  constitute a Wrangler/D1 migration smoke test or production acceptance.

### Android read-only client — cloud build verified

- `android/app/src/main/java/com/example/pos/customer/CustomerLookup.kt` adds the
  minimal customer model, strict ID/field validation, explicit failure outcomes,
  and a session-bound request handle. No customer data or handles are persisted.
- `android/app/src/main/java/com/example/pos/net/PosApi.kt` uses only the captured
  named-session bearer for `/customers`; no till-token, `/parties`, or default
  entity fallback. Server permissions remain authoritative, including explicitly
  granted custom roles. Missing/denied/unavailable/network/malformed responses
  are not silently represented as an empty list.
- Lookup calls and login/logout/entity-selection operations share a lock on IO
  threads. This matters because the server stores entity selection on the bearer
  session: capturing the bearer alone does not isolate concurrent selection.
  UI-side request capture/identity checks never wait for that network lock.
- Entity selection now clears the old selected context (including old encrypted
  saved context) before sending the request. A failed/lost response leaves it
  unselected until the operator retries. The old "previous workspace remains
  active" message was incorrect for an ambiguous network outcome and is updated.
  Logout clears local access before attempting remote revocation.
- `android/app/src/main/java/com/example/pos/ui/shell/MoreFragment.kt` replaces
  the Parties placeholder with **More → Customers**: active names/codes for the
  selected entity, a Refresh action, and distinct loading/empty/access/error
  states. Rows are read-only, not a checkout selection. The dialog drops its rows
  and cancels its UI job on dismissal/background/view destruction; late results
  from a different session or entity are rejected.
- UI resources: `dialog_party_access.xml`, `strings_party.xml`, and the entity
  selection failure message in `strings.xml`, under `android/app/src/main/res/`.
- At the read-only slice, Room remained version 5; the later approved checkout
  slice raises it safely to version 6 below. No signing, package ID or build
  dependency changed.

**Actual checks (2026-10-23):**

- `worker/`: `npm run test:unit` passed **472/472**, both baseline and final.
- Tests-first boundary run: **23 tests / 9 expected failures** against the initial
  pass-through lookup scaffold (missing guards/serialization/error handling).
- Final standalone Kotlin 2.0.20/JVM 17 compilation + JUnit 4.13.2:
  `org.junit.runner.JUnitCore com.example.pos.SessionAuthPolicyTest com.example.pos.CustomerLookupTest`
  passed **33/33** (6 existing auth + 27 new customer tests). Used cached compiler
  and test dependencies; no installation. Output is ignored
  `android/build/customer-integration-tests.jar`.
- New tests cover no-session/unselected/invalid context, token isolation,
  A → B → A, same-valued replacement sessions, stale responses, server denial,
  refresh after revocation, interrupted selection, serialized requests, strict
  IDs, duplicate rows, empty results and Unicode. They exercise the pure request
  coordinator/model, not Android lifecycle, Keystore or OkHttp instrumentation.
- XML validation: all **70** resource XML files parsed; base string names unique;
  referenced customer view IDs/string resources resolve. `git diff --check` passed.
- Full Android verification subsequently **passed** on GitHub Actions run
  **40024976499**, commit `c0f8626dcd73826083a41515406b47953a06f275`:
  `gradle :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon`
  (existing CI supplies its API configuration). No local APK build was claimed.
- Artifact **hisab-ui-debug-62**, ID **12532327369**, contains the debug APK and
  verification reports; retention is three days. Run:
  https://github.com/saikatx21/hisab/actions/runs/40024976499
  Artifact:
  https://github.com/saikatx21/hisab/actions/runs/40024976499/artifacts/12532327369
- **Not run:** device UI, live customer HTTP acceptance, or beta-61 queue upgrade.
  Do not install APK 62 over beta 61 with pending sales: the divergent Room 4 → 5
  upgrade still needs review/testing. Use a separate disposable test installation.
  The production Worker still lacks this undeployed customer integration.

### Backend credit attribution — approved, verified and pushed

- `791c1f0` restores `worker/migrations/0021_party_invoices.sql` **byte-identical**
  to the historical beta migration (Git blob equality verified). It was already
  recorded in production according to the earlier read-only inspection. No
  historical migration was rewritten, and no remote migration was executed.
- `e65b854` updates `worker/src/index.js`, `worker/package.json`,
  `worker/test/customer-credit-http.test.js`, and the API contract in
  `worker/README.md`.
- `POST /sales` accepts optional, strictly numeric safe-integer `party_id` only
  on fully credit sales, with a named selected-entity session and both sales and
  customer permissions. Supplier/inactive/foreign/default-company customer links,
  legacy credentials and non-credit/mixed-settlement links are rejected.
- Attribution uses the server-computed receivable and the posted voucher's date.
  It shares the existing transaction with stock, numbering and the one original
  journal, plus an authenticated `sale.customer.attributed` audit event. Customer
  and entity eligibility are rechecked inside that transaction. Attribution or
  audit failure rolls everything back, rather than posting an unlinked sale.
- Existing sale journal accounts/amounts are unchanged: credit still debits
  Debtors and credits the existing revenue/output-tax lines, with existing
  COGS/stock/rounding treatment. There is **no second receivable journal**.
- Both early and unique-conflict retry paths compare the committed attribution.
  A retry cannot change/remove a customer or backfill an already unlinked sale.
  An identical committed retry survives sold-out stock, customer deactivation
  and a later FY lock, provided access remains valid. This does not introduce a
  general payload fingerprint; existing non-customer retry semantics remain.
- Missing/null `party_id` preserves old unlinked cash/credit behavior. The
  Android checkout wiring is described and verified in the later Room 5→6
  section below. The existing globally unique sale reference remains unchanged;
  cross-entity collisions do not report another entity's sale as a successful
  duplicate.

**Checks:**
- Baseline: `npm run test:unit` **472/472**.
- Tests first: after correcting a fixture import to the existing `fyLabel`
  export, the first **19** behavioral tests failed because the old handler
  silently ignored customer attribution/validation. Those failures are fixed.
- `node --check src/index.js` and
  `node --check test/customer-credit-http.test.js`: passed.
- `node --test --test-reporter=dot test/customer-credit-http.test.js`:
  **50/50 passed**. Coverage includes goods, service-only/hybrid sales, intra-state
  and inter-state tax invariants, exact journal/trial balance, audit identity and
  immutability, entity isolation, permissions, retries/write races, FY-lock races,
  eligibility changes, rollback, gap-free numbering after failure and legacy use.
- Final `npm run test:unit`: **522/522**, no failures/skips. Tests use disposable
  in-memory SQLite/D1 adapters, not production writes or native remote D1 smoke.
- `git diff --check` passed. No Android sources changed after the green cloud run.

### Android customer checkout — Room 5→6, implemented and cloud-verified

- `android/app/src/main/java/com/example/pos/data/Db.kt` adds nullable
  `SaleEntity.partyId` and `MIGRATION_5_6`, registered after the hardened
  `MIGRATION_4_5`. The migration is a single additive nullable column, so all
  existing entity-scoped pending/failed/synced rows retain company, payment,
  retry, stock-reservation and failure evidence. No destructive fallback or
  queue rewrite is used.
- `android/app/src/main/java/com/example/pos/MainActivity.kt` adds a credit-only
  customer selector. Credit checkout requires a positive customer; cash, bank,
  card, UPI and split modes clear stale attribution. The selected customer is
  captured into `SaleEntity` before asynchronous queue insertion and is cleared
  after checkout. The picker is bound to a non-secret session/entity scope key;
  logout, login, entity switching, expired access and stale lookup responses
  invalidate it. Activity recreation can retain the ID/name only when that scope
  still matches; no bearer token is saved in instance state.
- `SessionAuthPolicy`/`SessionStore` persist a random non-secret lookup identity
  inside the existing encrypted session blob. Older blobs without it receive a
  new identity. This is UI invalidation metadata, not a credential or server
  authorization decision.
- `android/app/src/main/java/com/example/pos/net/PosApi.kt` sends `party_id` only
  when the queued row is a credit sale with a customer ID. Retries use the same
  durable row; non-credit modes cannot accidentally carry a stale customer.
- `CreditSalePolicy.kt` and its tests keep the client boundary explicit. The
  Worker remains authoritative for active customer, entity, permission, ledger,
  tax, numbering, idempotency and FY-lock checks.
- Checked-in Room schema evidence:
  `android/app/schemas/com.example.pos.data.PosDb/6.json`. It matches the
  CI-generated schema JSON from the verification artifact exactly. The older
  repository has historical schema files for versions 2 and 3; versions 4/5
  were not previously checked in, so the 5→6 migration was additionally checked
  against the actual current entity definitions and a queue-preservation SQLite
  fixture. The Android CI build validates the current Room model and migration
  registration at compile/test time; a physical device upgrade remains open.

**Android checkout checks (2026-10-24):**

- Standalone Kotlin/JUnit 4.13.2: **38/38 passed** across session identity,
  entity-scoped lookup and credit-sale policy tests.
- XML/resource validation: all **70** resource XML files parse, string/view
  references resolve, and `git diff --check` passes.
- SQLite migration fixture preserved pending credit and failed cash rows,
  including entity scope, payment mode, failure code and attempt count, after
  `ALTER TABLE sales ADD COLUMN partyId INTEGER`.
- Worker regression after the Android changes: `npm run test:unit` **522/522**.
- GitHub Actions run **40089747382** on `8701d79` passed
  `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`.
- Final GitHub Actions run **40090371349** on `a87417b` (including checked-in
  schema 6 and schema artifact upload) passed the same commands. Artifact
  **hisab-ui-debug-64**, ID **12559290153**, contains the debug APK, reports and
  generated Room schemas. Run:
  https://github.com/saikatx21/hisab/actions/runs/40090371349
  Artifact:
  https://github.com/saikatx21/hisab/actions/runs/40090371349/artifacts/12559290153
- **Not run:** physical device UI, real customer HTTP acceptance, or a live
  financial sale. APK 64 is not production-compatible until the Worker migration
  0036/party history rollout is separately approved and applied in order.

### Disposable device acceptance attempt (2026-10-24)

- Downloaded final artifact **hisab-ui-debug-64** locally from run
  `40090371349`. The archive contains `app-debug.apk` (8,074,661 bytes), unit
  test reports, lint output and Room schemas 2, 3 and 6. The APK is a debug
  build only; it is not a production release or a migration authorization.
- Physical acceptance could not run in this Linux workspace: `adb`, `emulator`,
  `sdkmanager`, Gradle on PATH and an attached Android device/emulator are all
  unavailable. OmniRush computer discovery also reports no controllable screen
  or running app. I did not install, uninstall, or attempt a financial sale.
- Required disposable acceptance sequence remains:
  1. Install APK 64 on a separate `com.hisab.pos.debug` test installation; do
     not replace beta 61 when pending queued sales exist.
  2. Sign in, select Entity A, open More → Customers, then select Credit in Sell
     and choose an active customer. Rotate/recreate the Activity and confirm the
     same selected customer remains only for the same session/entity.
  3. Switch A → B and confirm the customer is cleared; verify B’s customer list
     cannot expose A’s rows. Log out/re-login and confirm the old selection is
     cleared. Test no entity, forbidden, offline, expired-session and failed
     entity-selection states.
  4. Queue one credit sale without network and inspect the local queue: customer
     ID remains with the row. Change the mode to cash/UPI/split and confirm no
     stale `party_id` is sent. Reconnect only to an approved fixture API and
     verify one successful upload/retry; do not create a production financial
     record.
- **Decision needed:** provide an authorized Android device/emulator with ADB,
  or run this checklist externally and return the results. No code or rollout
  decision is blocked beyond that environment requirement.

### Next steps / rollout gates

1. Next bounded step: perform disposable **device UI acceptance** of More →
   Customers and Sell → Credit → Select customer using a reviewed fixture API;
   verify A → B switching, logout/re-login, Activity recreation, failed lookup,
   failed entity selection, queue persistence and customer-required checkout.
   Do not make a production financial sale for this acceptance.
2. Before deployment, review and explicitly approve applying **0036 before the
   new Worker code**: new-entity role seeding references the permission catalogue.
   Do not blindly apply all migrations or include the forbidden 0006 draft.
3. Before production rollout, review and explicitly approve migration ordering:
   ensure the target D1 registry contains the historical party tables and apply
   only the reviewed permission data before code that depends on `customers.read`.
   No remote migration/deployment has occurred in this session.
4. Party create/ledger/settlement APIs and customer credit-note/refund statement
   reconciliation are not ported to this branch. Do not advertise complete party
   balances, credit checkout, or Phase 6 completion from this attribution slice.
5. Remote inspection in the preceding reconciliation confirmed version
   `3eb37954-207f-4a4c-adb6-565497489877` at 100% traffic, deployed **2026-10-22**
   (the older October 17 date below is historical/inaccurate). Remote D1 already
   recorded 0019 and the other beta party migrations, but lacked customers.read.
   That was a read-only check, not authorization to migrate or deploy now.

**Compliance questions:** none new; existing tax/posting calculations were retained. The whole Android
credit-sale integration and production rollout remain incomplete.

## Historical resume card — Phase 5 audit/lock hardening

The entity-scoped numbering change remains live. Phase 5 now also has additive
financial-year locking and posted-ledger immutability in migration
`0035_financial_year_lock_immutability.sql`. Named owner/admin sessions can
lock an entity's FY through `/financial-year-locks`; locks are monotonic,
entity-scoped, and audit-recorded. Voucher headers/lines and authentication
audit events are database-protected against updates/deletes, and posting paths
check the selected entity's lock before creating voucher evidence.

- `cd worker && npm run test:unit`: **447/447 passed** after lock and
  immutability changes.
- `node --check src/index.js` and `git diff --check` passed.
- `npm run migrate` applied migration `0035` remotely; a second migration-list
  check reports **No migrations to apply**.
- Remote schema checks confirm the entity-scoped `invoice_series` primary key,
  document-number indexes, and the 0035 lock/immutability triggers.
- Worker `pos-api` was deployed as version
  `3eb37954-207f-4a4c-adb6-565497489877` on 2026-10-17.
- Production read-only smoke checks passed for login, entity selection,
  financial-year-lock listing, audit listing, and logout/session revocation.
  No financial records were created.
- Added the read-only entity-scoped `/reports/bank-book` report for account
  `1010`, reusing the existing Cash Book period/running-balance contract;
  `npm run test:unit` now passes **437/437**.
- Settings writes now audit the changed keys atomically with the settings
  mutation when the active audit schema is available. Named sessions record the
  server-derived actor; legacy compatibility retains a null actor with an
  explicit auth-type marker.
- Item create, update, and soft-deactivation now use the same atomic audit
  pattern with entity-scoped before/after snapshots. Production read-only
  smoke checks passed for the deployed catalog and audit routes.
- Service rate-card creation and soft-deactivation now also use atomic,
  entity-scoped audit events.
- Entity user deactivation and owner-role changes now preserve the invariant
  that at least one active owner remains, and non-owners cannot deactivate an
  owner/admin membership.
- Session revocation now verifies entity membership and updates sessions plus
  its `user.sessions.revoked` audit event in one D1 batch; a regression test
  proves an audit failure rolls back the revocation. Production unauthenticated
  smoke checks returned 401 for protected catalog, lock, and Bank Book routes;
  `OPTIONS /auth/login` returned 200.
- Custom role creation, role-permission changes, entity role assignment,
  permission overrides, and new-user membership creation now include their
  audit insert in the same D1 batch. Five failure-injection regressions prove
  these access mutations roll back when the audit insert fails.
- The legacy non-entity `PATCH /auth/users/:id` compatibility path now also
  batches its user update with `user.updated` audit evidence. A regression test
  covers rollback when the audit insert fails.
- The reports portal now exposes the entity-scoped Bank Book beside Cash Book,
  with the same IST period controls, receipt/payment/running-balance rows,
  opening and closing KPIs, and JSON download path.
- Android offline-sync hardening now captures a queued sale and its cached stock
  reservation in one Room transaction; goods decrement only when the scoped
  cached quantity is available, while services remain stockless. Named sessions
  and selected entities are encrypted at rest with an Android Keystore-backed
  AES-GCM key so WorkManager can resume after process death without storing a
  password or plaintext bearer.
- Sync responses now distinguish stored/idempotent success, retryable
  408/425/429/5xx responses, authentication recovery, and permanent 4xx
  rejection. Entity-specific WorkManager names prevent one selected entity's
  queue from being run under another entity. Permanent failures retain bounded
  HTTP/message evidence, attempt count, and last-attempt time in Room migration
  `4 -> 5`.
- Added `SyncOutcomePolicyTest` coverage for those HTTP outcome classes. Android
  build/test execution remains unavailable here because `android/gradlew`,
  system `gradle`, and `kotlinc` are absent; Room schema version 5 must be
  generated and verified by the cloud Android workflow.
- Project Budgets now honors the reports portal's `from`/`to` business-date
  controls when summing captured timesheet cost, returns the applied period,
  and rejects malformed or reversed periods. Targeted project HTTP tests cover
  in-range filtering, company isolation, and invalid dates.
- Production unauthenticated smoke checks after the budget deployment returned
  401 for catalog, Project Budgets, and Bank Book routes; `OPTIONS /auth/login`
  returned 200. No production data was created or changed.
- The test entity is persistent because no supported entity-delete route exists;
  do not use direct destructive D1 deletion without a separately approved
  cleanup plan.
- Android cloud Gradle verification remains unavailable in this checkout; the
  deployed Worker and remote D1 have now been verified.

**Next action:** run the Android cloud workflow for the offline-sync slice,
review its generated Room schema version 5, and then complete the remaining
budgeting/variance review. The current project-budget report is read-only and
timesheet-cost based.
Keep the unrelated `ServiceApi.kt` and e-invoice contract changes unstaged.

## Phase 5 in-app entity and role workspace — 2026-10-15

The named-user foundation now has an in-app multi-entity onboarding path. A
global login account can create entities, becomes the owner of each entity, and
can select the active entity from the browser admin workspace. Entity selection
is stored on the server-side session; the Worker binds the existing company
scope from that session before calling ledger/report handlers.

- `0027_entities_roles_memberships.sql` adds the entity catalog, entity-scoped
  system/custom roles, permission catalog, memberships, and entity-bound
  sessions. The user does not submit `company_id` to financial routes.
- `0028_entity_user_permission_overrides.sql` keeps direct grant/revoke
  overrides entity-scoped while preserving the legacy global override table for
  pre-entity compatibility.
- `/entities`, `/entities/:id/select`, `/auth/roles`, and the entity-scoped
  `/auth/users` routes now create/select entities, define custom roles, add
  users, assign memberships, update active status, apply overrides, and revoke
  sessions. Custom roles accept only the server allowlist and cannot grant
  `admin.all`.
- `web/admin.html` and `web/admin.js` now provide first-account registration,
  entity creation/selection, role creation, user creation, role assignment,
  overrides, and session revocation. The named session remains tab-memory only.
- Added cross-entity regression coverage proving direct permission overrides do
  not leak between selected entities. Existing legacy auth compatibility remains
  covered.

- `cd worker && npm run test:unit`: **425/425 passed**.
- Targeted auth/entity/refund tests: **14/14 passed**.
- `node --check src/index.js`, `node --check src/userauth.js`, and
  `node --check ../web/admin.js` passed.
- `git diff --check` passed.

Cloudflare Pages/Worker deployment is intentionally not done yet. Wrangler is
not authenticated in this environment, and deployment waits until the full
onboarding and isolation flow is accepted. Android cloud verification is also
still required; this checkout has no local `gradlew`.

The attempted disposable local migration smoke check is currently blocked by
the local Wrangler/workerd runtime: `npm run migrate:local` reached the local
D1 database and then failed with `write EPIPE`; the accompanying process
reported a native tcmalloc virtual-address allocation failure. The in-memory
Worker suite remains the verified fallback until the local Wrangler runtime is
usable.

### Phase 5 Slice 1 — entity-scoped settings boundary

Added `0029_entity_settings.sql` and the shared `worker/src/settings.js`
compatibility layer. New entities copy the legacy settings defaults into their
own `(company_id, key)` rows; selected entity sessions read and write those
rows, while one-company fixtures and legacy deployments continue to use the
old `settings` table until the remaining financial tables are migrated.

Updated Worker settings consumers, transaction settings, report FY defaults,
and GST-return settings to use the server-derived entity company context. Added
a regression test proving two selected entities retain independent legal names
after updates.

- Targeted settings/auth/report/GSTR tests: **54/54 passed**.
- Full Worker unit suite: **426/426 passed**.
- Syntax checks and `git diff --check` passed.

This slice intentionally does not claim full financial isolation yet. Products,
sales, purchases, stock, vouchers, and reports still require the subsequent
entity-scope slices before multi-entity production use.

### Phase 5 Slice 2 — entity-scoped authentication audit viewer

Added `GET /auth/audit`, restricted to a named session with `users.manage`,
which returns only audit events for the selected entity. Pagination is bounded,
actor and target usernames are server-derived, and stored before/after JSON is
parsed without exposing the raw JSON columns. The admin workspace now has an
explicit Access audit viewer and refresh action.

Added coverage for legacy-token denial, selected-entity isolation, pagination
validation, and the visible access-audit surface. No financial document data is
changed by this viewer.

- Targeted auth/entity/refund tests: **16/16 passed**.
- Full Worker unit suite: **427/427 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 3 — reports entity selection

The reports portal now selects an entity through `POST /entities/:id/select`
before opening any report. It verifies the selected session with `/auth/me`,
shows the available entities, and allows switching the server-side entity
context without accepting a client-supplied company id. This closes the prior
portal gap where a login response with entity memberships but no selected entity
was rejected before report access could be opened.

- `node --check ../web/reports.js` and `node --check ../web/admin.js` passed.
- Full Worker unit suite: **427/427 passed**.
- `git diff --check` passed.

### Phase 5 Slice 4 — project budget versus captured cost

Added `GET /reports/project-budgets`, scoped by the server-derived company
context and protected by `reports.view`. It compares each project’s optional
integer-paise budget with captured timesheet cost using the frozen rate snapshot
multiplied by minutes, and reports billable/non-billable minutes. The response
explicitly says that service invoices and WIP are excluded from this cost basis.

The reports portal now exposes a Project Budgets tab with totals and per-project
variance. Cross-company isolation, integer-paise output, and the empty-project
case are covered.

- Targeted project/auth tests: **27/27 passed**.
- Full Worker unit suite: **428/428 passed**.
- Syntax checks and `git diff --check` passed.

This is a reporting/control surface only. It does not enforce budgets or post
anything to the ledger.

### Phase 5 Slice 5 — catalog entity boundary

Added `0030_product_entity_scope.sql` with an additive `products.company_id`
 column and index. Catalog listing, item creation, item updates, soft
 deactivation, sales catalog resolution, purchase catalog resolution, service
 listing, image ownership, and opening-stock item ownership now use the selected
 server-side entity when the new column is available, while older one-company
 fixtures remain compatible through a schema capability check.

Added a regression test that creates an item in Entity A and verifies it is not
 returned by Entity B’s `/items` listing, and a direct cross-entity sale attempt
 is rejected. This slice does not yet scope persisted sales, stock lots,
 purchases, vouchers, or FIFO; those remain the next financial-isolation slices.

- Catalog/auth targeted tests: **13/13 passed**.
- Full Worker unit suite: **429/429 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 6 — persisted sales entity boundary

Added `0031_sales_entity_scope.sql` with additive `company_id` columns on
`sales`, `sale_payments`, and `credit_notes`, plus company/date indexes. Sale
creation writes the server-derived entity, sale idempotency is checked within
that entity, and history/detail/print routes no longer expose another entity’s
sale. Purchase/catalog resolution and commercial credit-note source reads use
the same capability-aware scope where their direct sales lookup is involved.

Added a two-entity regression test covering sale creation, history isolation,
bill/detail isolation, cross-entity retry behavior, and same-entity idempotent
retry. Legacy fixtures without the new columns continue through the existing
schema-capability fallback.

- Targeted auth/sales/refund tests: **30/30 passed**.
- Full Worker unit suite: **430/430 passed**.
- Syntax checks and `git diff --check` passed.

Reports/GSTR queries, stock lots, FIFO allocations, vouchers, and sale-line
foreign-key scope still need follow-up slices before full multi-entity financial
isolation can be claimed.

### Phase 5 Slice 8 — stock-lot and FIFO entity boundary

Added `0032_stock_lot_entity_scope.sql` with an additive `stock_lots.company_id`
column and FIFO index. Sale consumption, supplier-return planning, opening-stock
lots, purchase-created lots, current stock snapshots, historical stock events,
stock-register products, and stock-integrity FIFO totals now use the selected
entity when the new column exists. Legacy/unit fixtures retain the capability
fallback.

Added a regression test proving an Entity A lot appears in Entity A’s stock
report but not Entity B’s report. Existing FIFO arithmetic and report tests
remain green.

- Targeted stock/auth/report tests: **43/43 passed**.
- Full Worker unit suite: **431/431 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 9 — voucher and ledger report entity boundary

Added `0033_voucher_entity_scope.sql` with an additive `vouchers.company_id`
column and index. All Worker-generated voucher statements now write the
server-derived entity when the column is available; legacy fixtures retain the
capability fallback. Trial balance, P&L, balance sheet account rolls, cash
book, day book, stock-integrity ledger comparison, and GSTR-3B ledger reads now
filter the selected entity’s vouchers.

The persisted-sales cross-entity regression now also checks that Entity B cannot
see Entity A’s revenue account in trial balance or Entity A’s day-book voucher.

- Targeted ledger/report/auth tests: **68/68 passed**.
- Full Worker unit suite: **431/431 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 10 — purchase register and supplier-return boundary

The purchase register now filters purchase headers by the selected server-side
entity and filters the stock-lot aggregation used for its carrying-value column
by the same entity. This prevents a purchase from another entity appearing in
the register or contributing stock value. Supplier debit-note source selection
was already parent-scoped by `purchases.company_id`; the new HTTP regression
also proves an entity cannot return another entity's purchase line or purchase.

- Targeted purchase/auth/report tests: **47/47 passed**.
- Full Worker unit suite: **432/432 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 11 — credit-note entity persistence boundary

Credit-note creation now writes the server-derived entity into the additive
`credit_notes.company_id` column when that capability is present. Older
0001–0005 fixtures continue to use the legacy insert shape. The HTTP regression
creates a sale and credit note in Entity A, verifies the stored company marker,
and proves Entity B's sales register cannot see the note.

- Targeted credit-note/entity tests: **29/29 passed**.
- Full Worker unit suite: **433/433 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 12 — stock report and reconciliation entity boundary

The current-stock drill-down now scopes both products and stock lots by the
selected entity, so `current_lots` cannot expose another entity's catalog
identity. Stock-register reconciliation now passes the selected company into
the FIFO-versus-ledger check. The P&L zero-cost opening-stock caveat now scopes
its sale and lot evidence as well; it cannot be triggered by another entity's
zero-cost sale.

- Targeted stock/report/entity tests: **48/48 passed**.
- Full Worker unit suite: **433/433 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 13 — catalog update entity boundary

Fixed item updates to include the same capability-aware entity predicate used by
the scoped lookup. The previous statement supplied an entity bind without a
matching SQL placeholder, so entity-local PATCH requests failed; it also lacked
the defense-in-depth update predicate. The catalog regression now proves that a
selected entity cannot rename another entity's item while a local update
succeeds and persists.

- Targeted catalog/entity tests: **17/17 passed**.
- Full Worker unit suite: **433/433 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 14 — service product lookup entity boundary

Timesheet capture and point-in-time service invoice pricing now resolve service
products through the selected server-side entity. A service item from Entity A
cannot be attached to an Entity B timesheet or invoice, while older fixtures
without the additive product scope continue through the capability fallback.

- Targeted service/entity tests: **52/52 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 15 — live return provenance entity boundary

Supplier-return FIFO planning now receives the selected company from the live
debit-note route. Credit-note allocation planning now scopes candidate COGS
allocations through their parent sale, and physical stock-lot provenance reads,
restoration updates, and the deferred new-lot copy path carry the selected
entity predicate. Legacy refund fixtures continue through capability-aware
fallbacks when `sales.company_id` or `stock_lots.company_id` is absent.

- Targeted return/entity tests: **59/59 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 16 — service voucher verification boundary

Service WIP release and TDS receipt flows now verify the corresponding posted
service-invoice voucher through the selected entity's capability-aware voucher
scope. This keeps the posted-evidence check aligned with the already scoped
service-invoice parent lookup while retaining legacy single-company fixtures.

- Targeted service posting tests: **31/31 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 17 — credit-note concurrency guard entity boundary

Credit-note batch concurrency assertions now apply the selected entity scope to
the count/sum of prior notes, the over-return guard, and duplicate-result reads.
This keeps retry and concurrent-return checks from aggregating a different
entity's credit-note evidence while preserving the legacy schema fallback.

- Targeted credit-note/entity tests: **30/30 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 18 — return child-provenance entity boundary

Supplier debit-note line resolution now validates the referenced product through
the selected entity scope. Credit-note sale-line resolution now joins the
selected entity's parent sale rather than reading child rows by reference alone.
This keeps return documents from snapshotting a child row whose parent/product
provenance belongs to another entity, with legacy fallback preserved.

- Targeted return/entity tests: **36/36 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 19 — stock-lot join and supplier-return mutation boundary

Legacy `/products` and full `/items` catalog stock aggregates, plus item
deactivation stock checks, now filter joined lots by the selected entity. The
supplier-return FIFO update now includes the same capability-aware lot scope as
its read and snapshot assertion, preventing a mismatched lot marker from being
mutated by a return batch.

Regression coverage adds an Entity A product with an Entity B lot marker and
proves Entity A sees zero stock for that product and can deactivate it rather
than treating Entity B's lot as its own.

- Targeted entity/return tests: **24/24 passed**.
- Full Worker unit suite: **434/434 passed**.
- Syntax checks and `git diff --check` passed.

### Phase 5 Slice 20 — Android entity session and offline cache boundary

The Android named-session client now parses entity memberships from login,
selects an entity through `POST /entities/:id/select`, and retains the selected
server company context in memory. The More workspace exposes an entity picker;
switching or signing out recreates the activity so the active catalog and queue
context cannot remain on screen accidentally.

Room schema version 4 keys cached products and queued sales by `companyId`.
`MIGRATION_3_4` preserves unsynced legacy rows under the explicit `legacy`
scope, and all catalog, queue, stock-decrement, retry, and sync-worker reads
now require the active cache company. The server session remains in memory;
no bearer token is persisted to plaintext storage.

- Android pure auth/entity regression coverage added in `SessionAuthPolicyTest`.
- Local Android Gradle verification unavailable: this checkout has no
  `android/gradlew`, system Gradle, or `kotlinc`.

### Phase 5 Slice 21 — image entity boundary

Named-session image query tokens now resolve through the server session and bind
the selected company before route handling. Scoped product deployments verify
that the requested item has an image in the selected entity before reading R2;
an Entity B session cannot fetch Entity A's image. Legacy schemas retain the
previous direct image-key fallback for compatibility.

- Cross-entity image access is covered in the HTTP auth/entity regression.
- Full Worker unit suite: **434/434 passed**.
- Worker syntax checks and `git diff --check` passed.

### Phase 5 Slice 7 — entity-scoped sales registers and GST export reads

Updated the sales register and provider-neutral GSTR-1 read builders to apply
the selected company scope when the additive `company_id` columns are present.
This covers GSTR preflight, B2C/B2B rows, HSN summaries, document issue ranges,
registered credit-note rows, and sales-register credit notes. Simplified report
fixtures without the new columns continue to run through a safe capability
fallback.

Added an HTTP regression assertion that Entity B cannot see Entity A’s sale in
the sales register or GSTR-1 output after switching the named session.

- Targeted GSTR/report/auth tests: **39/39 passed**.
- Full Worker unit suite: **430/430 passed**.
- Syntax checks and `git diff --check` passed.

## Phase 4 e-invoice evidence slice — 2026-10-15

Added migration `0024_einvoice_evidence.sql` with provider-neutral document,
attempt, and event evidence tables. Attempts and event history are append-only
at the database boundary; no provider payload, credential, threshold, IRN
generation, QR reconstruction, or ledger posting was added.

Added admin-protected Worker read routes:

- `GET /compliance/e-invoices` — company-scoped, paginated register with source,
  status, and document-date filters.
- `GET /compliance/e-invoices/:id` — company-scoped redacted detail with attempt
  and event projections; raw response and signed-QR references are not returned.

Added `worker/test/einvoice-http.test.js` covering till denial, tenant
isolation, filters, redaction, unknown IDs, malformed IDs, and append-only
database triggers.

- `cd worker && npm run test:unit`: **411/411 passed**.
- `node --check src/index.js` and `node --check test/einvoice-http.test.js` passed.
- `git diff --check` passed.

Provider-backed submission, status refresh, cancellation, applicability
configuration, and the narrower user-session `compliance.read` permission remain
out of scope until provider/owner/CA decisions are confirmed.

## Phase 5 authentication foundation — 2026-10-15

The next phase now has a bounded named-user foundation without touching the
deferred `0006_user_rbac_audit.sql` draft:

- `worker/migrations/0025_auth_users_sessions.sql` adds company-scoped users and
  revocable sessions without ledger writes.
- `worker/src/userauth.js` validates credentials, stores PBKDF2 password hashes,
  issues opaque expiring bearer tokens, enforces lockout, and derives role
  permissions on the server.
- Worker routes now support `POST /auth/register`, `POST /auth/login`,
  `POST /auth/logout`, and `GET /auth/me`.
- Existing till/admin tokens remain compatible; named sessions are resolved only
  after legacy credentials fail, and session company scope is checked server-side.
- Android `PosApi` can log in, hold the session only in memory, log out, and use
  the named session for subsequent API requests. The compiled till token remains
  available for the legacy counter flow.
- Android More → User access now provides the sign-in/sign-out interaction. It
  does not persist the session token, and it does not pretend that a locked
  report is available merely because the user is signed in.
- Browser `admin.html` and `reports.html` now use named-user login sessions
  instead of pasted shared admin tokens. Sessions remain tab-memory only and
  are revoked through `/auth/logout`; the till `index.html` and `config.js`
  still use only the restricted POS token.
- `worker/migrations/0026_auth_user_permissions.sql` adds per-user grant/revoke
  overrides and append-only authentication audit events. Owner/admin user APIs
  now list users, update roles/active status, update permission overrides, and
  revoke a user’s sessions. The web admin page exposes these controls.

The server protects high-risk access changes: only an owner may grant or revoke
`admin.all`, only an owner may create owner/admin users, at least one active
owner must remain, and user-management routes require a named owner/admin
session rather than the shared legacy admin token.

Role defaults are conservative: only owner/admin receive `admin.all`, which is
currently what unlocks the compliance register. Accountant/auditor access to
`compliance.read` is intentionally not guessed.

- Worker unit suite: **420/420 passed**.
- Android local Gradle verification is unavailable in this WSL checkout because
  the repository does not contain `gradlew`; cloud Android verification remains
  required.

## Phase 4 e-invoice frontend checkpoint — 2026-10-15

### Provider-neutral identity primitives — 2026-10-15

Added `classifyEInvoiceResponse`, a provider-neutral transport classifier that
keeps success, malformed success, authorization, integration unavailable,
idempotency conflict, provider validation, rate limiting, and provider outage
distinct. It prevents a future register from treating failed compliance calls
as an empty successful result.

Added `worker/src/einvoice.js` and `worker/test/einvoice.test.js` for the
provider-neutral source-document identity boundary. It normalizes the tenant,
GSTIN/entity, source reference, document number, and document date; emits a
stable canonical JSON identity; and computes a SHA-256 fingerprint for future
idempotency/evidence storage. It does not know an IRP/GSP schema, applicability
threshold, provider response, QR format, e-way rule, or ledger behavior.

- Targeted tests: **7/7 passed**.
- Full Worker unit suite: **408/408 passed**.
- `node --check src/einvoice.js` passed.

### Contract design checkpoint — 2026-10-15

`docs/phase4-einvoice-contract.md` records the provider-neutral contract
proposal for the next data-bearing e-invoice slice. It is explicitly
**PROPOSED — NOT IMPLEMENTED**: no route, migration, threshold, provider,
credential, IRN, signed QR, e-way status, or posting behavior was added. The
document defines candidate evidence fields, permissions, response classes,
idempotency, adapter boundaries, Android states, and the decisions that must be
confirmed by the owner/provider/CA first.

The next approved Phase 4 slice is e-invoice. This branch adds the truthful
Books → GST reporting access boundary for **E-invoice / IRN register**. It is a
locked, non-posting row only: this checkout has no Worker e-invoice/IRN route or
provider response contract, so the Android client does not invent IRNs, signed
QR payloads, applicability thresholds, e-way status, or compliance success.

- Changed `BooksFragment`, `strings.xml`, and the Android workflow trigger so
  this branch receives cloud verification.
- No Worker route, migration, tax calculation, invoice posting, QR dependency,
  or provider credential was added.
- The next data-bearing e-invoice screen requires an approved server contract:
  route, permission, provider, response fields, status lifecycle, and
  date-effective applicability configuration.

**Branch:** `feat/p4-einvoice-primitives` (Phase 4 primitives branch)

## Main-phase frontend checkpoint — service workspace — 2026-10-15

The Android Phase 3 service workspace now reads the existing service master and
capture routes without posting: services, date-effective rate cards, projects,
and timesheets. It also keeps locally cached service items visible when the API
is unavailable. No billing, WIP, revenue-recognition, create/edit, migration,
or journal-posting behavior was added.

- Added typed read-only service API client and DTOs using the existing
  `inventory.read` till token.
- Added loading, empty, connection, cache, and per-section error states.
- Added exact integer-paise, minute, and GST-rate display helpers with JVM
  tests.
- Android cloud verification remains required because the local WSL checkout
  cannot use the Windows SDK path in `local.properties`.

**Next action:** run the Android cloud checks and manually verify More →
Services on a device with a configured API.

**Workspace:** All implementation, verification, and documentation work for this
session is performed inside `/mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid`.

**Implementation checkpoint:** `f24c92e` (`feat: add point-in-time service WIP`),
verified locally and ready to push with the documentation checkpoint.

**This session (2026-10-13) in one line:** Phase 3 service module advanced from
"designed, not built" through Slices A→B→C (master/rate card, projects/
timesheets, Android workspace — all no posting), obtained and encoded a CA
opinion (Slices D + D.1: accounts, date-effective TDS config, and an
APPROVED-gated engagement table), wrote the billing design, and delivered the
posting steps — **Step 1 point-in-time service invoice**, **Step 2 WIP at cost**,
**Step 3 advance receipt (GST on receipt)** and **Step 4 TDS-adjusted receipt
and reviewed 26AS reconciliation**. Worker tests grew 267 → **401**, zero
regressions. Android cloud run `38299391819` passed. See the dated checkpoints
below for each slice. Full session narrative is in `HANDOFF.md`.

**Remote:** `origin/feat/p3-service-foundation`.

## Current resume card — read this first

### Phase 3 service-foundation checkpoint — 2026-10-13 (CURRENT)

**Active phase:** Phase 3 service module — Slices A–D.1 delivered, and billing
**Steps 1, 2, 3 and 4 are delivered and verified**. Service revenue, WIP,
advances and TDS-adjusted receipts post through hard gates. **Branch:**
`feat/p3-service-foundation`.
**Next action:** obtain owner/CA approval for the remaining accounting steps —
**5** (over-time/milestone) and **6** (deferred/AMC) in
`docs/phase3-service-billing-design.md`. The advance-adjustment-on-invoice leg
also remains separate. Live posting still requires the owner to set
`accounting_framework` + `accounting_framework_confirmed=1` from real entity
facts and approve engagement types with real management + CA names; the server
never fabricates either.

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

- Confirm audit-rule applicability and retention with a CA before enabling the audit migration: its seven-year
  setting conflicts with the specification's eight-year Companies Act requirement. No retention decision was made.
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
