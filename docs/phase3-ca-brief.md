# Phase 3 Service Billing — Chartered Accountant Brief

**Purpose:** these five questions must be answered by a Chartered Accountant
before the Phase 3 **service billing / WIP / revenue-recognition / TDS** slice
can be built. The current software posts **nothing** for any of them yet — the
service master, rate cards, projects and timesheets (Slices A–C) are delivered
and verified, but they are capture/presentation only.

Under the project's domain rules, tax and accounting rules are never guessed and
rates/thresholds are never hardcoded in code (they live in date-effective
config tables). So each answer below directly decides a journal entry or a
config value. Please answer in the "CA answer" box under each question; where a
rate or threshold applies, give the value **and its effective date**.

Context for the accountant:
- Indian GST + Ind AS 115 context. Entity is a product/service/hybrid business.
- Money is tracked in integer paise; every transaction posts a balanced
  double-entry voucher (debits = credits).
- "Service" items already exist with a SAC code and a GST rate; a date-effective
  rate card (per service, per client tier) is in place.

---

## Q1. Ind AS 115 revenue recognition trigger (milestone billing)

For **milestone billing**, is revenue recognized:
- (a) at a **point in time** — on milestone acceptance/delivery, or
- (b) **over time** — by measured percentage-of-completion?

**Why it matters / what it unblocks:** this decides whether *unbilled revenue*
accrues **before** an invoice is raised. Under (b) the system must accrue
revenue each period against an **Unbilled Revenue** asset and reverse it when the
milestone is invoiced; under (a) revenue is booked only at the invoice.

**Entry affected (illustrative, pending your answer):**
- Over time: `Dr Unbilled Revenue  Cr Service Income` as work progresses, then
  reversed at invoicing.
- Point in time: no accrual; `Dr Debtors  Cr Service Income (+ Output GST)` at
  the invoice only.

**Does it need a performance-obligation assessment per engagement type?** (Y/N)

**CA answer:**
> 

---

## Q2. Work-in-Progress (WIP) valuation basis

Is unbilled WIP carried **at cost** or **at billable value**?

**Why it matters / what it unblocks:** it determines **which account** the WIP
entry uses and **what amount** it posts, and therefore how the balance sheet
reports in-progress service work. Carrying at billable value recognises margin
early; carrying at cost does not.

**Entry affected (illustrative):**
- At cost: WIP asset = accumulated cost of time/expense logged.
- At billable value: WIP asset = timesheet minutes × rate-card rate.

**Which account should hold WIP, and is any margin recognised before billing?**

**CA answer:**
> 

---

## Q3. GST time-of-supply on service advances / retainers

When an **advance or retainer is received before the service is delivered**, is
GST (CGST/SGST or IGST) payable:
- (a) **immediately on receipt** of the advance, or
- (b) only **at the time the invoice is raised**?

**Why it matters / what it unblocks:** it decides whether an advance receipt
posts **output GST now** or books a pure liability (advance) with GST deferred to
invoicing. This is the GST time-of-supply rule for services.

**Entry affected (illustrative):**
- GST on receipt: `Dr Bank  Cr Advance from Customer  Cr Output GST`.
- GST at invoice: `Dr Bank  Cr Advance from Customer` on receipt; GST only when
  the invoice adjusts the advance.

**If GST is payable on receipt, confirm the rate basis (the service's SAC rate)
and whether a receipt voucher / advance receipt format is required.**

**CA answer:**
> 

---

## Q4. TDS sections, rates and thresholds (194J vs 194C …)

For TDS **deducted by the client** on payments to us (service receipts):
- Which **section** applies to which service type (e.g. 194J professional/
  technical, 194C contractual, or other)?
- What **rate** and **threshold** apply, and **from which effective date**?

**Why it matters / what it unblocks:** a TDS-adjusted receipt must split into
**Bank Dr + TDS Receivable Dr against the full invoice value**. The section→
service-type mapping and the rate/threshold go into a **date-effective TDS config
table** (not code). Without the mapping the receipt cannot be posted correctly or
reconciled against Form 26AS.

**Entry affected (illustrative):**
`Dr Bank (net)  Dr TDS Receivable  Cr Debtors (gross invoice value)`.

**Please provide a table: service type → section → rate (%) → threshold (₹) →
effective date.**

**CA answer:**
> 

---

## Q5. Deferred revenue for retainer / AMC billed up front

For an **annual retainer / AMC invoiced up front**, what is the **recognition
schedule** that moves the amount from **Deferred Revenue (liability)** to income
over the service period?
- Straight-line monthly? Quarterly? On usage/milestones?
- Any mid-term change handling (pause / cancel / pro-rata)?

**Why it matters / what it unblocks:** it defines the periodic recognition entry
and the schedule the system must run.

**Entry affected (illustrative):**
- On invoice: `Dr Debtors  Cr Deferred Revenue  Cr Output GST`.
- Each period: `Dr Deferred Revenue  Cr Service Income`.

**CA answer:**
> 

---

## New ledger accounts these answers imply (for CA confirmation)

The service billing slice will likely need accounts that do not exist yet. Please
confirm the account names/types to add to the chart of accounts (Schedule III
aligned):

- **Unbilled Revenue** (asset) — for over-time recognition (Q1/Q2).
- **Work-in-Progress** (asset) — if WIP is carried (Q2).
- **Deferred Revenue / Income Received in Advance** (liability) — Q5.
- **Advance from Customer** (liability) — Q3.
- **TDS Receivable** (asset) — Q4.

**CA confirmation of accounts (names / Schedule III grouping):**
> 

---

*Prepared from `docs/phase3-service-foundation-scope.md` Section 5. These are
open questions only; no answers are assumed. Once returned, the answers become
date-effective configuration and the posting slice is built and verified against
them.*
