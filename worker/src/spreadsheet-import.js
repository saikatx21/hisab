import * as XLSX from 'xlsx';

const MAX_UPLOAD_BYTES = 5 * 1024 * 1024;

/** Convert the first worksheet from an XLS/XLSX upload to the existing CSV path. */
export function workbookToCsv(bytes) {
  if (bytes instanceof ArrayBuffer) bytes = new Uint8Array(bytes);
  if (!(bytes instanceof Uint8Array) || bytes.length === 0) {
    throw new TypeError('not a valid Excel workbook');
  }
  if (bytes.length > MAX_UPLOAD_BYTES) {
    throw new RangeError('Excel workbook must be 5 MB or smaller');
  }
  let workbook;
  try {
    workbook = XLSX.read(bytes, { type: 'array', cellDates: false, dense: true });
  } catch {
    throw new TypeError('not a valid Excel workbook');
  }
  const firstSheet = workbook.SheetNames?.[0];
  const sheet = firstSheet && workbook.Sheets[firstSheet];
  if (!sheet || !sheet['!ref']) throw new TypeError('Excel workbook has no populated first worksheet');
  return XLSX.utils.sheet_to_csv(sheet, { blankrows: false });
}

export { MAX_UPLOAD_BYTES };
