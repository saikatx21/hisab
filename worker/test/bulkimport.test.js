/**
 * Bulk CSV import — pure parsing + row planning, no DB, no posting.
 *
 * parseCsv handles the real cases that break naive split(','): quoted fields
 * containing commas, quoted newlines, escaped quotes ("") and CRLF. The plan
 * builders map header-keyed rows to validated party/stock inputs and collect
 * per-row errors instead of failing the whole file — a bulk import must tell
 * the user WHICH row is wrong.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseCsv, planPartyImport, planStockImport, planItemImport } from '../src/bulkimport.js';
import { workbookToCsv } from '../src/spreadsheet-import.js';
import * as XLSX from 'xlsx';

// --- parseCsv ---------------------------------------------------------------

test('parses a simple CSV into header-keyed rows', () => {
  const rows = parseCsv('code,name\nACME,ACME Corp\nSUP,Supplier');
  assert.equal(rows.length, 2);
  assert.deepEqual({ ...rows[0] }, { code: 'ACME', name: 'ACME Corp' });
  assert.equal(rows[1].name, 'Supplier');
});

test('handles quoted fields with commas, quotes and newlines', () => {
  const csv = 'code,name\n"A1","Foo, Bar ""Inc"""\n"A2","Line1\nLine2"';
  const rows = parseCsv(csv);
  assert.equal(rows[0].name, 'Foo, Bar "Inc"');
  assert.equal(rows[1].name, 'Line1\nLine2');
});

test('tolerates CRLF line endings and trailing blank lines', () => {
  const rows = parseCsv('code,name\r\nX,Y\r\n\r\n');
  assert.equal(rows.length, 1);
  assert.equal(rows[0].code, 'X');
});

test('an empty or header-only file yields no rows', () => {
  assert.equal(parseCsv('').length, 0);
  assert.equal(parseCsv('code,name\n').length, 0);
});

test('a row with the wrong column count is still parsed by header position', () => {
  const rows = parseCsv('a,b,c\n1,2');
  assert.equal(rows[0].a, '1');
  assert.equal(rows[0].b, '2');
  assert.equal(rows[0].c, '');
});

test('reads first-sheet rows from XLS and XLSX workbooks as CSV without consuming demo rows', () => {
  const sheet = XLSX.utils.aoa_to_sheet([['id', 'name'], ['item-1', 'Only selected upload data']]);
  for (const bookType of ['xls', 'xlsx']) {
    const bytes = XLSX.write({ SheetNames: ['Items'], Sheets: { Items: sheet } }, { type: 'array', bookType });
    assert.equal(workbookToCsv(bytes), 'id,name\nitem-1,Only selected upload data');
  }
});

test('rejects empty and oversized workbook uploads', () => {
  assert.throws(() => workbookToCsv(new Uint8Array()), /valid Excel workbook/);
  assert.throws(() => workbookToCsv(new Uint8Array(5 * 1024 * 1024 + 1)), /5 MB/);
});

// --- planPartyImport --------------------------------------------------------

test('plans valid party rows and reports invalid ones by line', () => {
  const rows = parseCsv([
    'code,name,party_type,opening_balance_paise,opening_balance_dir,opening_balance_as_on',
    'C1,Alice,customer,,,',
    'C2,Bob,customer,100000,dr,2026-04-01',
    ',NoCode,customer,,,',
    'C4,Carol,vendor,,,',
  ].join('\n'));
  const plan = planPartyImport(rows);
  assert.equal(plan.valid.length, 2);
  assert.equal(plan.valid[0].code, 'C1');
  assert.equal(plan.valid[1].opening_balance_paise, 100000);
  assert.equal(plan.errors.length, 2);
  // line numbers are 1-based data rows (header is not counted)
  assert.equal(plan.errors[0].line, 3);
  assert.match(plan.errors[0].error, /code/);
  assert.equal(plan.errors[1].line, 4);
  assert.match(plan.errors[1].error, /party_type/);
});

test('party import coerces numeric opening balance from CSV strings', () => {
  const rows = parseCsv('code,name,party_type,opening_balance_paise,opening_balance_dir,opening_balance_as_on\nC1,Alice,customer,5000,cr,2026-04-01');
  const plan = planPartyImport(rows);
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].opening_balance_paise, 5000);
  assert.equal(plan.valid[0].opening_balance_dir, 'cr');
});

// --- planStockImport --------------------------------------------------------

test('plans valid stock rows and reports invalid ones', () => {
  const rows = parseCsv([
    'product_id,qty,cost_paise',
    'espresso,10,5000',
    'espresso,0,100',       // bad qty
    ',5,100',               // missing product
    'muffin,3,xyz',         // bad cost
  ].join('\n'));
  const plan = planStockImport(rows);
  assert.equal(plan.valid.length, 1);
  assert.deepEqual({ ...plan.valid[0] }, { product_id: 'espresso', qty: 10, cost_paise: 5000 });
  assert.equal(plan.errors.length, 3);
  assert.equal(plan.errors[0].line, 2);
});

test('stock import rejects non-integer qty/cost', () => {
  const rows = parseCsv('product_id,qty,cost_paise\nx,1.5,100\ny,2,10.5');
  const plan = planStockImport(rows);
  assert.equal(plan.valid.length, 0);
  assert.equal(plan.errors.length, 2);
});

// --- planItemImport ----------------------------------------------------------

test('item import plan coerces integer cells and preserves row numbers', () => {
  const rows = parseCsv([
    'id,name,kind,price_paise,gst_rate_bps,unit,tax_code,billing_basis',
    'soap,Hand Soap,good,12500,500,PCS,3401,',
    'consult,Consulting,service,250000,1800,NA,998314,fixed',
    'bad,Bad Price,good,10.5,500,PCS,3401,',
  ].join('\n'));
  const plan = planItemImport(rows);
  assert.equal(plan.valid.length, 2);
  assert.equal(plan.valid[0].item.price, 12500);
  assert.equal(plan.valid[1].billing_basis, 'fixed');
  assert.equal(plan.errors.length, 1);
  assert.equal(plan.errors[0].line, 3);
  assert.match(plan.errors[0].error, /price/);
});
