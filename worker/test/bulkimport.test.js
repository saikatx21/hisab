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
import { parseCsv, planPartyImport, planStockImport, planItemImport, planStockReconciliation } from '../src/bulkimport.js';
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
  assert.equal(plan.valid.length, 3);
  assert.equal(plan.valid[0].code, 'C1');
  assert.equal(plan.valid[1].opening_balance_paise, 100000);
  assert.equal(plan.valid[2].name, 'NoCode');
  assert.match(plan.valid[2].code, /^P-[0-9a-f-]{36}$/i);
  assert.equal(plan.errors.length, 1);
  // line numbers are 1-based data rows (header is not counted)
  assert.equal(plan.errors[0].line, 4);
  assert.match(plan.errors[0].error, /party_type/);
});

test('party import requires only a name and defaults missing type to customer', () => {
  const rows = parseCsv([
    'Name,Party Type,Phone,Email',
    'Walk-in,,,',
    'Regular Customer,customer,9876543210,customer@example.test',
    'Supplier,supplier,,',
    ',supplier,,',
  ].join('\n'));
  const plan = planPartyImport(rows);
  assert.equal(plan.valid.length, 3);
  assert.equal(plan.errors.length, 1);
  assert.match(plan.errors[0].error, /name is required/);
  assert.equal(plan.valid[0].name, 'Walk-in');
  assert.match(plan.valid[0].code, /^P-[0-9a-f-]{36}$/i);
  assert.equal(plan.valid[0].party_type, 'customer');
  assert.equal(plan.valid[0].phone, null);
  assert.equal(plan.valid[0].email, null);
  assert.equal(plan.valid[1].party_type, 'customer');
  assert.equal(plan.valid[2].party_type, 'supplier');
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
  assert.deepEqual({ ...plan.valid[0] }, { product_id: 'espresso', qty: 10, qty_milli: 10000, cost_paise: 5000 });
  assert.equal(plan.errors.length, 3);
  assert.equal(plan.errors[0].line, 2);
});

test('stock import accepts three-decimal qty but rejects fractional paise', () => {
  const rows = parseCsv('product_id,qty,cost_paise\nx,1.5,100\ny,2,10.5');
  const plan = planStockImport(rows);
  assert.equal(plan.valid.length, 1);
  assert.equal(plan.valid[0].qty_milli, 1500);
  assert.equal(plan.errors.length, 1);
});

// --- planItemImport ----------------------------------------------------------

test('item import plan coerces integer cells and preserves row numbers', () => {
  const rows = parseCsv([
    'id,name,kind,price_paise,purchase_price_paise,gst_rate_bps,unit,tax_code,billing_basis,opening_stock_qty',
    'soap,Hand Soap,good,12500,7000,500,PCS,3401,,0',
    'consult,Consulting,service,250000,100000,1800,NA,998314,fixed,0',
    'bad,Bad Price,good,10.5,100,500,PCS,3401,,0',
  ].join('\n'));
  const plan = planItemImport(rows);
  assert.equal(plan.valid.length, 2);
  assert.equal(plan.valid[0].item.price, 12500);
  assert.equal(plan.valid[1].billing_basis, 'fixed');
  assert.equal(plan.errors.length, 1);
  assert.equal(plan.errors[0].line, 3);
  assert.match(plan.errors[0].error, /price/);
});

test('item import allows missing tax metadata but requires name, prices and quantity', () => {
  const optional = planItemImport(parseCsv([
    'Item Name,Sale Price,Purchase Price,Item Stock Qty',
    'Notebook,12.50,8.00,0',
  ].join('\n')));
  assert.equal(optional.errors.length, 0);
  assert.equal(optional.valid.length, 1);
  assert.equal(optional.valid[0].item.tax_code, '');
  assert.equal(optional.valid[0].item.gst_rate_bps, 0);
  assert.equal(optional.valid[0].item.unit, 'PCS');
  assert.equal(optional.valid[0].purchase_price_paise, 800);

  const required = planItemImport(parseCsv([
    'Item Name,Sale Price,Purchase Price,Item Stock Qty',
    ',12.50,8.00,0',
    'No sale price,,8.00,0',
    'No purchase price,12.50,,0',
  ].join('\n')));
  assert.equal(required.valid.length, 0);
  assert.equal(required.errors.length, 3);
  assert.match(required.errors[0].error, /name is required/);
  assert.match(required.errors[1].error, /price/);
  assert.match(required.errors[2].error, /purchase price is required/);

  const noQuantity = planItemImport(parseCsv([
    'Item Name,Sale Price,Purchase Price,Item Stock Qty',
    'No quantity,12.50,8.00,',
  ].join('\n')));
  assert.match(noQuantity.errors[0].error, /stock qty is required/i);

  const malformed = planItemImport(parseCsv([
    'Item Name,Sale Price,Purchase Price,HSN,Item Stock Qty',
    'Bad code,12.50,8.00,12345,0',
  ].join('\n')));
  assert.equal(malformed.valid.length, 0);
  assert.match(malformed.errors[0].error, /tax_code/);
});

test('item import maps the sample workbook headings, parses rupees exactly, and keeps optional fields optional', () => {
  const rows = parseCsv([
    'Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive',
    '007,Blue Book,4901,12.50,8.00,percentage,5,3,2,Front,5%,Yes',
  ].join('\n'));
  const plan = planItemImport(rows);
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid.length, 1);
  assert.match(plan.valid[0].item.id, /^item-[0-9a-f-]{36}$/);
  assert.equal(plan.valid[0].item.name, 'Blue Book');
  assert.equal(plan.valid[0].item.price, 1250);
  assert.equal(plan.valid[0].item.tax_code, '4901');
  assert.equal(plan.valid[0].item.gst_rate_bps, 500);
  assert.equal(plan.valid[0].item.price_mode, 'inclusive');
  assert.equal(plan.valid[0].purchase_price_paise, 800);
  assert.equal(plan.valid[0].opening_stock_qty, 3);
  assert.equal(plan.valid[0].opening_stock_cost_paise, 2400);
  assert.equal(plan.valid[0].minimum_stock_qty, 2);
  assert.equal(plan.valid[0].item_location, 'Front');
});

test('item import ignores spreadsheet IDs and always issues a Hisab-owned ID', () => {
  const supplied = planItemImport(parseCsv([
    'Product ID,Item Code,Item Name,Sale Price,Purchase Price,Item Stock Qty',
    'hisab-007,007,Blue Book,12.50,8.00,0',
  ].join('\n')));
  const issued = planItemImport(parseCsv([
    'Product ID,Item Code,Item Name,Sale Price,Purchase Price,Item Stock Qty',
    ',008,Green Book,15.00,9.00,0',
  ].join('\n')));
  assert.match(supplied.valid[0].item.id, /^item-[0-9a-f-]{36}$/);
  assert.match(issued.valid[0].item.id, /^item-[0-9a-f-]{36}$/);
  assert.notEqual(supplied.valid[0].item.id, 'hisab-007');
  assert.notEqual(issued.valid[0].item.id, '008');
  assert.notEqual(supplied.valid[0].item.id, issued.valid[0].item.id);
});

test('item import supports the unified seven-column sheet and uses a unique Hisab ID and total stock value', () => {
  const plan = planItemImport(parseCsv([
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',New Stock Item,125.00,80.00,3,210.00,Stationery',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.match(plan.valid[0].item.id, /^item-[0-9a-f-]{36}$/);
  assert.equal(plan.valid[0].item.name, 'New Stock Item');
  assert.equal(plan.valid[0].item.price, 12500);
  assert.equal(plan.valid[0].purchase_price_paise, 8000);
  assert.equal(plan.valid[0].opening_stock_qty, 3);
  assert.equal(plan.valid[0].opening_stock_cost_paise, 21000);
  assert.equal(plan.valid[0].stock_value_paise, 21000);
  assert.equal(plan.valid[0].item.category, 'Stationery');
  assert.equal(plan.valid[0].stock_qty_supplied, true);
});

test('item import resolves common workbook name header variants', () => {
  const plan = planItemImport(parseCsv([
    '\uFEFFUnique ID,PRODUCT NAME,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',Tea Box,125.00,80.00,0,0,Groceries',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].item.name, 'Tea Box');
});

test('item import ignores nonzero sheet stock value when stock quantity is zero', () => {
  const plan = planItemImport(parseCsv([
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    'untrusted-id,Tea Box,125.00,80.00,0,210.00,Groceries',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid.length, 1);
  assert.equal(plan.valid[0].opening_stock_qty, 0);
  assert.equal(plan.valid[0].opening_stock_cost_paise, 0);
  assert.equal(plan.valid[0].stock_value_paise, 21000);
  assert.match(plan.warnings[0].warning, /ignored because Item Stock Qty is 0/);
});

test('item import skips a title row before its column headings', () => {
  const plan = planItemImport(parseCsv([
    'Hisab Stock Upload,,,,,,',
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',Tea Box,125.00,80.00,0,0,Groceries',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid.length, 1);
  assert.equal(plan.valid[0].item.name, 'Tea Box');
});

test('stock reconciliation maps the item demo layout and derives added-stock cost from its purchase price', () => {
  const rows = parseCsv([
    'Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive',
    'a101,Item 1,H001,5,4,Discount Amount,1,20,5,Store 1,IGST@0%,N',
  ].join('\n'));
  const plan = planStockReconciliation(rows);
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].product_id, 'a101');
  assert.equal(plan.valid[0].actual_qty, 20);
  assert.equal(plan.valid[0].unit_cost_paise, 400);
});

test('stock reconciliation accepts the sample item layout and optional Hisab Product ID', () => {
  const plan = planStockReconciliation(parseCsv([
    'Product ID,Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive',
    ',ITEM-22,Notebook,4820,20,12,,,7,,,,',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].product_id, 'item-22');
  assert.equal(plan.valid[0].product_code, 'ITEM-22');
  assert.equal(plan.valid[0].actual_qty, 7);
  assert.equal(plan.valid[0].unit_cost_paise, 1200);

  const withId = planStockReconciliation(parseCsv([
    'Product ID,Item Code,Item Name,Opening Stock Quantity,Purchase Price',
    'hisab-book-1,BOOK-1,Book,7,12.00',
  ].join('\n')));
  assert.equal(withId.errors.length, 0);
  assert.equal(withId.valid[0].product_id, 'hisab-book-1');
});

test('stock reconciliation allows matching an existing item by name when Product ID and Item Code are blank', () => {
  const plan = planStockReconciliation(parseCsv([
    'Product ID,Item Code,Item Name,Opening Stock Quantity,Purchase Price',
    ',,Uncoded Product,7,12.00',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].product_id, '');
  assert.equal(plan.valid[0].name, 'Uncoded Product');
  assert.equal(plan.valid[0].actual_qty, 7);
});

test('party import maps template fields and an opening balance uses explicit import settings', () => {
  const rows = parseCsv([
    'Name*,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address',
    'North Store,9876543210,party@example.test,"1 Main Road",1250.50,25/04/2026,"2 Delivery Road"',
  ].join('\n'));
  const plan = planPartyImport(rows, { partyType: 'customer', openingBalanceDir: 'dr' });
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid.length, 1);
  const party = plan.valid[0];
  assert.match(party.code, /^P[A-F0-9-]+$/i);
  assert.equal(party.name, 'North Store');
  assert.equal(party.party_type, 'customer');
  assert.equal(party.phone, '9876543210');
  assert.equal(party.email, 'party@example.test');
  assert.equal(party.billing_address, '1 Main Road');
  assert.equal(party.shipping_address, '2 Delivery Road');
  assert.equal(party.opening_balance_paise, 125050);
  assert.equal(party.opening_balance_dir, 'dr');
  assert.equal(party.opening_balance_as_on, '2026-04-25');
});

test('party import resolves common name header variants and punctuation', () => {
  const plan = planPartyImport(parseCsv([
    'Party Name,DR / CR,Contact No.',
    'North Store,DR,9876543210',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].name, 'North Store');
  assert.equal(plan.valid[0].party_type, 'customer');
  assert.equal(plan.valid[0].phone, '9876543210');
});

test('party import skips a title row before its column headings', () => {
  const plan = planPartyImport(parseCsv([
    'Party List,,,,',
    'Party Name,DR / CR,Contact No.,Opening Balance,Opening Date',
    'North Store,DR,9876543210,0,',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid.length, 1);
  assert.equal(plan.valid[0].name, 'North Store');
});

test('template party optional fields may be blank without inventing an opening balance', () => {
  const rows = parseCsv('Name*,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address\nWalk-in,,,,,,');
  const plan = planPartyImport(rows, { partyType: 'customer', openingBalanceDir: 'dr' });
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.valid[0].name, 'Walk-in');
  assert.equal(plan.valid[0].opening_balance_paise, 0);
  assert.equal(plan.valid[0].opening_balance_dir, 'none');
  assert.equal(plan.valid[0].opening_balance_as_on, null);
});

test('party import maps DR and CR sheet values to debtor and creditor opening balances', () => {
  const plan = planPartyImport(parseCsv([
    'Name*,Dr/Cr,Contact No.,Opening Balance,Opening Date (dd/MM/yyyy)',
    'Customer A,DR,,125.50,25/04/2026',
    'Supplier B,CR,,75.25,25/04/2026',
    'Customer C,DR,,,,',
  ].join('\n')));
  assert.equal(plan.errors.length, 0);
  assert.deepEqual(plan.valid.map(row => [row.party_type, row.opening_balance_dir, row.opening_balance_paise]), [
    ['customer', 'dr', 12550],
    ['supplier', 'cr', 7525],
    ['customer', 'none', 0],
  ]);
});

test('party import reports invalid or conflicting Dr/Cr classification', () => {
  const plan = planPartyImport(parseCsv([
    'Name*,Dr/Cr,Party Type',
    'Unknown Side,DEBIT,',
    'Conflict,CR,customer',
  ].join('\n')));
  assert.equal(plan.valid.length, 0);
  assert.equal(plan.errors.length, 2);
});
