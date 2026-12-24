import test from 'node:test';
import assert from 'node:assert/strict';
import { planInventoryWriteoffItc } from '../src/stock-writeoff-policy.js';

const evidence = {
  purchaseInvoiceId: 'INV-1', purchaseLineId: 'LINE-1',
  gstr3bPeriod: '2026-11', gstr3bFiledAt: '2026-12-18',
  gstr2bReference: '2B-INV-1', reviewerId: 'reviewer-1', reviewedAt: '2026-12-19',
};
const line = {
  id: 'LINE-1', purchaseInvoiceId: 'INV-1', companyId: 'co-1', productId: 'item-1', quantityMilli: 3_000,
  itcPaise: { cgst: 101, sgst: 101, igst: 0, cess: 0 },
  returnedMilli: 0, previouslyWrittenOffMilli: 0,
  reversedPaise: { cgst: 0, sgst: 0, igst: 0, cess: 0 },
};
const lot = { id: 'lot-1', companyId: 'co-1', productId: 'item-1', sourceLineId: 'LINE-1', quantityMilli: 1_000 };

test('a claimed loss requires at least one source line and FIFO allocation', () => {
  assert.equal(planInventoryWriteoffItc({ companyId: 'co-1', claimStatus: 'claimed', evidence,
    sourceLines: [], lots: [lot] }).status, 'held');
  assert.equal(planInventoryWriteoffItc({ companyId: 'co-1', claimStatus: 'claimed', evidence,
    sourceLines: [line], lots: [] }).status, 'held');
});

test('one FIFO lot cannot be counted twice in a loss reversal', () => {
  const result = planInventoryWriteoffItc({ companyId: 'co-1', claimStatus: 'claimed',
    evidence, sourceLines: [line], lots: [lot, { ...lot }] });
  assert.equal(result.status, 'held');
});

test('claimed write-off calculates separate component reversals from filed evidence', () => {
  const result = planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence, sourceLines: [line], lots: [lot],
  });
  assert.equal(result.status, 'ready');
  assert.deepEqual(result.reversals, [{
    sourceLineId: 'LINE-1', quantityMilli: 1_000,
    componentsPaise: { cgst: 34, sgst: 34, igst: 0, cess: 0 },
  }]);
});

test('not-claimed evidence records zero reversal and unknown or disputed status is held', () => {
  const notClaimed = planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'not_claimed', evidence, sourceLines: [line], lots: [lot],
  });
  assert.deepEqual(notClaimed, { status: 'ready', reversals: [] });
  for (const claimStatus of ['unknown', 'disputed']) {
    assert.equal(planInventoryWriteoffItc({
      companyId: 'co-1', claimStatus, evidence, sourceLines: [line], lots: [lot],
    }).status, 'held');
  }
});

test('last remaining quantity takes exact component residue without exceeding line ITC', () => {
  const partial = {
    ...line, quantityMilli: 3_000,
    reversedPaise: { cgst: 33, sgst: 33, igst: 0, cess: 0 },
    previouslyWrittenOffMilli: 2_000,
  };
  const result = planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence, sourceLines: [partial],
    lots: [{ ...lot, quantityMilli: 1_000 }],
  });
  assert.deepEqual(result.reversals[0].componentsPaise, { cgst: 68, sgst: 68, igst: 0, cess: 0 });
});

test('missing filed evidence and cross-company/source mismatch fail closed', () => {
  assert.equal(planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence: { ...evidence, gstr3bFiledAt: null },
    sourceLines: [line], lots: [lot],
  }).status, 'held');
  assert.equal(planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence,
    sourceLines: [{ ...line, companyId: 'co-2' }], lots: [lot],
  }).status, 'held');
  assert.equal(planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence, sourceLines: [line],
    lots: [{ ...lot, sourceLineId: 'other-line' }],
  }).status, 'held');
  assert.equal(planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed', evidence, sourceLines: [line],
    lots: [{ ...lot, productId: 'other-item' }],
  }).status, 'held');
});

test('FIFO lots from separate invoice lines require line-specific evidence', () => {
  const second = {
    ...line, id: 'LINE-2', purchaseInvoiceId: 'INV-2',
    itcPaise: { cgst: 100, sgst: 100, igst: 0, cess: 0 },
  };
  const secondEvidence = { ...evidence, purchaseInvoiceId: 'INV-2', purchaseLineId: 'LINE-2' };
  const result = planInventoryWriteoffItc({
    companyId: 'co-1', claimStatus: 'claimed',
    evidence: { 'LINE-1': evidence, 'LINE-2': secondEvidence },
    sourceLines: [line, second],
    lots: [lot, { ...lot, id: 'lot-2', sourceLineId: 'LINE-2' }],
  });
  assert.equal(result.status, 'ready');
  assert.equal(result.reversals.length, 2);
});
