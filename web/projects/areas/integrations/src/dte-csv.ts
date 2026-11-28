import type { DteRowRequest } from '@bba/api';
import { type CsvDelimiter, type DecimalSeparator, decimalToCents, detectDelimiter, parseCsv, requestBytes } from '@bba/ui';

/**
 * UC-INT-002: SAT's file of received DTEs read in the browser ("How the file travels", `UseCase-INT.md`). The header row and the
 * columns are found by name, never by position, through [DTE_HEADER_ALIASES]; each row is converted (the date to ISO, the amounts
 * to integer cents from their decimal text, the state and the type to codes) and checked as the API checks it (UC-INT-002 E2), so a
 * row the API would refuse is marked here and left out instead of refusing the whole file. Pure functions, no float.
 */

/** The fields of a DTE the file gives, named like the API's (`DteRowRequest`). */
export type DteField =
  | 'issuerNit'
  | 'issuerName'
  | 'dteType'
  | 'series'
  | 'number'
  | 'authorization'
  | 'issueDate'
  | 'satStatus'
  | 'currency'
  | 'total'
  | 'vat'
  | 'idp';

/**
 * The header names SAT's "DTE recibidos" export may use for each field, compared without accents, case or surrounding spaces and
 * matched whole (never "contains": "NIT" and "Total" are names of their own). The one place the reader names columns: SAT's real
 * export has not been seen yet (UseCase-INT.md, backlog), and confirming it changes only this table.
 */
export const DTE_HEADER_ALIASES: Readonly<Record<DteField, readonly string[]>> = {
  issuerNit: ['NIT emisor', 'NIT del emisor', 'NIT proveedor', 'NIT'],
  issuerName: ['Nombre emisor', 'Nombre del emisor', 'Razón social', 'Proveedor'],
  dteType: ['Tipo de DTE', 'Tipo DTE', 'Tipo de documento', 'Tipo'],
  series: ['Serie', 'Serie DTE', 'Serie del DTE'],
  number: ['Número DTE', 'Número del DTE', 'Número de documento', 'Número', 'No. DTE'],
  authorization: ['Número de autorización', 'Autorización', 'UUID'],
  issueDate: ['Fecha emisión', 'Fecha de emisión', 'Fecha'],
  satStatus: ['Estado', 'Vigencia', 'Estado del DTE'],
  currency: ['Moneda'],
  total: ['Total', 'Monto', 'Gran total', 'Total DTE'],
  vat: ['IVA', 'Monto IVA'],
  idp: ['IDP', 'Petróleo', 'Impuesto petróleo']
};

/** The fields a file must name; the others are optional (the currency is then `GTQ`, the IVA and the IDP unknown). */
export const REQUIRED_FIELDS: readonly DteField[] = [
  'issuerNit',
  'issuerName',
  'dteType',
  'series',
  'number',
  'issueDate',
  'satStatus',
  'total'
];
const FIELDS = Object.keys(DTE_HEADER_ALIASES) as DteField[];

/**
 * The DTE types by their Spanish name (BR-INT-004, the FEL document types), compared as [normalName] compares them; a SAT code is
 * taken as it comes. The three the analysis records (FACT, FCAM, FPEQ), the two notes, and the other types SAT lists as received
 * DTEs, which the analysis shows as `TYPE_NOT_SUPPORTED` (the names to confirm against SAT's real export, the open backlog item).
 */
const TYPE_NAMES: Readonly<Record<string, string>> = {
  factura: 'FACT',
  'factura cambiaria': 'FCAM',
  'factura pequeno contribuyente': 'FPEQ',
  'nota de credito': 'NCRE',
  'nota de debito': 'NDEB',
  'factura especial': 'FESP',
  'recibo por donacion': 'RDON',
  recibo: 'RECI',
  'nota de abono': 'NABN'
};
/** Every code [TYPE_NAMES] gives: a name outside the table never falls back onto one of them. */
const KNOWN_TYPES: ReadonlySet<string> = new Set(Object.values(TYPE_NAMES));

/** The limits of UC-INT-002 E2 and E5. */
export const MAX_ROWS = 2000;
export const MAX_REQUEST_BYTES = 960_000;
/** The rows among which the header is looked for (the prototype's 30). */
export const HEADER_SEARCH_ROWS = 30;
export const NAME_LENGTH = 200;
export const FILE_NAME_LENGTH = 200;
const NIT_LENGTH = 20;
const DTE_PART = /^[A-Za-z0-9-]{1,20}$/;
const TYPE_FORMAT = /^[A-Z]{2,10}$/;
const CURRENCY_FORMAT = /^[A-Z]{3}$/;
const NIT_FORM = /^[1-9][0-9]{0,11}[0-9K]$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const FIRST_DTE_DATE = '2026-01-01';
export const MAX_TOTAL = 1_000_000_000_000;

/** A header name as it is compared: no accents, lower case, single spaces, trimmed. */
export function normalName(text: string): string {
  return text.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/\s+/g, ' ').trim();
}

const ALIASES: ReadonlyMap<string, DteField> = new Map(
  FIELDS.flatMap((field) => DTE_HEADER_ALIASES[field].map((alias) => [normalName(alias), field] as const))
);

/** The field a header names, or null. */
export function fieldOfHeader(name: string): DteField | null {
  return ALIASES.get(normalName(name)) ?? null;
}

export type HeaderProblem =
  | { readonly kind: 'NOT_FOUND' }
  | { readonly kind: 'DUPLICATE'; readonly field: DteField; readonly names: readonly string[]; readonly found: readonly string[] }
  | { readonly kind: 'MISSING'; readonly fields: readonly DteField[]; readonly found: readonly string[] };

export interface Header {
  /** The header row's index in the file's rows (0-based). */
  readonly index: number;
  /** Each field's column (0-based) and the name the file gave it. */
  readonly columns: ReadonlyMap<DteField, { readonly column: number; readonly name: string }>;
}

/**
 * The header row: the first of the first 30 rows that names an `issuerNit` alias and a `total` alias. A field named by two columns,
 * or a required field no column names, is a problem that stops the preview with the names found.
 */
export function findHeader(rows: readonly (readonly string[])[]): Header | HeaderProblem {
  const index = rows.slice(0, HEADER_SEARCH_ROWS).findIndex((row) => {
    const fields = new Set(row.map(fieldOfHeader));
    return fields.has('issuerNit') && fields.has('total');
  });
  if (index < 0) return { kind: 'NOT_FOUND' };
  const columns = new Map<DteField, { column: number; name: string }>();
  const found: string[] = [];
  const named = new Map<DteField, string[]>();
  rows[index].forEach((cell, column) => {
    const field = fieldOfHeader(cell);
    if (!field) return;
    const name = cell.trim();
    found.push(name);
    named.set(field, [...(named.get(field) ?? []), name]);
    if (!columns.has(field)) columns.set(field, { column, name });
  });
  for (const [field, names] of named) if (names.length > 1) return { kind: 'DUPLICATE', field, names, found };
  const missing = REQUIRED_FIELDS.filter((field) => !columns.has(field));
  if (missing.length > 0) return { kind: 'MISSING', fields: missing, found };
  return { index, columns };
}

/**
 * The file's rows split by the separator that finds the header: the one the first lines suggest, else `;`, `,` or a tab, whichever
 * finds it (a title row above the header, as SAT's exports have, makes the first lines' guess unreliable). With none, the guess.
 */
export function splitDteFile(text: string): string[][] {
  const guess = detectDelimiter(text);
  for (const delimiter of [guess, ';', ',', '\t'] as CsvDelimiter[]) {
    const rows = parseCsv(text, delimiter);
    const found = findHeader(rows);
    if (!isHeaderProblem(found) || found.kind !== 'NOT_FOUND') return rows;
  }
  return parseCsv(text, guess);
}

export function isHeaderProblem(value: Header | HeaderProblem): value is HeaderProblem {
  return 'kind' in value;
}

/** What is wrong with a row; such a row is shown marked and is not sent. */
export type RowIssue =
  | 'NIT'
  | 'NAME'
  | 'TYPE'
  | 'SERIES'
  | 'NUMBER'
  | 'AUTHORIZATION'
  | 'DATE'
  | 'DATE_BEFORE'
  | 'DATE_AFTER'
  | 'STATUS'
  | 'CURRENCY'
  | 'TOTAL'
  | 'VAT'
  | 'IDP'
  | 'TAXES_ABOVE_TOTAL';

export const ROW_ISSUES: readonly RowIssue[] = [
  'NIT',
  'NAME',
  'TYPE',
  'SERIES',
  'NUMBER',
  'AUTHORIZATION',
  'DATE',
  'DATE_BEFORE',
  'DATE_AFTER',
  'STATUS',
  'CURRENCY',
  'TOTAL',
  'VAT',
  'IDP',
  'TAXES_ABOVE_TOTAL'
];

export interface PreviewRow {
  /** The row of the file, from 1, as a spreadsheet numbers it. */
  readonly row: number;
  readonly issuerNit: string;
  readonly issuerName: string;
  readonly dteType: string;
  readonly series: string;
  readonly number: string;
  readonly authorization: string | null;
  readonly issueDate: string | null;
  readonly satStatus: 'VIGENTE' | 'ANULADO' | null;
  readonly currency: string;
  readonly total: number | null;
  readonly vat: number | null;
  readonly idp: number | null;
  readonly issues: readonly RowIssue[];
}

/** BR-SUP-007 as the API applies it: digits and K, upper case, no leading zero, 2 to 13 characters; null when it is not a NIT. */
export function normaliseNit(text: string): string | null {
  const characters = text.toUpperCase().replace(/[^0-9K]/g, '');
  const letters = [...text].filter((char) => /[\p{L}\p{N}]/u.test(char)).length;
  if (characters.length !== letters) return null;
  const nit = characters.replace(/^0+/, '');
  return NIT_FORM.test(nit) ? nit : null;
}

/**
 * The issuer's name as the API takes it: control characters (C0 but the tab, DEL and C1, which the API refuses, UC-INT-002 E2)
 * turned into spaces, spaces collapsed, trimmed.
 */
export function cleanName(text: string): string {
  return text
    .replace(/[\u0000-\u0008\u000a-\u001f\u007f-\u009f]/g, ' ')
    .replace(/ {2,}/g, ' ')
    .trim();
}

/** The file's name as the API takes it (a single line, UC-INT-002 E2): every control character a space, at most 200, trimmed. */
export function cleanFileName(text: string): string {
  return (
    text
      .replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ')
      .slice(0, FILE_NAME_LENGTH)
      .trim() || 'archivo.csv'
  );
}

/**
 * The DTE type's code (the API's form, `^[A-Z]{2,10}$`): a Spanish name by [TYPE_NAMES]; a SAT code as it comes, upper-cased
 * (`fact`, `RDON`); any other name as its letters without accents, upper-cased and cut at 10 ("Factura de exportación" →
 * `FACTURADEE`), so the row is stored and the analysis shows it as a type it does not record (`TYPE_NOT_SUPPORTED`) instead of the
 * reader leaving it out. That fallback never lands on a known code: a name that would becomes its text upper-cased, which the reader
 * marks as an invalid type. A text with fewer than two letters is kept as it is, and marked.
 */
export function dteTypeOf(text: string): string {
  const name = normalName(text);
  const named = TYPE_NAMES[name];
  if (named) return named;
  const code = name.toUpperCase();
  if (TYPE_FORMAT.test(code)) return code;
  const letters = code.replace(/[^A-Z]/g, '').slice(0, 10);
  return letters.length >= 2 && !KNOWN_TYPES.has(letters) ? letters : code.replace(/\s+/g, ' ');
}

/** "Vigente" and "Anulado"/"Anulada" (any case, accents aside); anything else is null. */
export function satStatusOf(text: string): 'VIGENTE' | 'ANULADO' | null {
  const value = normalName(text);
  if (value === 'vigente') return 'VIGENTE';
  if (value === 'anulado' || value === 'anulada') return 'ANULADO';
  return null;
}

/** An ISO date from `DD/MM/YYYY`, `YYYY-MM-DD` or a timestamp (its date part kept), or null when it is not a real date. */
export function dteDateOf(text: string): string | null {
  const value = text.trim().split(/[\sT]/)[0] ?? '';
  let match = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(value);
  let year: number;
  let month: number;
  let day: number;
  if (match) {
    [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  } else {
    match = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(value);
    if (!match) return null;
    [day, month, year] = [Number(match[1]), Number(match[2]), Number(match[3])];
  }
  if (month < 1 || month > 12 || day < 1) return null;
  if (day > new Date(Date.UTC(year, month, 0)).getUTCDate()) return null;
  return `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

/** A tax amount of an optional column: null when the column or the cell is empty, undefined when it is not an amount. */
function optionalAmount(text: string | null, separator: DecimalSeparator): number | null | undefined {
  if (text === null) return null;
  return decimalToCents(text, separator);
}

/**
 * The data rows after [header], each converted and checked against [today] (UC-INT-002 E2): what the API would refuse is an issue
 * of the row. A row the API takes is one whose issues are empty.
 */
export function readRows(rows: readonly (readonly string[])[], header: Header, separator: DecimalSeparator, today: string): PreviewRow[] {
  const cell = (row: readonly string[], field: DteField): string | null => {
    const column = header.columns.get(field);
    return column ? (row[column.column] ?? '').trim() : null;
  };
  return rows.slice(header.index + 1).map((row, offset): PreviewRow => {
    const issues: RowIssue[] = [];
    const nitText = cell(row, 'issuerNit') ?? '';
    const nit = nitText.length <= NIT_LENGTH ? normaliseNit(nitText) : null;
    if (!nit) issues.push('NIT');
    const name = cleanName(cell(row, 'issuerName') ?? '');
    if (name === '' || name.length > NAME_LENGTH) issues.push('NAME');
    const type = dteTypeOf(cell(row, 'dteType') ?? '');
    if (!TYPE_FORMAT.test(type)) issues.push('TYPE');
    const series = cell(row, 'series') ?? '';
    if (!DTE_PART.test(series)) issues.push('SERIES');
    const number = cell(row, 'number') ?? '';
    if (!DTE_PART.test(number)) issues.push('NUMBER');
    const authorization = cell(row, 'authorization') || null;
    if (authorization !== null && !UUID.test(authorization)) issues.push('AUTHORIZATION');
    const date = dteDateOf(cell(row, 'issueDate') ?? '');
    if (!date) issues.push('DATE');
    else if (date < FIRST_DTE_DATE) issues.push('DATE_BEFORE');
    else if (date > today) issues.push('DATE_AFTER');
    const status = satStatusOf(cell(row, 'satStatus') ?? '');
    if (!status) issues.push('STATUS');
    const currency = (cell(row, 'currency') || 'GTQ').toUpperCase();
    if (!CURRENCY_FORMAT.test(currency)) issues.push('CURRENCY');
    const total = decimalToCents(cell(row, 'total') ?? '', separator);
    const totalOk = typeof total === 'number' && total >= 1 && total <= MAX_TOTAL;
    if (!totalOk) issues.push('TOTAL');
    const vat = optionalAmount(cell(row, 'vat'), separator);
    const idp = optionalAmount(cell(row, 'idp'), separator);
    const ceiling = totalOk ? total : MAX_TOTAL;
    if (vat === undefined || (vat !== null && (vat < 0 || vat > ceiling))) issues.push('VAT');
    if (idp === undefined || (idp !== null && (idp < 0 || idp > ceiling))) issues.push('IDP');
    if (totalOk && typeof vat === 'number' && typeof idp === 'number' && vat >= 0 && idp >= 0 && vat + idp > total)
      issues.push('TAXES_ABOVE_TOTAL');
    return {
      row: header.index + offset + 2,
      issuerNit: nit ?? nitText,
      issuerName: name,
      dteType: type,
      series,
      number,
      authorization,
      issueDate: date,
      satStatus: status,
      currency,
      total: totalOk ? total : null,
      vat: typeof vat === 'number' ? vat : null,
      idp: typeof idp === 'number' ? idp : null,
      issues
    };
  });
}

/** The rows that go to the API: the ones with nothing wrong, in the file's order. */
export function sendable(rows: readonly PreviewRow[]): PreviewRow[] {
  return rows.filter((row) => row.issues.length === 0);
}

/** UC-INT-002 step 2: a row as the API takes it; the authorisation, the IVA and the IDP left out when the file has none. */
export function rowRequest(row: PreviewRow): DteRowRequest {
  return {
    issuerNit: row.issuerNit,
    issuerName: row.issuerName,
    dteType: row.dteType,
    series: row.series,
    number: row.number,
    ...(row.authorization ? { authorization: row.authorization.toLowerCase() } : {}),
    issueDate: row.issueDate!,
    satStatus: row.satStatus!,
    currency: row.currency,
    total: row.total!,
    ...(row.vat !== null ? { vat: row.vat } : {}),
    ...(row.idp !== null ? { idp: row.idp } : {})
  };
}

/** The count and the total of rows. */
export function totalsOf(rows: readonly Pick<PreviewRow, 'total'>[]): { count: number; total: number } {
  return { count: rows.length, total: rows.reduce((sum, row) => sum + (row.total ?? 0), 0) };
}

/** Whether the request would pass the web's limit (E5): the rows as JSON, in UTF-8 bytes, with a margin for the rest of the body. */
export function tooLarge(rows: readonly DteRowRequest[]): boolean {
  return requestBytes(rows) > MAX_REQUEST_BYTES;
}
