# Phase 2 supplier return / debit-note contract

**Status:** implemented and verified locally. Production migration, deployment
and commit/push remain separate operations.

**Scope:** Phase 2, functional specification §§2, 3.4, 3.5 and 8.

## Implementation result

- Migration `0008_supplier_returns.sql`, the admin-only `POST /debit-notes`
  route, frozen purchase evidence, FIFO source-lot planner, ledger builder and
  request-fingerprint idempotency are implemented.
- Targeted handler tests pass **6/6**; the full Worker suite passes **394/394**;
  the opt-in real local-D1 split/debit-note suite passes **22/22**.
- The local disposable D1 has `0008` applied. Production has not received this
  migration or route deployment.

## 1. Findings from the current implementation

- `POST /purchases` creates one `purchase_lines` row and one FIFO
  `stock_lots` row per purchased line. The lot keeps `purchase_line_id`,
  `qty_remaining` and `cost_remaining_paise`, so the original stock provenance
  exists.
- A purchase currently stores tax totals on its header and only one
  `tax_paise` value on each line. It does not persist supplier state, the
  original registration/ITC decision, or line-level CGST/SGST/IGST amounts.
  Current settings therefore cannot safely reconstruct an old purchase's input
  tax split after settings change.
- `planConsume()` and `planReturn()` establish the repository's exact FIFO
  remainder rule: a full remainder is taken as-is; a partial remainder uses
  `divRound(cost_remaining * quantity, quantity_remaining)`; the final units
  take whatever remains.
- Sales credit notes already use immutable source rows, decrementing returnable
  counters, allocation provenance and one atomic D1 batch. Supplier returns
  should follow that shape, but must not reuse sales tables or COGS allocations.
- There is no active supplier-return/debit-note route or document schema.
- The current database has no `company_id`/tenant context and the current token
  does not provide one. A new public route cannot claim cross-tenant isolation
  until the server-side tenancy boundary is approved.

## 2. Proposed bounded v1 contract

### 2.1 Supported document

The first implementation should support a **linked purchase return only**:

- The request names one original purchase and one or more original purchase
  lines.
- Each requested quantity is returned to the supplier from stock that remains
  in the source purchase line's FIFO lot(s).
- Partial and full returns are supported, including multiple partial notes that
  conserve every quantity, tax component and paisa.
- A source purchase line cannot be returned after its available source stock is
  exhausted. If some of its goods were already sold, the requested return is
  rejected rather than inventing stock or silently switching to another
  purchase.
- The return reason is one of the Phase 2 codes: `wrong_item`, `quality_issue`,
  `excess_supply` or `damaged_in_transit`. “Damaged/lost by this business” is a
  separate damage/loss voucher and is out of this contract.

Standalone supplier returns are **not enabled in v1**. They need an explicit
stock source, tax evidence and vendor-document policy that the current schema
does not provide. Until that policy is approved, the API should reject a
request without `original_purchase_id` rather than infer a cost or GST split.

### 2.2 Proposed request

The route name is provisional and requires API approval:

```json
POST /debit-notes
{
  "client_ref": "offline-unique-id",
  "original_purchase_id": 123,
  "lines": [
    { "purchase_line_id": 456, "qty": 1 }
  ],
  "reason": "wrong_item",
  "note_date": "2026-10-08",
  "source": "web",
  "actor_id": "optional-actor",
  "business_date": "2026-10-08",
  "narration": "Returned wrong item to supplier"
}
```

Validation contract:

- `client_ref` is a non-empty bounded string and is the idempotency key.
- `original_purchase_id` is a positive safe integer.
- `lines` is non-empty, has no duplicate `purchase_line_id`, and each `qty` is
  a positive safe integer.
- Every line belongs to `original_purchase_id`; service lines are impossible.
- `reason`, `source`, `note_date` and `business_date` use the same strict
  validation style as the existing document writers.
- The server computes all paise figures from frozen purchase evidence. The
  client cannot submit taxable value, GST or total amounts.
- The first enabled tax path requires the original purchase to contain the
  stored supplier-state, registration/ITC snapshot and line-level tax split.
  Legacy tax-bearing purchases without that evidence are rejected with a
  reviewable conflict, not recomputed using current settings.

### 2.3 Proposed response and retry behavior

First success:

```json
{ "ok": true, "debit_note_no": "DN/26-27/0001" }
```

An exact retry with the same `client_ref` returns HTTP 200 with
`{ "ok": true, "duplicate": true, "debit_note_no": "..." }`. It creates no
second document, stock allocation, voucher or number. A conflicting request
under an already-used `client_ref` must be either rejected with 409 using a
stored request fingerprint, or explicitly retain the repository's existing
same-key-is-completed semantics; this decision is required before API coding.

## 3. Exact accounting contract

The debit note does not assume that a supplier has already refunded cash. It
reduces the vendor balance; any later vendor refund/settlement is a separate
payment/receipt transaction.

### 3.1 Regular purchase with eligible input tax

For each returned line, let:

- `stock_cost` be the exact FIFO cost removed from the source lot(s),
- `cgst`, `sgst`, `igst` be the exact portions of the line's remaining frozen
  tax counters,
- `total = stock_cost + cgst + sgst + igst`.

The debit-note voucher is:

```text
Dr 2000 Sundry Creditors       total
Cr 1200 Stock in Hand          stock_cost
Cr 1300 Input CGST             cgst
Cr 1310 Input SGST             sgst
Cr 1320 Input IGST             igst
```

Zero-valued lines are omitted. Intra-state purchases use CGST+SGST; inter-state
purchases use IGST, based on the frozen original purchase evidence, never on a
new client choice.

Example: a three-unit intra-state purchase has stock cost 1000 paise, CGST 90
and SGST 90. Returning one unit with FIFO cost 333 posts:

```text
Dr 2000  393
Cr 1200  333
Cr 1300   30
Cr 1310   30
```

The voucher balances at 393 paise. Returning the final two units consumes the
remaining 667 stock paise and 60+60 tax paise, conserving 1000 stock paise and
180 input-tax paise exactly.

### 3.2 Non-creditable/composition/unregistered original purchase

If the original purchase snapshot says input tax was not creditable, its tax is
already included in the stock-lot cost and no input-GST asset was posted. The
debit note is:

```text
Dr 2000 Sundry Creditors       stock_cost
Cr 1200 Stock in Hand          stock_cost
```

No current registration setting may change this historical treatment.

### 3.3 Stock behavior

- Plan source lots by `purchase_line_id`, ordered by `received_at, id`, using the
  exact FIFO remainder rule.
- Decrement `qty_remaining` and `cost_remaining_paise` on those original lots;
  v1 does not create a new lot.
- Record every source-lot allocation in a dedicated
  `purchase_return_allocations` table. Original lot IDs and costs remain
  immutable evidence.
- A return cannot make quantity or cost negative. A stale source-lot snapshot,
  stale purchase-line counters or insufficient stock aborts the whole batch.

## 4. Proposed schema seam (requires schema approval)

This is a proposal, not a migration. The migration must be a new, reviewed
file; applied migrations and `0006_user_rbac_audit.sql` must not be edited.

### 4.1 Frozen purchase evidence

Extend future purchase records with:

- purchase-level supplier-state and registration/ITC snapshot;
- purchase-line `cgst_paise`, `sgst_paise`, `igst_paise` components;
- purchase-line `stock_cost_paise`, so the original ledger/lot cost is explicit;
- purchase-line returnable counters for quantity, stock cost and each tax
  component, all guarded by `CHECK (... >= 0)`.

New purchase writes must populate these values from the original transaction.
Existing tax-bearing rows must not be backfilled by guessing a split. They are
returnable only after reviewed evidence is imported/reconciled. Zero-tax rows
may be backfilled as zero-component evidence if that treatment is approved.

### 4.2 Debit-note documents

Add dedicated tables, provisionally:

- `purchase_debit_notes`: `client_ref` primary key, `note_no`, dates, source
  purchase identity/supplier snapshots, reason, registration/ITC snapshot,
  taxable/CGST/SGST/IGST/total/stock-cost amounts, actor/business date and
  voucher reference metadata;
- `purchase_debit_note_lines`: copied product/tax identity, source
  `purchase_line_id`, quantity, taxable/tax components and stock cost;
- `purchase_return_allocations`: debit-note-line ID, source purchase-line ID,
  original lot ID, quantity, cost and mode (`original_lot`).

Use a separate configurable `debit_note_series` and a server-assigned
`DN/<fy>/<sequence>` number. The length and allowed characters must use the
same configuration validation as existing legal document numbering. The
series increment, document rows, source-counter updates, lot updates and
voucher rows must be in one transaction so rejected requests do not consume a
number.

## 5. Atomic posting algorithm

1. Parse and validate the request and check the idempotency key.
2. Load the original purchase, frozen evidence and requested lines; reject
   ownership mismatches, missing evidence, invalid dates and unavailable stock.
3. Plan all source-lot allocations and exact counter portions without writing.
4. Build the debit-note voucher only through the ledger builder and assert
   debits equal credits.
5. Build one D1 batch containing, in dependency order:
   - debit-note series increment;
   - debit-note header and lines;
   - source-counter snapshot assertions and decrements;
   - source-lot allocation rows and guarded lot decrements;
   - voucher and voucher lines.
6. Execute the batch. Any uniqueness, CHECK, foreign-key or stale-snapshot
   failure rolls back every preceding statement, including numbering.
7. Read back the committed number and return it. A duplicate retry reads the
   existing document and does not re-plan or mutate stock.

## 6. Acceptance matrix for implementation

The implementation is not complete until targeted tests cover:

1. Linked regular intra-state partial return: exact stock, CGST/SGST, creditor
   debit and balanced voucher.
2. Linked regular inter-state partial return: exact IGST and no CGST/SGST.
3. Full return after multiple partial returns: every quantity, lot cost and tax
   counter reaches zero; cumulative stock and tax equal the original purchase.
4. Uneven FIFO costs: multiple source lots allocate in order and conserve every
   paisa, including a 333/334/333-style remainder sequence.
5. Composition/non-creditable purchase: tax remains in stock cost and no input
   GST reversal line is posted.
6. A purchase line whose goods were already sold: unavailable quantity returns
   409 and leaves all rows, lots, counters, numbering and vouchers unchanged.
7. Unknown purchase, line from another purchase, duplicate line, service line,
   zero/negative/unsafe quantity, malformed date and unsupported reason: reject
   before writes.
8. Stale source lot/counter during the batch: complete rollback, including
   earlier allocations, debit-note series and voucher rows.
9. Exact idempotent retry: same response identity, one document, one voucher,
   one set of allocation rows and one series number.
10. Document date before the original purchase date: reject without writes.
11. Trial balance: every debit note balances and the global trial balance stays
    at zero.
12. Cross-document/tenant boundary: a request cannot use a source row outside
    its server-authenticated company scope. This case is blocked until the
    tenancy context is approved and available to the API.
13. Legacy tax-bearing purchase without frozen split evidence: reject rather
    than derive tax from mutable settings.
14. Standalone return: reject in v1 with no stock, tax, document or voucher
    writes.

## 7. Decisions applied before implementation

1. **Posting/API:** `POST /debit-notes` is admin-only, linked-purchase-only,
   and reduces Sundry Creditors; it does not assume immediate cash/bank refund.
2. **Schema:** the frozen purchase evidence, returnable counters, three
   debit-note tables, allocation table and configurable `DN` series are in
   migration `0008_supplier_returns.sql`.
3. **Tax/CA:** the owner confirmed CA approval for the stated supplier-return
   input-tax reversal treatment, including composition/unregistered handling.
4. **Standalone returns:** remain disabled because v1 requires an original
   purchase and its stock/tax evidence.
5. **Tenant boundary:** one Worker/D1 deployment currently represents one
   company/GSTIN. A future shared-database company model needs a separate
   server-authenticated design; client-selected company names are not trusted.
6. **Idempotency:** exact retries return the stored note; a changed body under
   the same `client_ref` returns 409 using the persisted request fingerprint.

Production migration/deployment and any future shared-database tenancy remain
separate approvals.
