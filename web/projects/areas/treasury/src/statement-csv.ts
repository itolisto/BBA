import type { ImportLineRequest, StatementFormatResponse } from '@bba/api';
import { decimalToCents } from '@bba/ui';

/**
 * UC-TRE-009: the bank's CSV read in the browser. Pure functions, no float anywhere: an amount is read from its decimal text into
 * integer cents by its digits (ADR-0005), a date by its parts into ISO. The file is never sent; its lines go as JSON. The file's
 * decoding, its separator, its cells and the decimal reading are the generic CSV reader of `@bba/ui` (`csv.ts`), shared with SAT's
 * file of received DTEs (UC-INT-002).
 */

/** The column mapping of UC-TRE-009, saved per bank account (UC-TRE-002 `statementFormat`). Columns count from 1. */
export type StatementFormat = StatementFormatResponse;
export type DateFormat = StatementFormat['dateFormat'];
export type DecimalSeparator = StatementFormat['decimalSeparator'];

export const DATE_FORMATS: readonly DateFormat[] = ['DD/MM/YYYY', 'D/M/YYYY', 'YYYY-MM-DD', 'DD-MM-YYYY', 'MM/DD/YYYY'];
export const DECIMAL_SEPARATORS: readonly DecimalSeparator[] = ['.', ','];
/** The limits of UC-TRE-009 E2. */
export const MAX_LINES = 3000;
/**
 * The largest request the page sends, in UTF-8 bytes, under the API's 1 MB body limit with a margin (fix round of 10a, security
 * review INFO-6): 3 000 lines at the field maximums with accented text do not fit 1 MB (about 1 900 do); a typical export does.
 */
export const MAX_REQUEST_BYTES = 960_000;
export const MAX_COLUMNS = 100;
export const MAX_SKIP_ROWS = 50;
export const DESCRIPTION_LENGTH = 200;
export const LINE_REFERENCE_LENGTH = 40;
export const FILE_NAME_LENGTH = 200;
export const MAX_LINE_AMOUNT = 1_000_000_000_000;
export const MAX_BALANCE = 100_000_000_000_000;

/** An ISO date from a cell in [format] (a time after the date is ignored), or null when it is not a real date. */
export function parseDateText(text: string, format: DateFormat): string | null {
  const value = text.trim().split(/[\sT]/)[0] ?? '';
  let match: RegExpExecArray | null;
  let year: number;
  let month: number;
  let day: number;
  switch (format) {
    case 'YYYY-MM-DD':
      match = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(value);
      if (!match) return null;
      [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
      break;
    case 'DD-MM-YYYY':
      match = /^(\d{1,2})-(\d{1,2})-(\d{4})$/.exec(value);
      if (!match) return null;
      [day, month, year] = [Number(match[1]), Number(match[2]), Number(match[3])];
      break;
    case 'MM/DD/YYYY':
      match = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(value);
      if (!match) return null;
      [month, day, year] = [Number(match[1]), Number(match[2]), Number(match[3])];
      break;
    default:
      // DD/MM/YYYY and D/M/YYYY: the day first, with one or two digits each.
      match = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(value);
      if (!match) return null;
      [day, month, year] = [Number(match[1]), Number(match[2]), Number(match[3])];
  }
  if (month < 1 || month > 12 || day < 1) return null;
  const last = new Date(Date.UTC(year, month, 0)).getUTCDate();
  if (day > last) return null;
  return `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

/** What is wrong with a line of the file; such a line is shown marked and is not imported. */
export type LineIssue = 'DATE' | 'AMOUNT' | 'ZERO' | 'AMOUNT_RANGE' | 'BALANCE' | 'OUTSIDE_MONTH' | 'DESCRIPTION_LONG' | 'REFERENCE_LONG';

export interface PreviewLine {
  /** The row of the file, from 1, as a spreadsheet numbers it. */
  readonly row: number;
  readonly date: string | null;
  readonly description: string;
  readonly reference: string;
  readonly amount: number | null;
  readonly balance: number | null;
  readonly issues: readonly LineIssue[];
}

export interface Preview {
  /** The header's names of the columns (from 1), or `Columna N` when the file has no header row. */
  readonly columns: readonly string[];
  readonly lines: readonly PreviewLine[];
}

/** A cell of [row] by its column (from 1), or '' when the row is shorter or the column is not mapped. */
function cell(row: readonly string[], column: number | null | undefined): string {
  return column ? (row[column - 1] ?? '').trim() : '';
}

/** The bank's text as the API takes it: no control character but a tab (UC-TRE-009 E2), spaces collapsed. */
export function cleanText(text: string): string {
  return text
    .replace(/[\u0000-\u0008\u000a-\u001f\u007f]/g, ' ')
    .replace(/ {2,}/g, ' ')
    .trim();
}

/** The column names a file offers: its header row's, else "Columna N" for as many columns as its widest row. */
export function columnsOf(
  rows: readonly (readonly string[])[],
  skipRows: number,
  headerRow: boolean,
  unnamed: (n: number) => string
): string[] {
  const data = rows.slice(skipRows);
  const width = Math.min(MAX_COLUMNS, Math.max(0, ...data.map((row) => row.length)));
  const header = headerRow ? (data[0] ?? []) : [];
  return Array.from({ length: width }, (_, i) => {
    const name = cleanText(header[i] ?? '');
    return name === '' ? unnamed(i + 1) : name;
  });
}

/**
 * Reads the file's rows through [format] for the month [year]/[month] (UC-TRE-009 step 1): each line's date, texts, signed amount
 * in cents (credit less debit, or the signed column, negated when the bank writes debits positive) and running balance, with what
 * is wrong with it. A line dated outside the month is kept and marked (an export that overlaps the month).
 */
export function applyFormat(
  rows: readonly (readonly string[])[],
  format: StatementFormat,
  year: number,
  month: number,
  unnamed: (n: number) => string
): Preview {
  const skip = format.skipRows ?? 0;
  const header = format.headerRow ?? false;
  const columns = columnsOf(rows, skip, header, unnamed);
  const prefix = `${year}-${String(month).padStart(2, '0')}-`;
  const first = skip + (header ? 1 : 0);
  const lines = rows.slice(first).map((row, index): PreviewLine => {
    const issues: LineIssue[] = [];
    const date = parseDateText(cell(row, format.dateColumn), format.dateFormat);
    if (!date) issues.push('DATE');
    else if (!date.startsWith(prefix)) issues.push('OUTSIDE_MONTH');
    let amount: number | null = null;
    if (format.amountColumn) {
      const value = decimalToCents(cell(row, format.amountColumn), format.decimalSeparator);
      if (value === undefined || value === null) issues.push(value === null ? 'ZERO' : 'AMOUNT');
      else amount = format.debitPositive ? -value : value;
    } else {
      const debit = decimalToCents(cell(row, format.debitColumn), format.decimalSeparator);
      const credit = decimalToCents(cell(row, format.creditColumn), format.decimalSeparator);
      if (debit === undefined || credit === undefined) issues.push('AMOUNT');
      // A debit is money out whatever sign the bank gave it; a credit, money in.
      else amount = Math.abs(credit ?? 0) - Math.abs(debit ?? 0);
    }
    if (amount === 0) {
      issues.push('ZERO');
      amount = null;
    } else if (amount !== null && Math.abs(amount) > MAX_LINE_AMOUNT) {
      issues.push('AMOUNT_RANGE');
    }
    let balance: number | null = null;
    if (format.balanceColumn) {
      const value = decimalToCents(cell(row, format.balanceColumn), format.decimalSeparator);
      if (value === undefined || (value !== null && Math.abs(value) > MAX_BALANCE)) issues.push('BALANCE');
      else balance = value;
    }
    const description = cleanText(cell(row, format.descriptionColumn));
    const reference = cleanText(cell(row, format.referenceColumn));
    if (description.length > DESCRIPTION_LENGTH) issues.push('DESCRIPTION_LONG');
    if (reference.length > LINE_REFERENCE_LENGTH) issues.push('REFERENCE_LONG');
    return { row: first + index + 1, date, description, reference, amount, balance, issues: [...new Set(issues)] };
  });
  return { columns, lines };
}

/** The lines that go to the API: the ones with nothing wrong, in the file's order. */
export function importable(lines: readonly PreviewLine[]): PreviewLine[] {
  return lines.filter((line) => line.issues.length === 0);
}

/** UC-TRE-009 step 2: a line as the API takes it, the optional texts and balance left out when empty. */
export function lineRequest(line: Pick<PreviewLine, 'date' | 'description' | 'reference' | 'amount' | 'balance'>): ImportLineRequest {
  return {
    date: line.date!,
    amount: line.amount!,
    ...(line.description ? { description: line.description } : {}),
    ...(line.reference ? { reference: line.reference } : {}),
    ...(line.balance !== null && line.balance !== undefined ? { balance: line.balance } : {})
  };
}

/** The count and the total of lines, and how many carry a running balance. */
export function totalsOf(lines: readonly Pick<PreviewLine, 'amount'>[]): { count: number; total: number } {
  return { count: lines.length, total: lines.reduce((sum, line) => sum + (line.amount ?? 0), 0) };
}

/** The mapping as the API takes it: only the members that are set (a signed amount's debit and credit are refused, E2). */
export function formatRequest(format: StatementFormat): StatementFormat {
  const out: Record<string, unknown> = {
    dateColumn: format.dateColumn,
    dateFormat: format.dateFormat,
    decimalSeparator: format.decimalSeparator
  };
  for (const key of ['descriptionColumn', 'referenceColumn', 'balanceColumn'] as const) if (format[key]) out[key] = format[key];
  if (format.amountColumn) {
    out['amountColumn'] = format.amountColumn;
    out['debitPositive'] = !!format.debitPositive;
  } else {
    out['debitColumn'] = format.debitColumn;
    out['creditColumn'] = format.creditColumn;
  }
  out['skipRows'] = format.skipRows ?? 0;
  out['headerRow'] = !!format.headerRow;
  return out as unknown as StatementFormat;
}

/** Whether a mapping names what a line needs: the date, and either the signed amount or both debit and credit columns. */
export function formatComplete(format: Partial<StatementFormat>): format is StatementFormat {
  return (
    !!format.dateColumn &&
    !!format.dateFormat &&
    !!format.decimalSeparator &&
    (!!format.amountColumn || (!!format.debitColumn && !!format.creditColumn))
  );
}

const NAME_HINTS: readonly [keyof StatementFormat, RegExp][] = [
  ['dateColumn', /^fecha|^date/],
  ['descriptionColumn', /descrip|concepto|detalle|transacci|movimiento/],
  ['referenceColumn', /refer|documento|^doc|^no\.?$|numero|cheque|boleta/],
  ['debitColumn', /d[eé]bito|cargo|retiro|egreso|^debe/],
  ['creditColumn', /cr[eé]dito|abono|dep[oó]sito|ingreso|^haber/],
  ['balanceColumn', /saldo|balance/],
  ['amountColumn', /^monto|^importe|^valor|^amount/]
];

/**
 * A first mapping from the header's names (Fecha, Descripción, Referencia, Débito, Crédito, Saldo, Monto), for a bank account with
 * no saved one: each column picked by the first name that fits it, accents and case aside.
 */
export function guessFormat(columns: readonly string[]): Partial<StatementFormat> {
  const guess: Record<string, number> = {};
  const normal = columns.map((name) => name.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().trim());
  for (const [key, pattern] of NAME_HINTS) {
    const index = normal.findIndex((name, i) => pattern.test(name) && !Object.values(guess).includes(i + 1));
    if (index >= 0) guess[key] = index + 1;
  }
  if (guess['debitColumn'] && guess['creditColumn']) delete guess['amountColumn'];
  else {
    delete guess['debitColumn'];
    delete guess['creditColumn'];
  }
  return guess as Partial<StatementFormat>;
}
