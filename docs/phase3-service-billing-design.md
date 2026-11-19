# Phase 3 Service Billing / Posting — Design (for review)

**Status:** Steps 1, 2, 3, 4 and the bounded Step 5 hourly path are implemented
and verified; Step 6 remains design-gated. Step 5 currently supports only the
approved `TM_HOURLY` / `OVER_TIME_RIGHT_TO_INVOICE` engagement. Input/output
progress methods, AMC schedules, advance adjustment and GSTR-1 service output
remain separate work. All posting still requires the entity framework and
engagement sign-offs before live use.

**Phase:** 3. **Spec:** §4.3 (billing cycle), §4.5 (recurring), §5 (hybrid), §6
(advances, TDS receipt), §8 (ledger-first, decimal, numbering, audit).
**Branch:** `feat/p3-over-time-billing` (based on `feat/p3-service-foundation`).
**Sources:** `docs/answer.md` (CA opinion), `docs/phase3-service-foundation-scope.md`,
migration `0011` (accounts + TDS config already seeded), `worker/src/ledger.js`
(`ACC`, `buildVoucher`, `voucherStatements`), `worker/src/services.js`
(`resolveRate`, `resolveTds`).

**Baseline before Step 5:** `cd worker && npm run test:unit` = **401/401**.

---

## 1. Principles carried in from the existing engine

- **Ledger-first.** Every entry below is built by `buildVoucher(lines)` (throws
  unless debits = credits) and persisted with `voucherStatements(db, …)` in the
  **same D1 batch** as the document write. No module writes balances.
- **Integer paise; basis-point rates.** Reuse `divRound` and the GST split
  helpers already used by sales. No float.
- **Date-effective everything.** Rates come from `service_rate_cards`
  (`resolveRate`) and `tds_section_master` (`resolveTds`); GST from the SAC rate
  valid on the document date. A document uses the rate valid on **its own** date.
- **Idempotency.** Every posting endpoint takes a `client_ref`; the
  `(type, ref)` unique index on `vouchers` plus the document table's primary key
  make a retried request a no-op (`duplicate: true`), exactly like
  `/sales`, `/credit-notes`, `/debit-notes`.
- **Immutability.** Posted vouchers are never edited; corrections are reversing
  entries or credit notes.
- **Accounts already exist** (migration `0011`): `ACC.UNBILLED_REVENUE` 1110,
  `ACC.WIP_SERVICES` 1210, `ACC.TDS_RECEIVABLE` 1330, `ACC.TDS_MISMATCH` 1340,
  `ACC.ADVANCE_FROM_CUSTOMER` 2010, `ACC.DEFERRED_REVENUE` 2020,
  `ACC.REFUND_LIABILITY` 2030, `ACC.COST_OF_SERVICES` 5110, plus existing
  `SERVICE_INCOME` 4100, `DEBTORS` 1100, `BANK`/`CASH`, `OUTPUT_*` GST.

---

## 2. The behaviour switch (CA Q1 / framework)

A single resolved value decides the revenue path for a service engagement:

```
recognition_method ∈ {
  OVER_TIME_INPUT, OVER_TIME_OUTPUT, OVER_TIME_RIGHT_TO_INVOICE, POINT_IN_TIME
}
```

- It is read from the engagement/project (`service_engagement_type.recognition_method`,
  new column — Step 1 schema), **gated** on `accounting_framework_confirmed = 1`
  (AS entities still accrue over time under AS 9 / ICDS-IV, so the switch applies
  to both frameworks, but the entity flag must be confirmed first).
- **Hybrid invoices** (goods + service lines) keep the existing goods path
  untouched: goods lines post `Sales`/`COGS`/`Stock` as today; only service
  lines route through this design. GST stays **per line**.

This document gives the exact Dr/Cr for each path. The amounts in brackets are
the inputs each step computes.

---

## 3. Exact journal entries by scenario

Notation: `Dr`/`Cr ACCOUNT  [amount]`. GST shown as a single `Output GST`
line for brevity — in code it splits into CGST+SGST (intra-state) or IGST
(inter-state) per the existing `splitByPlace` helper, per line.

### 3.1 Point-in-time service invoice (POINT_IN_TIME)

The simple case: recognise at acceptance/invoice, like a service-only sale today.

```
Dr Sundry Debtors (1100)        [gross = taxable + gst]
   Cr Service Income (4100)     [taxable]
   Cr Output GST (2100/2110/2120)[gst]
   Cr/Dr Round Off (5900)       [rounding adjustment, signed]
```

If the engagement carried **WIP at cost** (Section 3.6), also release it:

```
Dr Cost of Services (5110)      [accumulated WIP cost]
   Cr Work-in-Progress (1210)   [same]
```

### 3.2 Over-time revenue accrual (period close, no invoice yet)

Run per open over-time engagement at each period close. Measure of progress is
input (cost/hours) or output per `recognition_method` (CA Q1).

```
Dr Unbilled Revenue (1110)      [revenue earned this period, ex-GST]
   Cr Service Income (4100)     [same]
```

**No GST on the accrual** — GST arises on the invoice/receipt (Section 3.4).
Costs are expensed as incurred (not capitalised), so no WIP for over-time
engagements (CA Q2).

### 3.3 Over-time milestone invoice (relieves the contract asset)

When a milestone is billed, convert the accrued contract asset to a receivable
and raise GST:

```
Dr Sundry Debtors (1100)        [gross invoiced]
   Cr Unbilled Revenue (1110)   [portion previously accrued, ex-GST]
   Cr Deferred Revenue (2020)   [taxable value billed ahead of accrual]
   Cr Output GST                [gst on the invoiced taxable value]
   Cr/Dr Round Off (5900)
```

The invoice does not credit Service Income. Revenue is recognised by the
period-close accrual; any later invoice-first accrual releases Deferred Revenue
before creating a new Unbilled Revenue balance.

If billing runs **ahead** of accrual (invoice > earned-to-date), the excess is a
contract **liability**, not income:

```
Dr Sundry Debtors (1100)        [gross]
   Cr Unbilled Revenue (1110)   [earned to date]
   Cr Deferred Revenue (2020)   [billed in advance of performance]
   Cr Output GST
```

**Implementation status (Step 5 bounded slice):** `POST /service-revenue/accrual`
recognises approved `TM_HOURLY` work from the frozen `timesheets.rate_paise`
snapshot, using per-timesheet integer `divRound(minutes × rate_paise, 60)`.
It posts `Dr Unbilled Revenue / Cr Service Income` with no GST. If an earlier
eligible milestone invoice created Deferred Revenue, the accrual releases that
liability first and creates a contract asset only for the remainder.

`POST /service-milestone-invoices` derives the project engagement, applies
available contract asset oldest-first, places any billed-above-earned taxable
value in Deferred Revenue, and posts GST on the invoice only. The invoice entry
is `Dr Sundry Debtors / Cr Unbilled Revenue / Cr Deferred Revenue / Cr Output
GST / ± Round Off`; it never credits Service Income. Both routes are admin-only,
idempotent and batch their evidence and voucher writes. Advance adjustment is
rejected in this slice; GSTR-1 service reporting is deferred to a separate
reporting step. GST is resolved from a required date-effective
`service_gst_rate_history` row; non-regular registrations use the existing
no-output-tax policy.

### 3.4 Advance / retainer received before supply (CA Q3)

GST is payable on receipt (s.13(2)). Advance is a liability; GST is **not**
deferred.

```
Dr Bank/Cash (1010/1000)        [amount received, inclusive]
   Cr Advance from Customer (2010)[received × 100/(100+r)]
   Cr Output GST                 [received × r/(100+r)]   ← tax-inclusive [CA-VERIFY Q3]
```

A **Receipt Voucher** (s.31(3)(d)) is generated — new document type, its own
number series (Step 3). On the later invoice, adjust the advance and avoid double
GST:

```
Dr Sundry Debtors (1100)        [gross invoice]
   Cr Service Income (4100)     [taxable]
   Cr Output GST                [gst, reduced by GST already paid on the advance]
Dr Advance from Customer (2010) [advance applied]
   Cr Sundry Debtors (1100)     [same]  ← settles part/all of the receivable
```

Refund of an unused advance issues a **refund voucher** (s.31(3)(e)) and reverses
the GST.

### 3.5 TDS-adjusted receipt (CA Q4)

Client pays net of TDS; we book TDS Receivable against the **full** invoice value.
Rate/section come from `resolveTds(...)` (already built) for the document date;
base excludes GST when GST is shown separately (Circular 23/2017).

```
Dr Bank (1010)                  [net received]
Dr TDS Receivable (1330)        [tds deducted = base × rate_bps/10000]
   Cr Sundry Debtors (1100)     [gross invoice value settled]
```

Until the deduction appears in 26AS/AIS, the TDS debit may be staged in
`TDS Mismatch (1340)` and moved to `TDS Receivable (1330)` on reconciliation
(Step 4). If the client wrongly deducts on the GST-inclusive amount, the excess
is a recoverable, raised with the client — **Output GST is never reduced**.

**Implementation status (Step 4):** the canonical CA direct-booking treatment is
implemented. `POST /service-receipts` with `is_advance = false` posts Bank Dr
plus TDS Receivable Dr against Sundry Debtors Cr, preserves the actual client-
declared deduction, and snapshots the date-effective section/payment code and
any certificate. Admin-only 26AS reconciliation records append-only reviewed
matches and updates reconciliation status without editing the original voucher.
The TDS Mismatch / Recoverable account remains available for a separately
reviewed correction flow; exact matching does not create a second voucher.

### 3.6 Point-in-time WIP accrual (CA Q2, at cost)

For POINT_IN_TIME engagements only, carry cost as WIP until delivery:

```
Dr Work-in-Progress (1210)      [direct labour at COSTING rate + attributable overhead]
   Cr Cost absorbed / Service cost pool   [same]
```

Released to `Cost of Services (5110)` at recognition (Section 3.1). Costing rate
is the employee CTC-based rate, **not** the billing rate (CA Q2) — needs a
`costing_rate_paise` input (Step 2 schema).

**Implementation status (Step 2):** `POST /service-wip/accrual` accepts a set of
unbilled billable timesheets for an APPROVED `POINT_IN_TIME` engagement. It uses
an explicit CTC-based `costing_rate_paise` and an explicit `overhead_paise` only
when an `overhead_basis` is supplied; it never derives cost from a billing rate
or invents an overhead allocation formula. It posts `Dr WIP Services / Cr Cost
of Services`. Admin-only `POST /service-wip/:ref/release` requires a posted
service invoice, reverses the exact WIP cost, and marks the allocated timesheets
as billed in the same transaction.

### 3.7 Deferred revenue for retainer / AMC billed up front (CA Q5)

On the up-front invoice:

```
Dr Sundry Debtors (1100)        [gross]
   Cr Deferred Revenue (2020)   [contract value, ex-GST]
   Cr Output GST                [gst on full value — payable now, not deferred]
```

Each period (straight-line daily, posted monthly; last period takes the
remainder so the total ties exactly):

```
Dr Deferred Revenue (2020)      [contract value × days-in-period / total-days]
   Cr Service Income (4100)     [same]
```

Pause/cancel/modify handled per CA Q5 table (Step 5): pause stops/continues
recognition per contract; cancellation with refund reverses the unrecognised
balance and issues a GST credit note (s.34, within the s.34 time limit).

---

## 4. Schema deltas (each additive, no edit to applied migrations)

| Migration | Adds | For |
|---|---|---|
| `0012` | `service_engagement_type` (project-level: `recognition_method`, `costing_rate_paise`, `tds_section_code` default, PO-assessment note ref) | Steps 1-2 switch |
| `0013` | `service_invoices` + `service_invoice_lines` (SAC, taxable, gst split, section, link to project/milestone), their own FY-scoped number series | Steps 1,3 |
| `0014` | `service_receipts` (advance + against-invoice; `is_advance`, GST-on-receipt split) + receipt/refund voucher series | Step 3 |
| `0015` | TDS-adjusted `service_receipts` fields, `tds_receipt_allocations` and append-only 26AS reconciliation events | Step 4 |
| `0016` | `service_wip_entries`, timesheet allocation evidence and WIP release records | Step 2 |
| `0017` | Project engagement binding; date-effective service GST history; over-time accrual evidence and timesheet guards; service-invoice contract-asset/deferred snapshots; oldest-first asset allocations; deferred-release evidence and database limits | Step 5 |
| `0018` | `deferred_revenue_schedule` (line, start, end, total ex-GST, recognised_to_date, status, method) + month-end idempotency key `(schedule_id, period)` | Step 6 (future) |

All money columns are `_paise` integers with `CHECK >= 0`; all documents carry
`company_id`, `actor_id`, `business_date`, `client_ref` like existing documents.

---

## 5. Split into Medium steps (each separately approved)

1. **Point-in-time service invoice** (3.1) — closest to the existing service-only
   sale; lowest risk; no accrual. Delivers `service_engagement_type` +
   `service_invoices` + posting via `buildVoucher`. **Gate:** framework confirmed.
   **DELIVERED 2026-10-13** (migration `0013`; `POST /service-invoices` posts via
   the tested `saleVoucherLines`; double gate on framework-confirmed +
   engagement APPROVED; 366/366 tests).
2. **Point-in-time WIP at cost** (3.6) — **DELIVERED 2026-10-13** in migration
   `0016`; explicit costing-rate and documented-overhead inputs, exact accrual
   and release vouchers, and timesheet allocation guards. No billing-rate or
   automatic overhead calculation is performed.
3. **Advances + GST on receipt + receipt voucher** (3.4) — new receipt document
   and series; advance adjustment on invoice. **Gate:** CA Q3 tax-inclusive
   confirmation. **DELIVERED 2026-10-13** (migration `0014`;
   `POST /service-receipts` posts Dr Cash/Bank / Cr Advance from Customer / Cr
    Output GST via `advanceReceiptVoucherLines`; INCLUSIVE/EXCLUSIVE basis; gated
    on framework-confirmed; 379/379 tests. The advance-adjustment-on-invoice leg
    remains for a later step.)
4. **TDS-adjusted receipt + 26AS reconciliation** (3.5) — **DELIVERED
   2026-10-13** in migration `0015`, using the canonical direct `TDS Receivable`
   treatment. `[verify]` rows are checked at runtime and the actual deduction is
   never recomputed.
5. **Over-time accrual + milestone invoice** (3.2, 3.3) — **BOUNDED SLICE
   DELIVERED 2026-10-13** for approved TM/hourly right-to-invoice work. The
   route uses frozen timesheet rates, automatic asset/deferred allocation and
   invoice-first deferred release. Input/output methods remain out of scope.
   **Gate:** per-engagement PO assessment signed off.
6. **Deferred revenue / AMC schedule + month-end job** (3.7) — recurring
   recognition; pause/cancel/modify. **Gate:** CA Q5 schedule rules.

Order rationale: value early and risk-low first (1), then the independent
receipt/TDS mechanics (3,4), then the judgement-heavy recognition engine (5,6).
Step 5 is delivered only for the explicitly approved TM/hourly classification;
input/output classifications and Step 6 still wait on their own reviewed
assessment and schedule rules.

---

## 6. Verification plan (per step, AGENTS.md Section 9)

- A **failing test first** for each scenario's exact entries.
- Per-document assertions: exact accounts and paise on both sides (not just a
  balanced trial balance — a balanced TB can still be misattributed).
- Trial-balance net = 0 after each scenario.
- GST per line: intra-state CGST+SGST, inter-state IGST; advance GST reconciles
  with invoice GST (no double tax).
- Idempotency: retried `client_ref` posts once (`duplicate: true`).
- Date-effective: a backdated document uses the rate/section valid on its date.
- TDS: `Bank + TDS Receivable = gross Debtors`; base excludes GST when shown
  separately.
- Deferred schedule: sum of period recognitions = contract value exactly (last
  period remainder); month-end job idempotent on `(schedule_id, period)`.
- Reversal/credit-note path fully reverses GST and revenue for the credited
  portion.

---

## 7. Gated dependencies (must be settled before the matching step)

| CA item (docs/answer.md) | Blocks step | What is needed |
|---|---|---|
| Entity framework (Ind AS / AS) | 1,5,6 | Set `accounting_framework` + `accounting_framework_confirmed = 1` |
| `[verify]` TDS rows (194C/194H/194-O) | 4 | Confirm section serials, rates, thresholds under IT Act 2025 |
| Advances tax-inclusive for GST | 3 | Confirm inclusive treatment and GSTR-1 Table 11 handling |
| Book-tax approach (s.43CB / ICDS-IV) | 1-6 (reporting) | Confirm for the tax module (out of this slice's posting) |
| Per-engagement PO assessment table | 5,6 | Management + CA sign-off of over-time vs point-in-time by type; Step 5 currently only enables signed TM/hourly |

No posting step starts until its row is cleared. Steps 1-4 are independently
unblockable; the delivered Step 5 route refuses any engagement other than the
signed TM/hourly right-to-invoice type, and Step 6 remains blocked pending its
own CA/owner approval.

---

## 8. Explicitly NOT in this design

- No change to the goods sales/COGS/stock path or to existing GST/returns logic.
- No e-invoice / IRN / e-way bill (Phase 4).
- No automatic TDS computation (the client computes; we record and reconcile).
- No new chart-of-accounts codes beyond those already seeded in `0011`.
- No input/output progress measurement, AMC schedule, advance adjustment,
  service GSTR-1 output, service credit note, or production migration application
  is included in the bounded Step 5 implementation.
