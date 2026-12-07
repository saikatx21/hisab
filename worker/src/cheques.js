import { encryptField } from './crypto.js';

export function validateChequeDetails(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  const instrumentNumber = typeof value.instrument_number === 'string' ? value.instrument_number.trim() : '';
  if (!/^\d{1,20}$/.test(instrumentNumber)) return null;
  const instrumentDate = typeof value.instrument_date === 'string' ? value.instrument_date.trim() : '';
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(instrumentDate);
  if (!match) return null;
  const year = Number(match[1]); const month = Number(match[2]); const day = Number(match[3]);
  const date = new Date(Date.UTC(year, month - 1, day));
  if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day) return null;
  const bankName = typeof value.bank_name === 'string' ? value.bank_name.trim() : '';
  if (bankName.length > 100 || /[\u0000-\u001f\u007f]/.test(bankName)) return null;
  return { instrumentNumber, instrumentLast4: instrumentNumber.slice(-4), instrumentDate, bankName };
}

export async function chequeInstrumentInsert(db, env, {
  companyId, direction, sourceType, sourceRef, partyId = null, amountPaise,
  cheque, actorId = null, id = crypto.randomUUID(), latestPurchaseRef = false,
}) {
  if (direction !== 'received' && direction !== 'issued') throw new TypeError('invalid cheque direction');
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) throw new TypeError('invalid cheque amount');
  if (!cheque) throw new TypeError('cheque details are required');
  const encryptedNumber = await encryptField(cheque.instrumentNumber, env, {
    companyId: String(companyId), table: 'cheque_instruments',
    field: 'instrument_number_enc', recordId: String(id),
  });
  // The purchase route uses a company-scoped scalar subquery so its instrument references the row inserted earlier in the same D1 batch.
  const sourceRefExpression = latestPurchaseRef ? '(SELECT CAST(MAX(id) AS TEXT) FROM purchases WHERE company_id = ?)' : '?';
  const sql = [
    'INSERT INTO cheque_instruments',
    '(id, company_id, direction, source_type, source_ref, party_id, amount_paise,',
    ' instrument_number_enc, instrument_last4, bank_name, instrument_date, actor_id)',
    'VALUES (?, ?, ?, ?, ' + sourceRefExpression + ', ?, ?, ?, ?, ?, ?, ?)',
  ].join(' ');
  const refParams = latestPurchaseRef ? [companyId] : [sourceRef];
  return {
    id,
    statement: db.prepare(sql).bind(
      id, companyId, direction, sourceType, ...refParams, partyId, amountPaise,
      encryptedNumber, cheque.instrumentLast4, cheque.bankName, cheque.instrumentDate, actorId,
    ),
  };
}
