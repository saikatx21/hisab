# Phase 3 Service Billing: Chartered Accountant Answers

**Prepared for:** `phase3-ca-brief.md`
**Position date:** 13 October 2026 (FY 2026-27)
**Framework:** Indian GST, Ind AS 115 / Ind AS 2, Companies Act 2013 (Schedule III), Income-tax law (Income-tax Act 1961 up to 31 Mar 2026; Income-tax Act 2025 from 1 Apr 2026)

> **Basis and limits of this opinion.** Answers rest on the statutory provisions and standards cited. The TDS sections, rates and thresholds (194J, 194C, 194H, 194-O under section 393 of the Income-tax Act 2025) and section 57 of the 2025 Act were cross-checked against published sources, including the Income Tax Department's text of section 57. The five residual items are closed in the last section. Nothing here is hardcoded: every rate, threshold, section and date must live in the date-effective config tables described in each answer. Entity facts (Ind AS applicability) and management and CA signatures on the PO table must still be recorded by the entity.

---

## Summary of answers

| # | Question | Short answer |
|---|---|---|
| Q1 | Recognition trigger | **Neither (a) nor (b) by default.** Milestone billing is only an invoicing schedule. Ind AS 115 para 35 decides point-in-time vs over-time per performance obligation. Most service engagements are **over time**. Performance-obligation assessment per engagement type: **Yes**. |
| Q2 | WIP basis | **Both, depending on Q1.** Over-time revenue gives an **Unbilled Revenue / Contract Asset** at progress value, which includes margin. Point-in-time engagements give **WIP at cost** (Ind AS 2), with no margin. |
| Q3 | GST on advances | **(a) Payable on receipt.** For services, time of supply is the earliest of invoice, payment receipt or recipient's book entry (s.13(2) CGST Act). A receipt voucher is required. |
| Q4 | TDS | 194J(b) professional **10%**, 194J(a) technical / call centre **2%**, 194C **1% / 2%**, 194H **2%**. Thresholds and effective dates are in the table below. |
| Q5 | Retainer / AMC | **Straight-line, time-elapsed**, posted monthly (daily pro-rata for part months). Pause, cancel and modify are handled per the rules below. |

---

## Q1. Ind AS 115 revenue recognition trigger (milestone billing)

### CA answer

**Milestones do not decide the trigger.** A milestone is a billing and payment event. Revenue timing depends on whether the performance obligation (PO) is satisfied over time or at a point in time under **Ind AS 115 paras 31-38**.

A PO is satisfied **over time** if **any one** of these is met (para 35):

1. The customer simultaneously receives and consumes the benefit as the entity performs (typical for consulting, support, managed services, retainers).
2. The entity's work creates or enhances an asset the customer controls as it is created (e.g. work on customer-owned systems or premises).
3. The work has **no alternative use** to the entity **and** the entity has an **enforceable right to payment for performance completed to date**.

If none is met, revenue is recognised at the **point in time** control transfers (para 38). Indicators are acceptance, delivery, legal title, and the customer's present obligation to pay.

**Practical rule for the system, by engagement type:**

| Engagement type | Typical treatment | Measure of progress |
|---|---|---|
| Time & material / hourly | Over time | Right-to-invoice practical expedient (para B16): revenue = hours × rate-card rate |
| Fixed-fee consulting, development, implementation (customer owns the output or has an enforceable right to payment) | Over time | Input method (hours or cost to total estimated hours or cost) or output method (paras 39-45) |
| Fixed-fee deliverable where the customer gets nothing useful until final delivery and the entity has no right to payment for partial work | Point in time | None; recognise at acceptance |
| Certification / audit sign-off type deliverables | Point in time (assess case by case) | Acceptance |

**Consequences for the posting design:**

- **Over time:** accrue each period: `Dr Contract Asset (Unbilled Revenue) / Cr Service Income`. At the milestone invoice: `Dr Debtors / Cr Contract Asset / Cr Output GST`. **GST is not charged on the accrual.** It arises on the invoice or receipt (see Q3). Where the contract is a continuous supply with payment events, GST follows the milestone or due date.
- **Point in time:** no accrual. At acceptance and invoice: `Dr Debtors / Cr Service Income / Cr Output GST`.
- Invoicing ahead of performance gives a **contract liability** (Q3 / Q5), not income.

**Performance-obligation assessment per engagement type: YES (mandatory).** The assessment must cover:

- identifying distinct POs (para 27) and bundled or unbundled services;
- allocating the transaction price on a standalone-selling-price basis (paras 73-80);
- variable consideration and constraint (paras 50-59), such as penalties, bonuses and acceptance-based holdbacks;
- contract modifications (paras 18-21);
- principal vs agent for pass-through costs (paras B34-B38);
- significant financing component where payment terms exceed one year (para 60).

**Applicability note:** Ind AS 115 applies only to entities required or opted to follow Ind AS (Companies (Indian Accounting Standards) Rules, 2015). Other entities follow **AS 9 / ICDS-IV**, which uses the proportionate-completion method for services and gives a broadly similar result. Add an **`accounting_framework`** flag (Ind AS / AS) at entity level.

**Config to build:**

- `service_engagement_type.recognition_method` ∈ {`OVER_TIME_INPUT`, `OVER_TIME_OUTPUT`, `OVER_TIME_RIGHT_TO_INVOICE`, `POINT_IN_TIME`}
- A documented PO assessment note per engagement type, with reviewer and date.

> **Tax note:** for income-tax, service contracts follow section 43CB of the 1961 Act, now **section 57 of the Income-tax Act 2025** (percentage-completion for service contracts). Book-tax differences must be tracked (section 57 of the Income-tax Act 2025; see the final determinations below).

---

## Q2. Work-in-Progress (WIP) valuation basis

### CA answer

**Rule:** WIP is carried **at cost, never at billable value**. Billable value only enters the books through **revenue recognition under Q1**, which produces a Contract Asset.

| Situation | What is carried | Amount | Margin before billing? |
|---|---|---|---|
| Revenue recognised **over time** (most services) | **Contract Asset: Unbilled Revenue** | Transaction price × progress, less amounts already billed | **Yes**, because revenue is recognised as work is performed. Costs go straight to P&L. **No separate WIP is carried.** |
| Revenue recognised at a **point in time** (completion or acceptance) | **WIP (service)** as inventory | **Cost only**: direct labour and personnel cost plus attributable overheads (**Ind AS 2 paras 8, 19**) | **No.** Margin, selling cost and non-attributable overheads are excluded. |
| Pre-delivery costs that qualify as **costs to fulfil** (Ind AS 115 para 95) | Contract-fulfilment cost asset | Costs that relate directly to the contract, generate resources, and are expected to be recovered | No margin |

**Why timesheet minutes × rate-card rate is not WIP:**

- It is a **price-based measure**. Its only legitimate use is as the revenue measure under the right-to-invoice expedient (Ind AS 115 B16) when rate card equals value delivered. In that case it sits in the Contract Asset, not WIP.
- WIP at billable value under point-in-time recognition would **overstate profit** by recognising margin before control transfers.

**Cost basis the system must use for WIP:**

- Employee **costing rate per hour** (CTC-based, config table, date-effective), not the billing rate.
- Attributable overheads at a documented allocation rate. Abnormal idle time is expensed.
- Expenses logged to the project at actual cost.

**Period-end tests:**

- Lower of cost and NRV for WIP (Ind AS 2 para 9).
- Onerous contract provision where unavoidable costs exceed benefits (Ind AS 37).
- Expected credit loss on Contract Assets (Ind AS 109 / Ind AS 115 para 107).

**Accounts:**

- **Unbilled Revenue (Contract Asset)** for over-time recognition.
- **Work-in-Progress** for point-in-time engagements. It is optional and activated only if such engagements exist.

**Posting for point-in-time WIP:**

- Period end: `Dr WIP / Cr Employee Cost Absorbed (or Cost Recovered)`.
- At recognition: `Dr Cost of Services / Cr WIP`.

---

## Q3. GST time-of-supply on service advances / retainers

### CA answer

**Option (a): GST is payable on receipt of the advance.**

**Legal basis:**

- **Section 13(2) CGST Act 2017 (and IGST Act 2017 by reference)** fixes the time of supply of services as the **earliest** of:
  1. the date of invoice, if issued within the prescribed time (**30 days** from the supply, Rule 47; shorter periods apply to some sectors), otherwise the date of provision of service;
  2. the date of **receipt of payment**;
  3. the date the recipient shows receipt of the service in his books.
- The goods-only exemption for advances (Notification 66/2017-CT) **does not apply to services**. Where an advance is received, GST is payable to the extent of the advance.

**Journal entries:**

- **Receipt (advance of ₹ X inclusive of GST at rate r):**
  `Dr Bank (X) / Cr Advance from Customer (X × 100/(100+r)) / Cr Output CGST+SGST or IGST (X × r/(100+r))`
  Advances are treated as **tax-inclusive** when no tax is shown separately (confirmed in the final determinations below).
- **Invoice raised later:**
  `Dr Debtors (gross invoice value) / Cr Service Income / Cr Output GST`
  `Dr Advance from Customer / Cr Debtors` to adjust the advance.
  Output GST on the invoice is **reduced to the extent already paid on the advance** (no double tax).
- **Refund of advance with no supply made:** issue a **refund voucher** (s.31(3)(e), Rule 51) and reverse the GST liability. Tax already paid is adjusted in the return.

**Rate basis:** the **SAC rate on the service master** (date-effective). The supplier's state vs the recipient's place of supply (IGST Act s.12 / s.13) decides CGST+SGST vs IGST.

**Documents:**

- A **Receipt Voucher is mandatory** on receipt of the advance (**s.31(3)(d), Rule 50**). Required fields: supplier GSTIN, serial number, date, recipient details, description, amount, rate and tax split, place of supply, signature.
- The advance is reported in **GSTR-1 (Table 11)** and later adjusted.
- Rate changes between advance and invoice are governed by **s.14**. The rate in force on the earlier time-of-supply event applies to the part covered by that event.

**Config to build:**

- `gst_rate` by SAC, date-effective (already exists).
- Receipt-voucher number series per GSTIN and FY.
- Flag on each receipt: `is_advance` (not matched to any invoice).

---

## Q4. TDS sections, rates and thresholds

### CA answer

**Context:** TDS is deducted by the **client** on payments to us. We book **TDS Receivable** and claim it as credit against our income tax. From **1 April 2026** the **Income-tax Act 2025** governs, and TDS provisions are consolidated into **section 393** (tables). The sections, rates and thresholds below carried over unchanged for FY 2026-27.

| Service type | Old section (1961 Act) | New provision (2025 Act, from 1 Apr 2026) | Rate | Threshold | Effective date |
|---|---|---|---|---|---|
| **Professional services**: legal, medical, engineering, architecture, accountancy, technical consultancy, interior decoration, advertising, other notified professions | **194J(b)** | s.393(1) Table Sl. 6(iii).D(b) | **10%** | **₹50,000** per payee per FY | Threshold ₹50,000 from **1 Apr 2025** (was ₹30,000) |
| **Technical services** (managerial, technical, consultancy, not being professional), **call centre** | **194J(a)** | s.393(1) Table Sl. 6(iii).D(a) | **2%** | **₹50,000** per payee per FY | Rate 2% from **1 Apr 2020**; threshold ₹50,000 from **1 Apr 2025** |
| **Works / labour / service contracts** (contractor, sub-contractor), including advertising and catering | **194C** | s.393(1) Table Sl. 6(i): D(a) individual/HUF payee (code 1023), D(b) others (code 1024) | **1%** (payee individual / HUF), **2%** (others) | **₹30,000** single payment **or** **₹1,00,000** aggregate in FY | Unchanged under the 2025 Act; confirmed for FY 2026-27 |
| **Commission / brokerage** (non-insurance) | **194H** | s.393(1) Table Sl. 1(ii) (code 1006) | **2%** | **₹20,000** per FY | 2% from **1 Oct 2024**; threshold ₹20,000 from **1 Apr 2025** |
| Payments through an **e-commerce operator** (if the client is an e-commerce operator paying us for platform sales) | **194-O** | s.393(1) Table Sl. 8(v) (code 1035) | **0.1%** | ₹5,00,000 per participant per FY for individual / HUF participants (see s.393(4)); no threshold otherwise | 0.1% from **1 Oct 2024** |

**Rules the system must follow:**

1. **Mapping is by service type, not by customer.** Add `tds_section_code` to the service master (e.g. consulting → 194J(b), support or managed services → 194J(a) or 194C depending on contract nature, installation or labour → 194C). **Contract nature decides.** A single invoice may mix services, so allow per-line section mapping.
2. **Base for TDS:** if GST is shown **separately** on the invoice, TDS applies to the amount **excluding GST** (CBDT Circular 23/2017). If GST is not shown separately, TDS applies to the gross amount. The system must test `gst_shown_separately`.
3. **Thresholds** are tested by the **client** per payee per FY. We cannot enforce them. The system records what the client actually deducted per the remittance advice and Form 16A. It **does not recompute** TDS.
4. **No PAN:** the deductor must deduct at the **higher of 20% or the applicable rate** (s.206AA, and the equivalent under the 2025 Act). Store our PAN on all invoices. **Section 206AB (specified person higher rate) was omitted from 1 Apr 2025.** Do not build it.
5. **Lower or nil deduction certificate** (s.197 / equivalent): keep an override table with certificate number, rate, validity from-to and amount cap, per client and section.
6. **TDS applies on the earlier of credit or payment.** An advance received net of TDS must also be split (see journal below).
7. **Credit timing:** book TDS Receivable when the receipt is posted, then **reconcile to Form 26AS / AIS** once the deductor files the quarterly return. Unmatched items sit in a **TDS Mismatch / Recoverable** sub-ledger. Do not claim credit that does not reflect in 26AS.

**Journal entry (confirmed):**

`Dr Bank (net received) / Dr TDS Receivable (TDS deducted) / Cr Debtors (gross invoice value)`

If the client deducts TDS on the **GST-inclusive** amount (contrary to Circular 23/2017), book the excess as a recoverable and raise it with the client. Do not reduce Output GST.

**Config tables (date-effective):**

- `tds_section_master`: section, description, payee-type, rate, single-payment threshold, aggregate threshold, `effective_from`, `effective_to`, `act_reference` (1961 / 2025 table serial).
- `service_tds_map`: service / SAC to section.
- `client_tds_override`: s.197 certificate details.
- Rates and thresholds above are **seed values only**, loaded with their effective dates.

---

## Q5. Deferred revenue for retainer / AMC billed up front

### CA answer

**Recognition schedule: straight-line over the service period, based on time elapsed, posted monthly.**

**Why:** an AMC or retainer is typically a **stand-ready obligation** satisfied over time (Ind AS 115 para 35(a)) because the customer receives and consumes the benefit evenly. Time elapsed is a faithful measure of progress (paras 39-41).

**Schedule rules:**

- **Basis:** daily pro-rata. Each calendar month receives `contract value (ex-GST) × days of service in month / total days of contract`. For a whole-month start (e.g. 1 Apr to 31 Mar) this equals 1/12 per month.
- **Posting frequency:** **monthly**, on the last day of the month. Quarterly is acceptable only if the entity's reporting is quarterly **and** the quarter is the shortest reporting period. Monthly is recommended because the system runs MIS monthly.
- **Exception, usage or milestone-based recognition:** use only where the contract has a **fixed number of visits, hours or defined deliverables** and consumption is not time-even. Then use the output or input method under Q1. Flag it in `service_engagement_type`.
- **Rounding:** compute in paise. The **last period takes the remainder** so total recognised equals contract value exactly.

**Journal entries:**

- **On invoice:** `Dr Debtors / Cr Deferred Revenue (Contract Liability) / Cr Output GST`.
  GST is payable on the **full invoice at invoice or receipt, whichever is earlier** (Q3). It is **not** deferred to match revenue.
- **Each month:** `Dr Deferred Revenue / Cr Service Income`.
- **Presentation:** the portion to be recognised within 12 months is **current**. The balance is **non-current** (Schedule III).

**Mid-term changes:**

| Event | Treatment |
|---|---|
| **Pause**, customer has no access and the entity has no stand-ready obligation | **Stop recognition** from pause date. Extend the end date by the pause length, or per contract. |
| **Pause**, entity remains ready to serve | **Continue recognition.** The obligation is still being satisfied. |
| **Cancellation with refund** | Stop recognition at cancellation date. `Dr Deferred Revenue (unrecognised balance) / Cr Bank (or Refund Liability)`. Issue a **GST credit note** (s.34 CGST Act, subject to the time limit of 30 November following the FY end, or the date of the annual return, whichever is earlier). Reverse GST on the refunded portion. |
| **Cancellation, non-refundable** | Recognise the remaining deferred balance **when no further obligation remains** (the entity has no duty to perform or refund). |
| **Upgrade / extension / scope change** | Treat as a **contract modification** (Ind AS 115 paras 18-21): a separate contract if distinct services are added at standalone price, otherwise a prospective or cumulative catch-up adjustment. |
| **Part-period start or end** | Daily pro-rata, as above. |

**Config to build:**

- `deferred_revenue_schedule`: invoice line, start date, end date, total (ex-GST), recognised to date, status {ACTIVE, PAUSED, CANCELLED, COMPLETED}, method {`STRAIGHT_LINE_DAILY`, `USAGE`, `MILESTONE`}.
- A month-end job that posts one balanced voucher per schedule line, idempotent on `(schedule_id, period)`.

---

## Ledger accounts: confirmation and Schedule III grouping

Names are suggested for **Division II (Ind AS)**. For AS-following entities use Division I grouping, shown in the last column.

| Account | Type | Schedule III grouping (Ind AS, Division II) | Division I (AS) | Used for |
|---|---|---|---|---|
| **Unbilled Revenue (Contract Asset)** | Asset, current | Other current assets (contract asset). Show under **Other financial assets** if only passage of time remains | Other current assets | Q1 / Q2, over-time revenue not yet invoiced |
| **Work-in-Progress (Services)** | Asset, current | **Inventories: work-in-progress** | Inventories | Q2, point-in-time engagements, at cost |
| **Deferred Revenue / Income Received in Advance (Contract Liability)** | Liability | Other current liabilities (current part); Other non-current liabilities (non-current part) | Other current / non-current liabilities | Q5 |
| **Advance from Customer** | Liability, current | Other current liabilities (contract liability) | Other current liabilities | Q3 |
| **TDS Receivable** | Asset | **Current tax assets (net)** (offset against income-tax provision as per Ind AS 12) | Short-term loans and advances / Other current assets | Q4 |

**Additional accounts the posting slice will need:**

- **Output CGST / SGST / IGST Payable**: Other current liabilities, statutory dues.
- **Service Income**: Revenue from operations, sale of services.
- **Refund Liability / Customer Credit Notes Payable**: Other current liabilities.
- **Contract Fulfilment Cost Asset** (if used): Other current assets.
- **TDS Mismatch / Recoverable (sub-ledger of TDS Receivable)**.
- **Provision for Expected Credit Loss on Contract Assets**.

**Control rules:**

- Contract Asset and Contract Liability are **netted per contract**, not across contracts (Ind AS 115 para 105).
- Every posting is a balanced voucher in integer paise, and all rates and thresholds come from date-effective config.

---

## Final determinations on the five residual items

These close the items earlier left open. Each one states the determination, the basis, and what the system must store.

### 1. Entity framework: Ind AS or AS

**Determination: build on Ind AS 115 / Ind AS 2, with an entity-level `accounting_framework` flag so the AS 9 path can be switched on.**

- The brief itself sets an "Ind AS 115 context", so Ind AS is the working assumption.
- Rule for confirming it from entity facts (Companies (Indian Accounting Standards) Rules, 2015): Ind AS is mandatory for listed or about-to-be-listed companies, for unlisted companies with net worth of ₹250 crore or more, and for their holding, subsidiary, associate and joint-venture companies. Any other company may adopt it voluntarily, and once adopted it cannot be reverted. All remaining entities follow AS (AS 9, AS 7 and others).
- Fact the system cannot see and must record at onboarding: listing status, net worth, group position, and whether Ind AS was voluntarily adopted. The framework flag is set from these facts and approved by the CA.
- If the flag is AS: no Contract Asset / Contract Liability terminology (use unbilled revenue and income received in advance), proportionate-completion revenue for services, and WIP per AS 2. The ledger accounts stay the same; only the recognition rules and presentation differ.

### 2. TDS rows under the Income-tax Act 2025

**Determination: confirmed against the published section 393(1) tables. No change in rates or thresholds from the 1961 Act.**

| Old section | Section 393(1) table serial | Payment code | Rate | Threshold |
|---|---|---|---|---|
| 194C, individual / HUF payee | Sl. 6(i).D(a) | 1023 | 1% | ₹30,000 single, ₹1,00,000 aggregate per FY |
| 194C, other payee | Sl. 6(i).D(b) | 1024 | 2% | ₹30,000 single, ₹1,00,000 aggregate per FY |
| 194H | Sl. 1(ii) | 1006 | 2% | ₹20,000 per FY |
| 194-O | Sl. 8(v) | 1035 | 0.1% | ₹5,00,000 per participant per FY for individual / HUF participants (s.393(4)) |
| 194J(a) technical / call centre | Sl. 6(iii).D(a) | 1026 | 2% | ₹50,000 per FY |
| 194J(b) professional | Sl. 6(iii).D(b) | 1027 | 10% | ₹50,000 per FY |

- Effective dates: the 2025 Act applies from **1 April 2026**. Rates and thresholds for 194C, 194H and 194-O carry over unchanged. 194H at 2% runs from 1 Oct 2024 with the ₹20,000 threshold from 1 Apr 2025. 194-O at 0.1% runs from 1 Oct 2024.
- Some secondary sources still show 194-O at 1%. That is the pre-October 2024 rate. Use 0.1%.
- Store the payment code in `tds_section_master` alongside the old section name. Return filing and Form 26AS / AIS matching now work on the code and table serial.
- Engineering note: seed these as rows with `effective_from`. Do not branch in code on the Act. Receipts dated before 1 Apr 2026 map to the 1961 Act section, and receipts from that date map to the 2025 Act table serial.

### 3. GST on advances: tax-inclusive

**Determination: confirmed. Where the advance is received as a lump sum without GST shown separately, treat it as inclusive of GST and back-calculate tax as advance × rate / (100 + rate).**

- This is the established departmental position and it is how GSTR-1 Table 11 expects advances to be reported (tax computed on the gross amount received).
- **Exception:** if the contract or receipt voucher quotes the advance exclusive of GST and the customer pays GST on top, the taxable value is the amount quoted and tax is added.
- System rule: a flag on each receipt, `advance_tax_basis` ∈ {`INCLUSIVE` (default), `EXCLUSIVE`}, set from the payment terms. The receipt voucher must show taxable value, tax and total on whichever basis is used. The same basis must be used when the advance is later adjusted against the invoice.
- On the final invoice, show the advance adjusted and the GST already paid, so GST is not charged twice.

### 4. Book-tax approach for service contracts

**Determination: confirmed. Tax follows a prescribed method by contract type, and book recognition may differ.**

- Section 43CB of the 1961 Act is re-enacted as **section 57 of the Income-tax Act 2025** (Chapter IV, Computation of Total Income), applying from 1 April 2026. ICDS are notified under section 276(2) of the 2025 Act (previously section 145(2)).
- Section 57 requires:
  - **Percentage-of-completion** as the default for service and construction contracts.
  - **Project completion method** for service contracts of **90 days or less**.
  - **Straight-line method** for service contracts involving an **indeterminate number of acts over a specified period** (typically retainers and AMCs).
- Contract revenue includes **retention money**, and contract costs are not reduced by incidental interest, dividends or capital gains.
- Effect on the build:
  - AMC / retainer: book (Q5) and tax both straight-line, so no timing difference.
  - Point-in-time engagements (Q1) longer than 90 days: book may recognise at acceptance while tax requires percentage-of-completion. This creates a **timing difference** and deferred tax (Ind AS 12, or AS 22 for AS entities).
  - Retention money: included in tax revenue even where book revenue is constrained.
- System fields: `tax_method` per engagement type ∈ {`POC`, `PROJECT_COMPLETION_LE_90D`, `STRAIGHT_LINE`}, `contract_duration_days`, and a book-tax reconciliation report listing the difference per contract per year. The tax-method rules also go in `act_reference` (s.43CB / s.57) so the reference follows the effective date.

### 5. Performance-obligation assessment table (starting position for sign-off)

**Determination: the table below is the CA's proposed classification. It becomes effective only when management and the CA sign each row, with reviewer name and date. No engagement type posts until signed.**

| Engagement type | Recognition (book) | Basis (Ind AS 115) | Measure of progress | Tax method (s.57) | Status |
|---|---|---|---|---|---|
| Time and material / hourly | Over time | Para 35(a), right-to-invoice expedient B16 | Hours × rate-card rate | POC | Proposed |
| Fixed-fee consulting / advisory | Over time | Para 35(a) | Input method: hours (or cost) to total estimated | POC (or project completion if 90 days or less) | Proposed |
| Implementation / development on customer-owned environment | Over time | Para 35(b) | Input method, cost-to-cost | POC | Proposed |
| Development where customer gets nothing until final delivery and there is no enforceable right to payment for work to date | Point in time | Para 38 | Acceptance | POC if over 90 days (timing difference) | Proposed, needs contract review |
| Retainer / AMC (time-based, stand-ready) | Over time | Para 35(a) | Time elapsed, daily straight-line | Straight-line | Proposed |
| AMC with fixed visits or defined deliverables | Over time | Para 35(a) | Output method (visits delivered / total) | POC | Proposed, needs contract review |
| Certification / audit sign-off deliverable | Point in time | Para 38 | Acceptance or issue of report | Project completion if 90 days or less, else POC | Proposed, needs contract review |

Each row also needs, before sign-off: the distinct-PO analysis, standalone selling price approach, variable-consideration treatment, and principal-vs-agent view for pass-through costs.

**Store per row:** `recognition_method`, `measure_of_progress`, `tax_method`, `assessed_by`, `assessed_on`, `approved_by_management`, `approved_by_ca`, `status` ∈ {`PROPOSED`, `APPROVED`}. The posting engine must refuse to post for an engagement type whose status is not `APPROVED`.

---

*All five items are now determined. The only inputs the system cannot supply are the entity facts in item 1 and the signatures in item 5.*
