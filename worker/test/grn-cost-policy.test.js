import test from 'node:test';
import assert from 'node:assert/strict';
import {
  allocateGrnInvoiceVariance,
  planGrnInvoiceMatch,
  resolveGrnCost,
  totalGrnCostPaise,
} from '../src/grn-cost.js';

test('GRN cost prefers an approved in-quantity PO line and excludes GST', () => {
  assert.deepEqual(resolveGrnCost({
    approvedPo: { unitCostPaise: 12_345, quantityWithinOrder: true },
    deliveryDocument: { unitCostPaise: 13_000, ownerApproved: true },
    lastApprovedInvoice: { unitCostPaise: 11_000, ownerApproved: true },
    gstPaise: 2_222,
  }), {
    unitCostPaise: 12_345,
    source: 'approved_po',
    estimated: false,
    status: 'ready',
    saleBlocked: false,
  });
});

test('GRN cost uses owner-approved delivery document only when PO has no usable price', () => {
  const result = resolveGrnCost({
    approvedPo: { unitCostPaise: null, quantityWithinOrder: true },
    deliveryDocument: { unitCostPaise: 8_500, ownerApproved: true },
  });
  assert.equal(result.unitCostPaise, 8_500);
  assert.equal(result.source, 'delivery_document');
  assert.equal(result.estimated, false);
});

test('unapproved delivery price falls through to owner-approved last invoice estimate', () => {
  const result = resolveGrnCost({
    deliveryDocument: { unitCostPaise: 8_500, ownerApproved: false },
    lastApprovedInvoice: { unitCostPaise: 7_250, ownerApproved: true },
  });
  assert.equal(result.unitCostPaise, 7_250);
  assert.equal(result.source, 'last_approved_invoice');
  assert.equal(result.estimated, true);
});

test('owner-approved missing price creates zero-value cost-pending stock blocked from sale', () => {
  assert.throws(() => resolveGrnCost({}), /cost-pending receipt requires owner approval/);
  assert.deepEqual(resolveGrnCost({ ownerApprovedPending: true }), {
    unitCostPaise: 0,
    source: 'cost_pending',
    estimated: false,
    status: 'cost_pending',
    saleBlocked: true,
  });
});

test('owner override permits sale of cost-pending stock without inventing a cost', () => {
  const result = resolveGrnCost({ ownerApprovedPending: true, allowPendingCostSale: true });
  assert.equal(result.unitCostPaise, 0);
  assert.equal(result.status, 'cost_pending');
  assert.equal(result.saleBlocked, false);
});

test('an over-receipted PO is rejected before any fallback cost unless owner-approved', () => {
  assert.throws(() => resolveGrnCost({
    approvedPo: { unitCostPaise: 1_000, quantityWithinOrder: false },
    deliveryDocument: { unitCostPaise: 2_000, ownerApproved: true },
    lastApprovedInvoice: { unitCostPaise: 3_000, ownerApproved: true },
    ownerApprovedPending: true,
  }), /over-receipt requires explicit owner approval/);
  const approved = resolveGrnCost({
    approvedPo: { unitCostPaise: 1_000, quantityWithinOrder: false, ownerApprovedOverReceipt: true },
  });
  assert.equal(approved.source, 'approved_po');
});

test('invalid paise values and unauthorised source prices are rejected', () => {
  assert.throws(() => resolveGrnCost({
    approvedPo: { unitCostPaise: -1, quantityWithinOrder: true },
  }), /non-negative safe integer/);
  assert.throws(() => resolveGrnCost({
    deliveryDocument: { unitCostPaise: 1_000, ownerApproved: false },
    lastApprovedInvoice: { unitCostPaise: 1_000, ownerApproved: false },
  }), /owner approval/);
});

test('GRN line cost uses integer milli-units and half-up paise rounding', () => {
  assert.equal(totalGrnCostPaise(12_345, 1_500), 18_518);
  assert.equal(totalGrnCostPaise(1, 500), 1);
  assert.equal(totalGrnCostPaise(1, 499), 0);
  assert.equal(totalGrnCostPaise(0, 1_000), 0);
});

test('GRN line cost rejects invalid or unsafe integer inputs', () => {
  assert.throws(() => totalGrnCostPaise(-1, 1_000), /safe paise/);
  assert.throws(() => totalGrnCostPaise(1, 0), /positive milli-units/);
  assert.throws(() => totalGrnCostPaise(Number.MAX_SAFE_INTEGER, 100_000_000), /exceeds the safe integer/);
});

test('invoice cost variance splits between the same FIFO lot and sold quantity', () => {
  assert.deepEqual(allocateGrnInvoiceVariance({
    invoiceCostPaise: 11_000,
    provisionalCostPaise: 10_000,
    receivedQtyMilli: 100_000,
    onHandQtyMilli: 40_000,
  }), {
    totalVariancePaise: 1_000,
    inventoryVariancePaise: 400,
    cogsVariancePaise: 600,
  });
});

test('negative invoice variance reverses inventory and sold-cost portions exactly', () => {
  assert.deepEqual(allocateGrnInvoiceVariance({
    invoiceCostPaise: 9_000,
    provisionalCostPaise: 10_000,
    receivedQtyMilli: 100_000,
    onHandQtyMilli: 40_000,
  }), {
    totalVariancePaise: -1_000,
    inventoryVariancePaise: -400,
    cogsVariancePaise: -600,
  });
});

test('partial inventory variance uses deterministic paise rounding and conserves total', () => {
  const result = allocateGrnInvoiceVariance({
    invoiceCostPaise: 1_001,
    provisionalCostPaise: 1_000,
    receivedQtyMilli: 3_000,
    onHandQtyMilli: 1_000,
  });
  assert.deepEqual(result, {
    totalVariancePaise: 1,
    inventoryVariancePaise: 0,
    cogsVariancePaise: 1,
  });
  assert.equal(result.inventoryVariancePaise + result.cogsVariancePaise, result.totalVariancePaise);
});

test('invoice variance rejects invalid quantities and unsafe amounts', () => {
  assert.throws(() => allocateGrnInvoiceVariance({
    invoiceCostPaise: -1,
    provisionalCostPaise: 0,
    receivedQtyMilli: 1_000,
    onHandQtyMilli: 0,
  }), /invoice and provisional cost/);
  assert.throws(() => allocateGrnInvoiceVariance({
    invoiceCostPaise: 1,
    provisionalCostPaise: 0,
    receivedQtyMilli: 1_000,
    onHandQtyMilli: 1_001,
  }), /on-hand quantity/);
});

test('partial invoice match consumes the oldest received quantity and allocates sold variance to COGS', () => {
  assert.deepEqual(planGrnInvoiceMatch({
    receivedQtyMilli: 100_000,
    alreadyMatchedQtyMilli: 0,
    matchQtyMilli: 50_000,
    onHandQtyMilli: 40_000,
    provisionalUnitCostPaise: 10_000,
    invoiceCostPaise: 550_000,
  }), {
    matchedStartQtyMilli: 0,
    matchedEndQtyMilli: 50_000,
    matchedOnHandQtyMilli: 0,
    provisionalCostPaise: 500_000,
    totalVariancePaise: 50_000,
    inventoryVariancePaise: 0,
    cogsVariancePaise: 50_000,
  });
});

test('later partial invoice match assigns only the still-on-hand suffix to inventory', () => {
  assert.deepEqual(planGrnInvoiceMatch({
    receivedQtyMilli: 100_000,
    alreadyMatchedQtyMilli: 50_000,
    matchQtyMilli: 50_000,
    onHandQtyMilli: 40_000,
    provisionalUnitCostPaise: 10_000,
    invoiceCostPaise: 550_000,
  }), {
    matchedStartQtyMilli: 50_000,
    matchedEndQtyMilli: 100_000,
    matchedOnHandQtyMilli: 40_000,
    provisionalCostPaise: 500_000,
    totalVariancePaise: 50_000,
    inventoryVariancePaise: 40_000,
    cogsVariancePaise: 10_000,
  });
});

test('partial GRN matches conserve rounded provisional cost and reject overbilling', () => {
  const first = planGrnInvoiceMatch({
    receivedQtyMilli: 1_000,
    alreadyMatchedQtyMilli: 0,
    matchQtyMilli: 500,
    onHandQtyMilli: 1_000,
    provisionalUnitCostPaise: 1,
    invoiceCostPaise: 1,
  });
  const second = planGrnInvoiceMatch({
    receivedQtyMilli: 1_000,
    alreadyMatchedQtyMilli: 500,
    matchQtyMilli: 500,
    onHandQtyMilli: 1_000,
    provisionalUnitCostPaise: 1,
    invoiceCostPaise: 1,
  });
  assert.equal(first.provisionalCostPaise + second.provisionalCostPaise, 1);
  assert.throws(() => planGrnInvoiceMatch({
    receivedQtyMilli: 1_000,
    alreadyMatchedQtyMilli: 750,
    matchQtyMilli: 251,
    onHandQtyMilli: 1_000,
    provisionalUnitCostPaise: 1,
    invoiceCostPaise: 1,
  }), /exceeds the unbilled GRN quantity/);
});
