# Phase 3 Service Foundation — Approved Scope

**Status:** scope recorded; **Slice A implemented and verified** (migration
`0009`, `services.js`, read/master routes, tests); **Slice B implemented and
verified** (migration `0010`, `projects.js`, project/timesheet capture routes,
tests — no posting); **Slice C implemented and cloud-verified** (Android service
workspace: `ServiceWorkspacePolicy` + JVM test, `ServicesFragment` access
boundary, strings — read-only, no posting UI; Android run `38299391819` passed
`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`, artifact
`hisab-ui-debug-38`; on-device acceptance still pending);
**Slice D implemented and verified** (migration `0011`: service posting
FOUNDATION from the CA answers in `docs/answer.md` — 8 new chart-of-accounts
entries, `accounting_framework` flag, and date-effective TDS config tables
seeded with the CA's values incl `[verify]` flags; `resolveTds` pure helper;
tests — **no revenue/WIP/advance-GST/deferred posting**, which still needs the
per-engagement PO assessment and the entity framework sign-off).
**Phase:** 3 (service module). **Spec sections:** 4 (service module), 5 (hybrid
invoice), 6 (TDS-adjusted receipt), 8 (ledger-first, decimal, numbering, audit).
**Branch:** `feat/p3-service-foundation`.
**Baseline at recording:** `cd worker && npm run test:unit` = **267/267 pass**.
**After Slice A:** `npm run test:unit` = **298/298 pass** (+19 services, +12
service-http; zero regressions).
**After Slice B:** `npm run test:unit` = **328/328 pass** (+16 projects, +14
projects-http; zero regressions). No posting introduced in either slice.

This document is the reviewable scope artifact for the Phase 3 service
foundation. It defines what the next bounded slices build, what they
deliberately do not build, and where approval is required before any schema,
migration, or posting code is written. Nothing in this document changes code,
schema, or posting behavior. Per AGENTS.md Section 7 the full service module is
a **Large** task; it is split here into **Medium** slices, each separately
approved before it starts.

---

## 1. Why this is a scope document, not an implementation

AGENTS.md rules in force:

- **Ledger-first (Section 5.1):** the service module may only generate journal
  entries through `buildVoucher()` / `voucherStatements()`. It never writes
  balances or bypasses the ledger.
- **Needs approval (Section 1, 7):** schema/migration changes and posting/tax
  logic are at least Medium and require explicit approval before coding.
- **Phase discipline (Section 3):** build only Phase 3. Design schemas so later
  phases are not blocked, but do not implement Phase 4 (TDS automation,
  e-invoice), Phase 5 (RBAC, advanced reporting), Phase 6 (party module), or
  Phase 7 (AI) features early.
- **Tax/accounting uncertainty (Section 6):** Ind AS 115 revenue recognition and
  TDS 194J/194C handling have open questions below; they are flagged for CA
  confirmation and will be built behind date-effective configuration, never
  hardcoded.

---

## 2. Existing seams this foundation reuses (verified in the checkout)

| Seam | Where | How Phase 3 uses it |
|---|---|---|
| `SERVICE_INCOME` account `4100` | `worker/src/ledger.js` `ACC` map; seeded in `0002_foundation.sql` | Service revenue already posts here via `saleVoucherLines` `serviceTaxable`. |
| `products.kind = 'service'`, `tax_code` (SAC), `gst_rate_bps`, `unit='NA'` | `0002_foundation.sql` | Service items already exist as non-stock products. The service master extends, not replaces, this. |
| `buildVoucher()` enforces Dr=Cr; drops zero lines | `worker/src/ledger.js` | Every new service posting is routed through this. No new balance-writing path. |
| `voucherStatements()` one-batch `MAX(id)` sub-select | `worker/src/ledger.js` | Any service posting writes voucher + lines in the same D1 batch as its document/stock writes, matching the credit-note/split-payment pattern. |
| `actor_id`, `business_date` columns | `0005_actor_identity.sql` (labeled "Phase 3 seam") | New service documents carry the same audit/offline-date columns for MCA 2023 audit trail. |
| Date-effective config pattern | `settings` key-value table + `invoice_series` per-FY | Service rate cards and (future) TDS rates follow the same date-effective history approach, never hardcoded. |
| Additive migration conventions | all `000N_*.sql` | Integer `_paise` money, `CHECK` constraints, idempotency via natural keys, NULL-tolerant backfill, no drops. |

**Next migration number:** latest applied/authored is `0008_supplier_returns.sql`;
the first service migration will be `0009_*`. Migration `0006_user_rbac_audit.sql`
remains untouched and unapplied per standing rule.

---

## 3. In-scope slices (each a separately approved Medium task)

### Slice A — Service master + effective rate card (schema + read API only)

**Goal:** model a service catalog richer than a bare `products` row, with a
date-effective rate card, without any posting.

**Design decision (refined at implementation):** the service master IS the
existing `products` rows with `kind='service'`. They already carry `name`,
SAC `tax_code`, `gst_rate_bps`, and `unit='NA'`, are already validated by
`validateItem`, and `saleVoucherLines` already routes their revenue to
`4100 Service Income`. Introducing a parallel `service_items` table would fork
the catalog, duplicate the service concept, and break the single-catalog hybrid
invoice (goods + service lines on one bill). So Slice A does **not** add a
`service_items` table. It adds only the genuinely new, non-posting pieces:

- `products.billing_basis` — new nullable column (`fixed` | `hourly` |
  `milestone` | `retainer`). NULL for goods and for legacy service rows; set per
  service item. Additive, backward compatible.
- `service_rate_cards` — date-effective standard rates keyed to a service
  product. Columns: `product_id` (FK to the service item), `client_tier`
  (nullable; NULL = default tier), `rate_paise` (integer), `rate_unit`
  (`per_hour` | `per_project` | `per_period`), `effective_from` (date, required),
  `effective_to` (date, nullable = open-ended), `company_id` tenant seam,
  `is_active`. **Date-effective:** a document uses the rate whose window covers
  the document date (spec 8, AGENTS.md 5.1), never today's rate.

API: list service items (filtered from the catalog), create/list/deactivate
rate cards, resolve the applicable rate for a (service, tier, date). These
create no journal entries.

**Out of scope for Slice A:** any invoice, any posting, any TDS, any WIP,
any project/timesheet (that is Slice B).

### Slice B — Project + timesheet foundation (schema + capture only, NO posting) — DELIVERED

**Goal:** capture projects and billable/non-billable time so that a later,
separately approved billing slice can turn them into invoices. This slice posts
**nothing** to the ledger.

**As built (migration `0010_projects_timesheets.sql`, additive):**

- `projects` — `code` (unique per `company_id`), `name`, nullable `client_ref`
  (free-text until the Phase 6 party module links a real party), nullable
  `budget_paise` (integer, `>= 0`), `start_date`/`end_date` (ISO), `status`
  CHECK (`active`/`on_hold`/`completed`/`cancelled`), `cost_center` seam column,
  `actor_id`, `business_date`, and a window CHECK (`end_date >= start_date`).
  Two indexes: unique `(company_id, code)` and `(company_id, status)`.
- `timesheets` — `project_id` FK, nullable `service_item_id` FK (app enforces
  `kind='service'`), `actor_id`, `work_date` (ISO), `minutes` (integer CHECK
  `> 0`, never float), `billable` flag, nullable `rate_paise` snapshot resolved
  from the effective rate card at capture time, `narration`, `billed` flag
  (default 0; the raw material a future WIP/billing slice consumes). Two
  indexes for the project and unbilled-time reads.
- `worker/src/projects.js` (pure, no DB, no posting): `validateProject`
  (partial-aware, reuses `isIsoDate` from `services.js`, rejects float/negative
  budget, reversed window, bad status), `validateTimesheet` (integer-minute
  capture, nullable rate snapshot, rejects a positive rate on a non-billable
  entry).
- Routes in `index.js` (admin/inventory-permission, capture + read only):
  `GET|POST /projects`, `PATCH /projects/:id`, `GET|POST /timesheets`. No
  posting path; `buildVoucher`/`voucherStatements` are not touched.
- Tests: `test/projects.test.js` (16) and `test/projects-http.test.js` (14,
  in-memory sqlite harness, migrations include `0010`), registered in the
  `test`/`test:unit` scripts.

**Verified:** `npm run test:unit` = **328/328** (was 298; +30 new, zero
regressions). `node --check` on `src/index.js` and `src/projects.js` clean. Full
migration chain `0001-0005,0007,0008,0009,0010` applied to a disposable
in-memory sqlite: both tables and 4 indexes present; duplicate `(company_id,
code)` blocked while the same code is reusable in another company; zero-minute
and reversed-window CHECKs fire; timesheet defaults are `billed=0`,
`billable=1`; and `COUNT(*) FROM vouchers = 0` after capture confirms **no
ledger posting**. Migration `0006` untouched; no production/deploy/sale.

**Out of scope for Slice B (unchanged):** any invoice, any posting, any TDS,
any WIP/unbilled-revenue/deferred-revenue entry, any revenue recognition.

### Slice C — Android service workspace (against the reviewed contract only)

**Goal:** a read-and-capture Android surface for service items, projects, and
timesheets, built strictly against the API contract produced by Slices A/B.
Mirrors the existing offline-first, propose-and-confirm, cloud-verified Android
pattern. No posting UI until a billing slice is approved.

---

## 4. Explicitly OUT of scope for the service foundation

These are later Phase 3 billing work or later phases, and must each get their
own bounded plan + approval before any code:

- **Any service billing / invoice posting** — milestone %-completion, time &
  material, retainer/AMC recurring invoices, hybrid stock+service invoices.
- **WIP / unbilled-revenue and deferred-revenue journal entries** (Ind AS 115).
- **Advance-as-liability booking and later adjustment** against service invoices.
- **TDS-adjusted receipts** (194J/194C): Bank Dr + TDS Receivable Dr against
  full invoice value. New ledger accounts (TDS Receivable, Unbilled Revenue,
  Deferred Revenue) are **not** added until the posting slice is approved.
- **Service credit notes** (spec 4.4) and recurring-billing dunning (4.5).
- **New chart-of-accounts codes.** Slices A/B add none; the existing `4100`
  Service Income already exists. Posting slices will propose new codes for
  review at that time.
- Phase 4+ features: e-invoice/IRN, e-way bill, multi-godown, batch/serial,
  RBAC enforcement, party master, WhatsApp, AI.

---

## 5. Open compliance questions (for CA confirmation — do not guess)

Per AGENTS.md Section 6, these are recorded now and must be resolved with a CA
before the posting slices are built. None of them block Slices A/B (which post
nothing).

> **UPDATE 2026-10-13 — DETERMINED.** The superseding CA opinion in
> `docs/answer.md` ("Final determinations on the five residual items") closes all
> five. Slice D (migration `0011`) loaded the accounts + date-effective TDS
> config; **Slice D.1 (migration `0012`)** then encoded the final determinations
> as config and structure, still with **no posting**:
> - (ii) TDS rows carry their Income-tax Act 2025 **payment codes**
>   (194C→1023/1024, 194H→1006, 194-O→1035 at **0.1%**, 194J(a)→1026, 194J(b)→1027)
>   and their `[verify]` flags are **cleared**.
> - (iii) advances are **tax-inclusive** by default via `advance_tax_basis`
>   (`INCLUSIVE`/`EXCLUSIVE`); helper `advanceTaxSplit` back-calculates tax.
> - (iv) book-tax uses **s.57 of the Income-tax Act 2025**; `tax_method`
>   (`POC`/`PROJECT_COMPLETION_LE_90D`/`STRAIGHT_LINE`) + `contract_duration_days`
>   live on each engagement type.
> - (i) + (v) the `service_engagement_type` table holds the CA's PROPOSED
>   classification; a DB CHECK and the pure `engagementPostingAllowed` helper
>   mean **the posting engine refuses any engagement type not `APPROVED`**.
>
> **Still requires the entity (not the software):** (1) record the entity facts
> (`entity_listed`, `entity_net_worth_paise`, `entity_in_ind_as_group`,
> `entity_ind_as_voluntary`) and set `accounting_framework` +
> `accounting_framework_confirmed`; (5) obtain **management + CA signatures** on
> each engagement-type row (`approved_by_management`, `approved_by_ca`) to move it
> to `APPROVED`. Until a row is `APPROVED`, no live revenue posts for it.
> The original questions are kept below for reference.

1. **Ind AS 115 revenue recognition trigger:** for milestone billing, is
   revenue recognized on milestone acceptance (point in time) or by measured
   %-completion (over time)? This decides whether unbilled revenue accrues
   before invoicing. Needs the entity's performance-obligation assessment.
2. **WIP valuation basis:** is unbilled WIP carried at cost or at billable
   value? Affects which account and amount the (future) WIP entry posts.
3. **GST time-of-supply on service advances:** when is GST payable on a
   retainer/advance received before service delivery (Section 13 time-of-supply
   / Section 6 of the spec)? Determines whether advance receipt posts output
   GST immediately.
4. **TDS sections and rates (194J vs 194C):** rate and threshold are
   date-effective config, never hardcoded. Mapping of service type → section
   needs CA confirmation.
5. **Deferred revenue for retainer/AMC:** periodic recognition schedule for
   annual retainers billed up front.

---

## 6. Verification plan for the foundation slices

Each slice, when separately approved and built, must satisfy AGENTS.md Section 9
domain checks and the Verification Ladder:

- Slices A/B: `node --check` on changed worker sources; new unit tests for
  master-data validation, date-effective rate resolution, and timesheet
  integer-minute capture; `npm run test:unit` must stay green vs the 267
  baseline plus the new tests; migrations applied only to a disposable local D1
  with reviewed migrations, never production, never `0006`.
- Posting slices (future): per-document journal assertions (exact accounts and
  amounts), trial-balance net = 0, idempotency-key retry creates no duplicate,
  date-effective rate correctness, and CA-confirmed Ind AS 115 behavior.

---

## 7. Approval boundary (STOP here)

This scope is recorded. Slices A and B are implemented and verified (no
posting). The next action requires explicit owner approval to start **Slice C**
(Android service/project/timesheet workspace against the reviewed contract), or
a separately bounded **service billing / posting** slice — which must not begin
until the Ind AS 115 / TDS CA questions in Section 5 are resolved. Do not write
posting code until that approval and those answers are in place.
