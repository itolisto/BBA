import type { ProductImportRowRequest } from '@bba/api';
import { detectDelimiter, parseCsv } from '@bba/ui';

/** A chunk holds 1 to 499 rows (BR-INV-033); the file is sent as several chunks, one after the other. */
export const MAX_ROWS = 499;

/** The unit a row with none gets (the file leaves some blank; UC-INV-004's default). */
export const DEFAULT_UNIT = 'unidad';

/** The load statuses that block a row: it is shown and never sent (BR-INV-033, V231 `blocked177`). */
export const BLOCKED_STATUSES: readonly string[] = ['REVISAR ANTES DE CARGAR', 'NO ACTIVAR'];

/** The columns the file must have, by header name (folded: lower case, no accents, `_` for spaces). */
export const REQUIRED_COLUMNS = ['codigo', 'nombre', 'clase', 'familia_codigo', 'familia', 'subfamilia_codigo', 'subfamilia'] as const;

/** The columns read when present. Any other column (a price, a cost, a stock, an account) is never read. */
export const OPTIONAL_COLUMNS = ['codigo_barras', 'unidad', 'tipo', 'estado_carga', 'nota_revision'] as const;

export type ImportColumn = (typeof REQUIRED_COLUMNS)[number] | (typeof OPTIONAL_COLUMNS)[number];

/** "Descargar plantilla": the header and an example row (synthetic). */
export const CSV_TEMPLATE =
  'codigo,codigo_barras,nombre,unidad,tipo,estado_carga,nota_revision,clase,familia_codigo,familia,subfamilia_codigo,subfamilia\r\n' +
  'AB0001,7400000000017,Agua pura 600 ml,unidad,PRODUCTO,APTO PROPUESTO,,AB,BEB,Bebidas,AGU,Aguas\r\n';

const CODE_FORMAT = /^[A-Z0-9][A-Z0-9._-]{0,29}$/;
const BARCODE_FORMAT = /^[0-9A-Za-z-]{1,50}$/;
const NODE_FORMAT = /^[A-Z0-9]{1,6}$/;
// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/;

/** Why a row is not sent: blocked by its load status or its kind, or a cell the API would refuse. */
export type RowBlock = 'STATUS' | 'NO_KIND' | 'NOT_A_GOOD';

export interface CellIssue {
  readonly column: ImportColumn;
  readonly code: 'REQUIRED' | 'INVALID_FORMAT' | 'TOO_LONG' | 'REPEATED';
  readonly params?: Readonly<Record<string, unknown>>;
}

/** One row of the file as read: its line, its load status, why it is blocked, its cell problems, and what it would send. */
export interface ImportFileRow {
  readonly line: number;
  readonly code: string;
  readonly name: string;
  readonly status: string;
  readonly block: RowBlock | null;
  readonly issues: readonly CellIssue[];
  readonly request: ProductImportRowRequest | null;
}

export type ImportFile =
  | { readonly kind: 'empty' }
  | { readonly kind: 'missing'; readonly columns: readonly ImportColumn[] }
  | { readonly kind: 'rows'; readonly rows: readonly ImportFileRow[] };

/** A header cell as a column name: lower case, no accents, spaces and dashes as `_`, a joining "de" dropped (`Código de barras`). */
export function fold(text: string): string {
  return text
    .trim()
    .toLowerCase()
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/[\s-]+/g, '_')
    .replace(/_de_/g, '_');
}

/**
 * The item master read in the browser (UC-INV-035 step 1): its columns found by their header names; a row whose load status is
 * blocked, whose kind is blank or not `PRODUCTO` (when the file has the column) is kept apart and never sent; every other row is
 * checked as the API would check it (UC-INV-036 step 3), a code or barcode repeated in the file named on its later row. A blank
 * unit becomes `unidad`. Nothing is uploaded, and no column outside the two lists above is read.
 */
export function readImportCsv(text: string): ImportFile {
  // The separator from the header line alone: a sheet saved as CSV often ends in rows of empty cells, which the detector cannot score.
  const firstLine = text.split(/\r\n|\n|\r/).find((line) => line.trim() !== '') ?? '';
  const cells = parseCsv(text, detectDelimiter(firstLine));
  if (cells.every((line) => line.every((value) => value.trim() === ''))) return { kind: 'empty' };
  const header = cells[0].map(fold);
  const index = new Map<ImportColumn, number>();
  for (const column of [...REQUIRED_COLUMNS, ...OPTIONAL_COLUMNS]) {
    const at = header.indexOf(column);
    if (at >= 0) index.set(column, at);
  }
  const missing = REQUIRED_COLUMNS.filter((column) => !index.has(column));
  if (missing.length > 0) return { kind: 'missing', columns: missing };
  const codes = new Map<string, number>();
  const barcodes = new Map<string, number>();
  const rows: ImportFileRow[] = [];
  cells.slice(1).forEach((line, i) => {
    const cell = (column: ImportColumn) => (index.has(column) ? (line[index.get(column)!] ?? '').trim() : '');
    if (line.every((value) => value.trim() === '')) return;
    rows.push(readRow(i + 2, cell, index.has('tipo'), codes, barcodes));
  });
  return rows.length === 0 ? { kind: 'empty' } : { kind: 'rows', rows };
}

function readRow(
  line: number,
  cell: (column: ImportColumn) => string,
  hasKind: boolean,
  codes: Map<string, number>,
  barcodes: Map<string, number>
): ImportFileRow {
  const status = cell('estado_carga').toUpperCase();
  const kind = cell('tipo').toUpperCase();
  const code = cell('codigo').toUpperCase();
  const name = cell('nombre');
  let block: RowBlock | null = null;
  if (BLOCKED_STATUSES.includes(status)) block = 'STATUS';
  else if (hasKind && kind === '') block = 'NO_KIND';
  else if (hasKind && kind !== 'PRODUCTO') block = 'NOT_A_GOOD';
  if (block) return { line, code, name, status, block, issues: [], request: null };

  const issues: CellIssue[] = [];
  const text = (column: ImportColumn, max: number, format?: RegExp, required = true): string | null => {
    const value = column === 'codigo' ? code : cell(column);
    if (value === '') {
      if (required) issues.push({ column, code: 'REQUIRED' });
      return null;
    }
    if (CONTROL.test(value) || (format && !format.test(value))) issues.push({ column, code: 'INVALID_FORMAT' });
    else if (value.length > max) issues.push({ column, code: 'TOO_LONG', params: { max } });
    else return value;
    return null;
  };
  const request = {
    code: text('codigo', 30, CODE_FORMAT),
    barcode: text('codigo_barras', 50, BARCODE_FORMAT, false),
    name: text('nombre', 200),
    unit: text('unidad', 20, undefined, false) ?? (cell('unidad') === '' ? DEFAULT_UNIT : null),
    reviewNote: text('nota_revision', 500, undefined, false),
    classCode: text('clase', 6, NODE_FORMAT),
    familyCode: text('familia_codigo', 6, NODE_FORMAT),
    familyName: text('familia', 100),
    subfamilyCode: text('subfamilia_codigo', 6, NODE_FORMAT),
    subfamilyName: text('subfamilia', 100)
  };
  if (request.code !== null) {
    const first = codes.get(request.code);
    if (first !== undefined) issues.push({ column: 'codigo', code: 'REPEATED', params: { line: first } });
    else codes.set(request.code, line);
  }
  if (request.barcode !== null) {
    const first = barcodes.get(request.barcode);
    if (first !== undefined) issues.push({ column: 'codigo_barras', code: 'REPEATED', params: { line: first } });
    else barcodes.set(request.barcode, line);
  }
  const complete = issues.length === 0;
  return {
    line,
    code,
    name,
    status,
    block: null,
    issues,
    request: complete
      ? {
          code: request.code!,
          barcode: request.barcode,
          name: request.name!,
          unit: request.unit!,
          reviewNote: request.reviewNote,
          classCode: request.classCode!,
          familyCode: request.familyCode!,
          familyName: request.familyName!,
          subfamilyCode: request.subfamilyCode!,
          subfamilyName: request.subfamilyName!
        }
      : null
  };
}

/** The rows the import sends: those not blocked and with no problem, in file order. */
export function sendable(rows: readonly ImportFileRow[]): ImportFileRow[] {
  return rows.filter((row) => row.request !== null);
}

/** How many rows of each load status the file has, blank last, most first. */
export function statusCounts(rows: readonly ImportFileRow[]): { status: string; count: number }[] {
  const counts = new Map<string, number>();
  for (const row of rows) counts.set(row.status, (counts.get(row.status) ?? 0) + 1);
  return [...counts.entries()]
    .map(([status, count]) => ({ status, count }))
    .sort((a, b) => (a.status === '' ? 1 : b.status === '' ? -1 : b.count - a.count || a.status.localeCompare(b.status)));
}

/** [items] in groups of at most [size], in order. */
export function chunks<T>(items: readonly T[], size: number = MAX_ROWS): T[][] {
  const groups: T[][] = [];
  for (let start = 0; start < items.length; start += size) groups.push(items.slice(start, start + size));
  return groups;
}

/** The row an API field error names (`rows[2].familyCode` → row 2, `familyCode`), 0-based in the chunk; null for another path. */
export function rowPath(path: string): { readonly row: number; readonly field: string } | null {
  const match = /^rows\[(\d+)\]\.(\w+)$/.exec(path);
  return match ? { row: Number(match[1]), field: match[2] } : null;
}
