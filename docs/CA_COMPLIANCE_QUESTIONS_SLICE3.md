# CA Confirmation Questions: Slice 3

Date prepared: 2026-12-21

Please review the questions below and provide a written decision for each applicable item. These questions are intended to resolve accounting and GST policy before the related posting behavior is implemented or enabled. No answer is assumed by the current software behavior.

For each answer, please identify the applicable law/rule or accounting basis, effective date, required source evidence, and at least one worked example where an amount or journal entry is involved. Please note any answer that should be reviewed again after a law/rate change.

## Current Slice 3 blockers

### A. GRN cost and purchase-invoice variance

**Current facts**

- The functional specification requires a Goods Receipt Note (GRN) to update stock before purchase-invoice approval, with a three-way match among purchase order, GRN, and invoice.
- The current Worker records the purchase and creates FIFO lots at invoice posting. It does not have a GRN route/model that establishes receipt-time stock cost.
- The project record says the user supplied CA confirmation for the GRN contra account **2000 Sundry Creditors**. The provisional FIFO cost source and later invoice-variance treatment remain unresolved.
- The specification says landed freight/customs/insurance is apportioned by item value or weight, but the applicable choice and evidence still need confirmation for this business.

**G1. Receipt-time provisional cost**

What evidence should determine the provisional FIFO cost recorded when goods are received but the supplier invoice is not yet approved? Please specify the accepted source documents/values and the fallback when the purchase order, delivery document, or other available evidence does not provide a reliable cost. If different sources are acceptable in different circumstances, please state the precedence and approval requirements.

**G2. Supplier invoice differs from GRN cost**

When the approved supplier invoice differs from the provisional GRN cost, how should the difference be recognized and allocated? Please cover separately the quantity still in stock and the quantity already sold/consumed, including the journal accounts, FIFO-layer treatment, effective date, and treatment where the original financial period is locked.

**G3. Landed costs, discounts, and later charges**

Which freight, customs, insurance, rebates, or other directly attributable charges belong in FIFO inventory cost for this business? Should allocation use item value, weight, or another documented basis? Please specify treatment and rounding when the charge is received after the goods or invoice, and whether any component is handled separately for GST purposes.

**G4. Three-way match and exceptions**

What evidence and approval should be required when the purchase order, GRN, and invoice quantities or values do not match? Please identify whether partial receipts/invoices can be approved and what variance tolerance, if any, should be configured. Do not provide a tolerance as a hard-coded rule unless it is intended to apply across suppliers/items.

**Requested example**

Please provide one worked example covering a GRN with provisional cost, a later invoice difference, and a portion of the received quantity already sold. Include the expected Dr/Cr entries and the FIFO carrying value after the adjustment.

### B. Damage, loss, theft, expiry, and free samples: ITC reversal

**Current facts**

- The functional specification requires a separate stock-loss voucher, not a sale or purchase, and states that ITC already claimed on affected goods must be reversed under CGST Act Section 17(5)(h). The applicable treatment by event, goods type, and claim evidence has not been finalized for implementation; please confirm which cases and amounts are legally applicable.
- The Worker and Android local policy currently refuse damage, theft, free-sample, and expiry stock-out posting rather than calculate an ITC reversal.
- D1 retains invoice-line GST amounts and an input-tax-creditable snapshot for linked purchases, but does not record whether eligible ITC was actually claimed in a filed return. Opening/legacy stock may lack a purchase-line link, and the Android FIFO snapshot does not contain purchase-tax attribution.
- The tracker therefore does not treat stored invoice tax alone as proof that ITC was actually claimed.

**B1. Trigger and evidence of ITC actually claimed**

What evidence is sufficient to establish that ITC for the affected goods was actually claimed and is subject to reversal? Should the voucher require a link to the relevant purchase invoice/line and filed return/reconciliation evidence? What should happen when the source invoice exists but actual claim status is unavailable or disputed?

**B2. Partial quantity and mixed GST components**

For a partial loss/damage of goods, what amount of CGST/SGST/IGST/cess should be reversed from the original source line? Please specify the quantity/value basis, treatment of prior returns or previous partial write-offs, allocation across FIFO lots, and rounding/remainder rule so repeated partial events cannot reverse more than the eligible amount.

**B3. Capital goods**

What rule and evidence should apply to capital goods, including any remaining-useful-life or Rule 44 treatment? Please state how the required amount and effective date are determined, and whether the same voucher/accounting flow as inventory inputs is appropriate.

**B4. Scrap, salvage, insurance, and recovery**

How should salvage/scrap value, insurance claims/recoveries, and other compensation affect the loss expense, stock value, and ITC reversal? Please distinguish the ITC reversal from any separate GST treatment of a scrap/disposal supply and specify the required dates/documents.

**B5. Opening or legacy stock without source evidence**

What is the approved treatment when damaged/lost stock has no traceable purchase invoice or reliable ITC-claim history? Please specify whether such cases must be held for manual review, what alternative evidence can support a decision, and the audit record required. The software must not infer that ITC was either claimed or not claimed solely because a source row is missing.

**B6. Reason-code scope**

Please confirm the GST/accounting treatment and evidence for each relevant reason: transit damage, manufacturing defect, expiry, theft, fire, other loss, and free sample. If any reason is a deemed supply or requires separate output GST treatment, please identify that case and its required voucher/report evidence.

**B7. Ordinary stock-count shortage / shrinkage**

For goods on which input tax was claimed, does an ordinary `recount_down` or `shrinkage` adjustment require a proportionate ITC reversal under Section 17(5)(h)? Please distinguish a documented physical loss from a count correction, an unresolved variance, or a data-entry correction, and specify the evidence that allows the system to classify each case. What should happen when the item is input-taxed but the actual claim status is unavailable? Until that distinction is confirmed, the current offline flow rejects the listed damage/loss reasons but permits ordinary negative adjustments.

**Requested examples**

Please provide worked examples for (1) a partial loss of regular inventory with ITC claimed, (2) a capital-goods loss, and (3) damaged goods with scrap or insurance recovery. Include the expected Dr/Cr entries and the tax amount or formula for each.

## Related GST questions (separate from the two blockers above)

These items are already recorded in `PROGRESS.md`. They may affect the relevant later gate, but are separated here so they are not mistaken for a decision to change the GRN or damage workflow.

### C. Sales credit-note output-tax adjustment

The Android local commercial credit-note path currently posts with `tax_adjusted = false`. Before enabling a credit note that reduces output GST, please confirm:

- Which return, discount, price-adjustment, or other events qualify for output-tax reduction, and which must remain commercial-only notes.
- What evidence is required for recipient ITC reversal when applicable, and what evidence is required to show that tax incidence was not passed on in other cases.
- Which original invoice date, recipient registration/GSTIN, place-of-supply, and effective-dated rules must be snapshotted and retained.
- How partial credit notes, cumulative rounding, and GSTR-3B reporting should behave so total reductions cannot exceed the original eligible tax.

Please include the effective dates and worked examples for a registered recipient who claimed ITC and for a case where the recipient did not claim ITC or tax incidence was not passed on.

### D. Customer advances identified for taxable services

This is a separate service-module question, not a decision to add service billing to the current Slice 3 scope. The local customer receipt currently credits Customer Advances and has no service classification or output-tax calculation.

When a customer receipt is an advance for an identified taxable service, what classification, time-of-supply date, GST components, and evidence are required? How should an advance that is not yet linked to a service/invoice be handled until it is classified, and how should later invoice adjustment avoid duplicate tax recognition?

## CA response record

Please use this table or attach a signed response referencing the IDs above.

| ID | Decision / answer | Basis or source | Effective date | Worked example / evidence required | CA name and date |
|---|---|---|---|---|---|
| G1 |  |  |  |  |  |
| G2 |  |  |  |  |  |
| G3 |  |  |  |  |  |
| G4 |  |  |  |  |  |
| B1 |  |  |  |  |  |
| B2 |  |  |  |  |  |
| B3 |  |  |  |  |  |
| B4 |  |  |  |  |  |
| B5 |  |  |  |  |  |
| B6 |  |  |  |  |  |
| B7 |  |  |  |  |  |
| C1 |  |  |  |  |  |
| C2 |  |  |  |  |  |
| C3 |  |  |  |  |  |
| C4 |  |  |  |  |  |
| D1 |  |  |  |  |  |

## Implementation gate

For the current Slice 3 gates, keep GRN invoice-variance posting and damage/loss ITC-reversal posting disabled until the applicable G/B decisions are recorded and reviewed. Sections C and D are separate related questions, not additional current Slice 3 blockers: keep Android sales credit notes at the current non-tax-adjusted behavior, and do not treat a generic customer advance as a GST-calculated service advance, until their decisions and separately scoped implementation work are complete. A CA response is policy input; it does not by itself approve a schema/API/posting change, production action, or release. Implement confirmed behavior through the shared ledger and add exact tests for approved examples before enabling it.
