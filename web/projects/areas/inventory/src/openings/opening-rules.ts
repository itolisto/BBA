import type { AccountResponse, ProductResponse, StockOpeningLineRequest } from '@bba/api';
import { MAX_QUANTITY, type StatusTone, decimalToCents, detectDelimiter, parseCsv, parseQuantity } from '@bba/ui';

/** The two states of an opening load (BR-INV-021, BR-INV-022). */
export type OpeningStatus = 'CONTABILIZADA' | 'ANULADA';

export const OPENING_STATUSES: readonly OpeningStatus[] = ['CONTABILIZADA', 'ANULADA'];

/** The tone of each state (components.md, "Status tone table"): a posted load is done; a voided one is out of the books. */
export const OPENING_TONE: Record<OpeningStatus, StatusTone> = {
  CONTABILIZADA: 'success',
  ANULADA: 'neutral'
};

/** A load holds 1 to 499 lines (BR-INV-021); a longer file is recorded as several loads, one after the other. */
export const MAX_LINES = 499;

/** A line's value, in cents, at most (UC-INV-021 E2). */
export const MAX_VALUE = 99_999_999_999_999;

/** The void's reason (UC-INV-022 E6): 1 to 500 characters, one line. */
export const REASON_LENGTH = 500;

/** The columns of the CSV, by header name (the list's "The CSV"): the product's code, the quantity in units and the value in Q. */
export const CSV_COLUMNS = ['codigo', 'cantidad', 'valor'] as const;
export type CsvColumn = (typeof CSV_COLUMNS)[number];

/** "Descargar plantilla": the header and an example row. */
export const CSV_TEMPLATE = 'codigo,cantidad,valor\r\nAB-BEB-00001,120,1500.00\r\n';

/** A problem of one cell, said on its row before anything is sent. */
export interface CellIssue {
  readonly column: CsvColumn;
  readonly code: 'REQUIRED' | 'UNKNOWN_CODE' | 'NOT_A_GOOD' | 'INACTIVE' | 'REPEATED' | 'INVALID_FORMAT' | 'OUT_OF_RANGE';
  readonly params?: Readonly<Record<string, unknown>>;
}

/** One row of the file as read: its line in the file, the product its code names, the quantity and value, and its problems. */
export interface CsvRow {
  readonly line: number;
  readonly code: string;
  readonly product: ProductResponse | null;
  readonly quantity: number | null;
  readonly value: number | null;
  readonly issues: readonly CellIssue[];
}

export type CsvFile =
  | { readonly kind: 'empty' }
  | { readonly kind: 'missing'; readonly columns: readonly CsvColumn[] }
  | { readonly kind: 'rows'; readonly rows: readonly CsvRow[] };

/** A header cell as a column name: lower case, no accents, no spaces around. */
function fold(text: string): string {
  return text.trim().toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
}

/**
 * The CSV read in the browser (UC-INV-021 step 1): its columns found by their header names, each row's code looked up among the
 * company's products (every product, so a service or an inactive one is named as such, not as unknown), a repeated code marked on
 * its second row, the quantity in units (up to three decimals) and the value in Q (two decimals, "." for the decimals), each above
 * zero and within its limit. Nothing is uploaded.
 */
export function readOpeningCsv(text: string, products: readonly ProductResponse[]): CsvFile {
  const cells = parseCsv(text, detectDelimiter(text));
  if (cells.length === 0) return { kind: 'empty' };
  const header = cells[0].map(fold);
  const index = new Map<CsvColumn, number>();
  for (const column of CSV_COLUMNS) {
    const at = header.indexOf(column);
    if (at >= 0) index.set(column, at);
  }
  const missing = CSV_COLUMNS.filter((column) => !index.has(column));
  if (missing.length > 0) return { kind: 'missing', columns: missing };
  const byCode = new Map(products.map((product) => [product.code.toUpperCase(), product]));
  const firstLine = new Map<string, number>();
  const rows = cells.slice(1).map((line, i) => {
    const cell = (column: CsvColumn) => (line[index.get(column) ?? -1] ?? '').trim();
    const row = readRow(i + 2, cell, byCode, firstLine);
    if (row.product && !firstLine.has(row.product.id)) firstLine.set(row.product.id, row.line);
    return row;
  });
  return rows.length === 0 ? { kind: 'empty' } : { kind: 'rows', rows };
}

function readRow(
  line: number,
  cell: (column: CsvColumn) => string,
  byCode: ReadonlyMap<string, ProductResponse>,
  firstLine: ReadonlyMap<string, number>
): CsvRow {
  const issues: CellIssue[] = [];
  const code = cell('codigo');
  let product: ProductResponse | null = null;
  if (code === '') issues.push({ column: 'codigo', code: 'REQUIRED' });
  else {
    product = byCode.get(code.toUpperCase()) ?? null;
    if (!product) issues.push({ column: 'codigo', code: 'UNKNOWN_CODE' });
    else if (product.kind !== 'PRODUCTO') issues.push({ column: 'codigo', code: 'NOT_A_GOOD' });
    else if (!product.active) issues.push({ column: 'codigo', code: 'INACTIVE' });
    else if (firstLine.has(product.id)) issues.push({ column: 'codigo', code: 'REPEATED', params: { line: firstLine.get(product.id) } });
  }
  return { line, code, product, quantity: quantityOf(cell('cantidad'), issues), value: valueOf(cell('valor'), issues), issues };
}

function quantityOf(text: string, issues: CellIssue[]): number | null {
  if (text === '') {
    issues.push({ column: 'cantidad', code: 'REQUIRED' });
    return null;
  }
  const quantity = parseQuantity(text);
  if (quantity === null) issues.push({ column: 'cantidad', code: 'INVALID_FORMAT' });
  else if (quantity < 1 || quantity > MAX_QUANTITY) issues.push({ column: 'cantidad', code: 'OUT_OF_RANGE' });
  else return quantity;
  return null;
}

function valueOf(text: string, issues: CellIssue[]): number | null {
  const value = decimalToCents(text, '.');
  if (value === null) issues.push({ column: 'valor', code: 'REQUIRED' });
  else if (value === undefined) issues.push({ column: 'valor', code: 'INVALID_FORMAT' });
  else if (value < 1 || value > MAX_VALUE) issues.push({ column: 'valor', code: 'OUT_OF_RANGE' });
  else return value;
  return null;
}

/** A cut-date filter of the URL: a real `YYYY-MM-DD` day, or null. */
export function dateFilterOf(text: string | undefined): string | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text ?? '');
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? text! : null;
}

/** The lines a load sends: rows of no problem, in file order. */
export function requestLines(rows: readonly CsvRow[]): StockOpeningLineRequest[] {
  return rows
    .filter((row) => row.issues.length === 0 && row.product && row.quantity !== null && row.value !== null)
    .map((row) => ({ productId: row.product!.id, quantity: row.quantity!, value: row.value! }));
}

/** [items] in groups of at most [size], in order: a file of more than 499 rows becomes several loads (the list's "The CSV"). */
export function chunks<T>(items: readonly T[], size: number = MAX_LINES): T[][] {
  const groups: T[][] = [];
  for (let start = 0; start < items.length; start += size) groups.push(items.slice(start, start + size));
  return groups;
}

/** A line's value per unit in cents, round half up (UC-INV-020: display only); null without a quantity. Integer arithmetic. */
export function unitCost(value: number | null, quantity: number | null): number | null {
  if (value === null || quantity === null || quantity <= 0) return null;
  const numerator = BigInt(value) * 1000n;
  const divisor = BigInt(quantity);
  return Number((numerator * 2n + divisor) / (divisor * 2n));
}

/** The sum of the lines' values in cents (null values count as zero). */
export function totalOf(values: readonly (number | null)[]): number {
  return values.reduce<number>((sum, value) => sum + (value ?? 0), 0);
}

/**
 * The counter accounts a load may name (BR-INV-021, provisional on a-59 b): active posting accounts of the equity family. The API
 * also refuses one a system role or a bank account names; those are not known here and come back as a field error.
 */
export function counterAccounts(accounts: readonly AccountResponse[]): AccountResponse[] {
  return accounts.filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE' && account.family === 'EQUITY');
}

/**
 * The line and field an API field error names (`lines[2].value` → line 2, `value`; `branchId` → no line), the line 0-based as the
 * body sent it; a path outside that shape is a field of the load.
 */
export function linePath(path: string): { readonly line: number | null; readonly field: string } {
  const match = /^lines\[(\d+)\](?:\.(\w+))?$/.exec(path);
  return match ? { line: Number(match[1]), field: match[2] ?? '' } : { line: null, field: path };
}
