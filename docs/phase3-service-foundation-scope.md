# Phase 3 Service Foundation — Approved Scope

**Status:** scope recorded; **Slice A implemented and verified** (migration
`0009`, `services.js`, read/master routes, tests). Slices B/C NOT started.
**Phase:** 3 (service module). **Spec sections:** 4 (service module), 5 (hybrid
invoice), 6 (TDS-adjusted receipt), 8 (ledger-first, decimal, numbering, audit).
**Branch:** `feat/p3-service-foundation`.
**Baseline at recording:** `cd worker && npm run test:unit` = **267/267 pass**.
**After Slice A:** `npm run test:unit` = **298/298 pass** (+19 services, +12
service-http; zero regressions). No posting introduced.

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

### Slice B — Project + timesheet foundation (schema + capture only, NO posting)

**Goal:** capture projects and billable/non-billable time so that a later,
separately approved billing slice can turn them into invoices. This slice posts
**nothing** to the ledger.

Planned schema (migration `0010`, additive):

- `projects` — `code`, `name`, `client/party` reference (nullable until the
  Phase 6 party module exists), `budget_paise`, `start_date`, `end_date`,
  `status`, `cost_center` seam column, `actor_id`, `business_date`.
- `timesheets` — `project_id`, `service_item_id` (nullable), `actor_id` (who
  logged), `work_date`, `minutes` (integer, never float), `billable` flag,
  `rate_paise` snapshot resolved from the effective rate card at capture time,
  `narration`. Unbilled rows are the raw material for WIP.

API: create/list projects, log/list timesheet entries, mark billable/
non-billable. **No invoice, no WIP posting, no revenue recognition.**

**Why posting is deferred:** WIP / unbilled-revenue and deferred-revenue
posting is Ind AS 115 territory with open CA questions (Section 5). Capturing
the data first lets the posting slice be designed against real rows and
reviewed on its own.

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

This scope is recorded. The next action requires explicit owner approval to
start **Slice A** (service master + effective rate card, schema migration
`0009` + read/master API, no posting). Do not write migration or posting code
until that approval is given.
