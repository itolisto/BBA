import type { FixedAssetClassResponse, OpeningLoadRow } from '@bba/api';
import { decimalToCents, parseCsv, detectDelimiter, parseDisplayDate } from '@bba/ui';

/**
 * Pure rules of the fixed-asset screens (UC-AST-001..010): a rate and a month in words, the URL's values, and the opening load's
 * file (UC-AST-006) read by its header names into the rows the API takes, each with the errors the preview marks before anything
 * is sent. No floating point: amounts are integer cents and rates basis points (ADR-0005).
 */

/** The largest cost the API accepts (UC-AST-006 E2), in cents. */
export const MAX_COST = 100_000_000_000_000;
/** At most this many assets in one load (UC-AST-006). */
export const MAX_LOAD_ROWS = 200;
/** The text limits of UC-AST-005 and UC-AST-006 (E2). */
export const LIMITS = { description: 200, serial: 60, custodian: 100, previousCode: 40, reference: 100, code: 20, reason: 500 } as const;

/** A rate in basis points as a percent with two decimals: 3333 → "33.33 %". */
export function rateText(bp: number): string {
  return `${Math.trunc(bp / 100)}.${String(Math.abs(bp % 100)).padStart(2, '0')} %`;
}

/** A month `YYYY-MM` as `MM/YYYY`; empty for none. */
export function monthText(month: string | null | undefined): string {
  if (!month) return '';
  const [year, number] = month.split('-');
  return `${number}/${year}`;
}

/** `MM/YYYY` (or `M/YYYY`) typed by a person as `YYYY-MM`, or null when it is not a month. */
export function parseMonthText(text: string): string | null {
  const match = /^(\d{1,2})\/(\d{4})$/.exec(text.trim());
  if (!match) return null;
  const month = Number(match[1]);
  if (month < 1 || month > 12) return null;
  return `${match[2]}-${String(month).padStart(2, '0')}`;
}

/** A percent typed by a person ("33.33", "20", "33,33 %") as basis points, null for an empty text, undefined for one that is not a rate. */
export function parsePercent(text: string): number | null | undefined {
  const value = text.trim().replace(/\s*%$/, '').replace(',', '.');
  if (value === '') return null;
  const match = /^(\d{1,3})(?:\.(\d{1,2})0*)?$/.exec(value);
  if (!match) return undefined;
  return Number(match[1]) * 100 + Number((match[2] ?? '').padEnd(2, '0'));
}

/** A rate in basis points as the text a form shows: 3333 → "33.33". */
export function percentText(bp: number): string {
  return `${Math.trunc(bp / 100)}.${String(bp % 100).padStart(2, '0')}`;
}

/** A UUID from the URL, or null. */
export function uuidOrNull(value: string | null | undefined): string | null {
  return value && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value) ? value : null;
}

/** A positive page number from the URL. */
export function pageOf(value: string | null | undefined): number {
  const page = Number(value);
  return Number.isInteger(page) && page > 0 ? page : 1;
}

/** An ISO date from the URL that is real and not after [today], else [today] (the book's cut, UC-AST-010). */
export function cutDate(value: string | null | undefined, today: string): string {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return today;
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  const real = date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
  return real && value <= today ? value : today;
}

/** An asset's status tone (components.md's tone table): `ACTIVO` success, `PENDIENTE` warning ("Por completar"), else neutral. */
export function assetTone(status: string): 'success' | 'warning' | 'neutral' {
  return status === 'ACTIVO' ? 'success' : status === 'PENDIENTE' ? 'warning' : 'neutral';
}

/** The month after a date's month as `YYYY-MM`: a pending asset's start month by default (UC-AST-004 step 1). */
export function monthAfter(isoDate: string): string {
  const [year, month] = isoDate.split('-').map(Number);
  return month === 12 ? `${year + 1}-01` : `${year}-${String(month + 1).padStart(2, '0')}`;
}

/** A run's or a waiting month's `year` and `month` as `MM/YYYY`. */
export function yearMonthText(year: number, month: number): string {
  return `${String(month).padStart(2, '0')}/${year}`;
}

/** The fields of UC-AST-005 a live depreciation freezes (BR-AST-006; E12 refuses them while one exists). */
export const FROZEN_FIELDS = [
  'classId',
  'rate',
  'businessLineId',
  'acquisitionDate',
  'startMonth',
  'cost',
  'openingAccumulated',
  'depreciatedThrough'
] as const;

/** The fields an invoice asset keeps from its invoice line (UC-AST-005 E11: refused with `NOT_ALLOWED_VALUE`). */
export const INVOICE_FIELDS = [
  'previousCode',
  'reference',
  'classId',
  'rate',
  'acquisitionDate',
  'cost',
  'openingAccumulated',
  'depreciatedThrough'
] as const;

/** Why a posted run's "Anular" is off (UC-AST-009), in the server's order: the generator, a written-off or sold asset, a later month. */
export type RunVoidState = 'hidden' | 'author' | 'disposed' | 'later' | 'allowed';

/**
 * Whether a depreciation run may be voided by this user (UC-AST-009): `CONTABILIZADA`, `depreciation.void`, and what the list says
 * (UC-AST-008: `voidable`, `blockingMonth`, `disposedAsset`), so the screen never offers a button the server refuses. The generator
 * (BR-APR-007) is told by the run's own `createdBy`; each reason shows beside the disabled button.
 */
export function runVoidState(
  run: {
    readonly status: string;
    readonly createdBy: string;
    readonly voidable?: boolean;
    readonly blockingMonth?: { readonly year: number; readonly month: number } | null;
    readonly disposedAsset?: string | null;
  },
  canVoid: boolean,
  me: string | null
): RunVoidState {
  if (run.status !== 'CONTABILIZADA' || !canVoid) return 'hidden';
  if (me !== null && run.createdBy === me) return 'author';
  if (run.disposedAsset) return 'disposed';
  if (run.blockingMonth) return 'later';
  return 'allowed';
}

/**
 * Whether an asset's "Anular" is offered to this user (UC-AST-005 A2): an `ACTIVO` opening asset with no depreciation, for a holder
 * of `fixed_asset.update`; shown disabled with the reason to whoever loaded it (E13, BR-APR-007: the user's decision 2026-12-08).
 * An invoice asset is voided only with its invoice (E11), a depreciated one only after its runs (E12).
 */
export function assetVoidState(
  asset: {
    readonly status: string;
    readonly origin: string;
    readonly createdBy?: string | null;
    readonly depreciation: readonly unknown[];
  },
  canUpdate: boolean,
  me: string | null
): 'hidden' | 'author' | 'allowed' {
  if (!canUpdate || asset.status !== 'ACTIVO' || asset.origin !== 'CARGA_INICIAL' || asset.depreciation.length > 0) return 'hidden';
  return me !== null && asset.createdBy === me ? 'author' : 'allowed';
}

// ---------------------------------------------------------------------------------------------------------------------------------
// The opening load's file (UC-AST-006)

/** The file's columns, by the header names of UC-AST-006, and the field of the request each fills. */
export const LOAD_COLUMNS = [
  'clase',
  'descripcion',
  'serie',
  'custodio',
  'codigo_anterior',
  'referencia',
  'fecha_adquisicion',
  'costo',
  'depreciacion_acumulada',
  'depreciado_hasta',
  'mes_inicio',
  'tasa',
  'sucursal',
  'centro_costo',
  'linea_negocio'
] as const;
export type LoadColumn = (typeof LOAD_COLUMNS)[number];

const REQUIRED_COLUMNS: readonly LoadColumn[] = [
  'clase',
  'descripcion',
  'fecha_adquisicion',
  'costo',
  'mes_inicio',
  'sucursal',
  'centro_costo'
];

/** The request field each column fills, to put the API's errors (`rows[3].cost`) back on the preview's column. */
export const FIELD_COLUMN: Readonly<Record<keyof OpeningLoadRow, LoadColumn>> = {
  classCode: 'clase',
  description: 'descripcion',
  serial: 'serie',
  custodian: 'custodio',
  previousCode: 'codigo_anterior',
  reference: 'referencia',
  acquisitionDate: 'fecha_adquisicion',
  cost: 'costo',
  openingAccumulated: 'depreciacion_acumulada',
  depreciatedThrough: 'depreciado_hasta',
  startMonth: 'mes_inicio',
  rateBp: 'tasa',
  branchCode: 'sucursal',
  costCenterCode: 'centro_costo',
  businessLineCode: 'linea_negocio'
};

/** A problem of one cell: the column and a code the area translates (`assets.load.issue.<code>`). */
export interface CellIssue {
  readonly column: LoadColumn;
  readonly code:
    | 'REQUIRED'
    | 'INVALID_FORMAT'
    | 'TOO_LONG'
    | 'OUT_OF_RANGE'
    | 'NOT_ALLOWED_VALUE'
    | 'UNKNOWN_CLASS'
    | 'INACTIVE_CLASS'
    | 'ABOVE_CLASS_RATE'
    | 'API';
  /** For `API`: the API's field code, translated by core. */
  readonly apiCode?: string;
  readonly params?: Readonly<Record<string, unknown>>;
}

/** One row of the preview: its line in the file, what it shows, the request it would send, and its problems. */
export interface LoadRow {
  readonly line: number;
  readonly classCode: string;
  readonly className: string | null;
  readonly description: string;
  readonly acquisitionDate: string | null;
  readonly cost: number | null;
  readonly accumulated: number | null;
  readonly startMonth: string | null;
  readonly depreciatedThrough: string | null;
  readonly rateBp: number | null;
  readonly location: string;
  readonly request: OpeningLoadRow;
  readonly issues: readonly CellIssue[];
}

export type LoadFile =
  | { readonly kind: 'empty' }
  | { readonly kind: 'missing'; readonly columns: readonly LoadColumn[] }
  | { readonly kind: 'rows'; readonly rows: readonly LoadRow[] };

/** A header name as the file writes it, folded: "Fecha adquisición" and "fecha_adquisicion" are one column. */
function fold(name: string): string {
  return name
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .trim()
    .toLowerCase()
    .replace(/[\s-]+/g, '_');
}

function monthOf(iso: string): string {
  return iso.slice(0, 7);
}

/**
 * The file's rows by its header names (UC-AST-006 step 2): every column of the header found, each row turned into the request with
 * the problems the preview marks (the same checks as the API's E2, and the class against the company's classes, UC-AST-001).
 * Amounts are quetzales with a point for the decimals; dates `DD/MM/YYYY`; months `MM/YYYY`; the rate a percent.
 */
export function readLoadFile(text: string, classes: readonly FixedAssetClassResponse[], today: string): LoadFile {
  const cells = parseCsv(text, detectDelimiter(text));
  if (cells.length === 0) return { kind: 'empty' };
  const header = cells[0].map(fold);
  const index = new Map<LoadColumn, number>();
  for (const column of LOAD_COLUMNS) {
    const at = header.indexOf(column);
    if (at >= 0) index.set(column, at);
  }
  const missing = REQUIRED_COLUMNS.filter((column) => !index.has(column));
  if (missing.length > 0) return { kind: 'missing', columns: missing };
  const byCode = new Map(classes.map((type) => [type.code.toUpperCase(), type]));
  const rows = cells.slice(1).map((line, i) => readRow(i + 2, (column) => (line[index.get(column) ?? -1] ?? '').trim(), byCode, today));
  return rows.length === 0 ? { kind: 'empty' } : { kind: 'rows', rows };
}

function readRow(
  line: number,
  cell: (column: LoadColumn) => string,
  classes: ReadonlyMap<string, FixedAssetClassResponse>,
  today: string
): LoadRow {
  const issues: CellIssue[] = [];
  const issue = (column: LoadColumn, code: CellIssue['code'], params?: Record<string, unknown>) => issues.push({ column, code, params });
  const text = (column: LoadColumn, limit: number, required = false): string => {
    const value = cell(column);
    if (required && value === '') issue(column, 'REQUIRED');
    else if (value.length > limit) issue(column, 'TOO_LONG', { max: limit });
    else if (/[\u0000-\u001f\u007f]/.test(value)) issue(column, 'INVALID_FORMAT');
    return value;
  };

  const classCode = text('clase', LIMITS.code, true).toUpperCase();
  const type = classCode === '' ? undefined : classes.get(classCode);
  if (classCode !== '' && !type) issue('clase', 'UNKNOWN_CLASS');
  else if (type && !type.active) issue('clase', 'INACTIVE_CLASS');
  const description = text('descripcion', LIMITS.description, true);
  const serial = text('serie', LIMITS.serial);
  const custodian = text('custodio', LIMITS.custodian);
  const previousCode = text('codigo_anterior', LIMITS.previousCode);
  const reference = text('referencia', LIMITS.reference);
  const branchCode = text('sucursal', LIMITS.code, true);
  const costCenterCode = text('centro_costo', LIMITS.code, true);
  const businessLineCode = text('linea_negocio', LIMITS.code);

  let acquisitionDate: string | null = null;
  const dateText = cell('fecha_adquisicion');
  if (dateText === '') issue('fecha_adquisicion', 'REQUIRED');
  else {
    acquisitionDate = parseDisplayDate(dateText);
    if (!acquisitionDate) issue('fecha_adquisicion', 'INVALID_FORMAT');
    else if (acquisitionDate > today) issue('fecha_adquisicion', 'OUT_OF_RANGE');
  }

  const amount = (column: LoadColumn, required: boolean): number | null => {
    const value = decimalToCents(cell(column), '.');
    if (value === null) {
      if (required) issue(column, 'REQUIRED');
      return null;
    }
    if (value === undefined) {
      issue(column, 'INVALID_FORMAT');
      return null;
    }
    return value;
  };
  const cost = amount('costo', true);
  if (cost !== null && (cost <= 0 || cost > MAX_COST)) issue('costo', 'OUT_OF_RANGE');
  // An empty accumulated depreciation is 0: an asset with no depreciation yet (A1).
  const accumulated = amount('depreciacion_acumulada', false) ?? (cell('depreciacion_acumulada') === '' ? 0 : null);
  if (accumulated !== null && accumulated < 0) issue('depreciacion_acumulada', 'OUT_OF_RANGE');
  else if (accumulated !== null && cost !== null && accumulated > cost) issue('depreciacion_acumulada', 'OUT_OF_RANGE');

  const month = (column: LoadColumn): string | null | undefined => {
    const value = cell(column);
    if (value === '') return null;
    const parsed = parseMonthText(value);
    if (!parsed) issue(column, 'INVALID_FORMAT');
    return parsed ?? undefined;
  };
  const startMonth = month('mes_inicio');
  if (startMonth === null) issue('mes_inicio', 'REQUIRED');
  else if (startMonth && acquisitionDate && startMonth < monthOf(acquisitionDate)) issue('mes_inicio', 'OUT_OF_RANGE');
  const depreciatedThrough = month('depreciado_hasta');
  if (accumulated !== null && accumulated > 0 && depreciatedThrough === null) issue('depreciado_hasta', 'REQUIRED');
  else if (accumulated === 0 && depreciatedThrough) issue('depreciado_hasta', 'NOT_ALLOWED_VALUE');
  else if (depreciatedThrough && startMonth && depreciatedThrough < startMonth) issue('depreciado_hasta', 'OUT_OF_RANGE');

  const rate = parsePercent(cell('tasa'));
  if (rate === undefined) issue('tasa', 'INVALID_FORMAT');
  else if (rate !== null && (rate <= 0 || rate > 10_000)) issue('tasa', 'OUT_OF_RANGE');
  else if (rate !== null && type && rate > type.rateBp) issue('tasa', 'ABOVE_CLASS_RATE', { max: rateText(type.rateBp) });

  const request: OpeningLoadRow = {
    classCode,
    description,
    serial: serial || null,
    custodian: custodian || null,
    previousCode: previousCode || null,
    reference: reference || null,
    acquisitionDate: acquisitionDate ?? '',
    cost: cost ?? 0,
    openingAccumulated: accumulated ?? 0,
    depreciatedThrough: depreciatedThrough || null,
    startMonth: startMonth || '',
    rateBp: rate ?? null,
    branchCode,
    costCenterCode,
    businessLineCode: businessLineCode || null
  };
  return {
    line,
    classCode,
    className: type?.name ?? null,
    description,
    acquisitionDate,
    cost,
    accumulated,
    startMonth: startMonth || null,
    depreciatedThrough: depreciatedThrough || null,
    rateBp: rate ?? type?.rateBp ?? null,
    location: [branchCode, costCenterCode, businessLineCode].filter((code) => code !== '').join(' · '),
    request,
    issues
  };
}

/** The count and the totals of the rows (UC-AST-006 step 2): cost, accumulated depreciation and book value. */
export function loadTotals(rows: readonly LoadRow[]): { count: number; cost: number; accumulated: number; bookValue: number } {
  const cost = rows.reduce((sum, row) => sum + (row.cost ?? 0), 0);
  const accumulated = rows.reduce((sum, row) => sum + (row.accumulated ?? 0), 0);
  return { count: rows.length, cost, accumulated, bookValue: cost - accumulated };
}

/**
 * The API's refusal put back on the preview (E2, E3, E4): each field error `rows[n].field` becomes an issue of the row at index n
 * on its column. Errors on another path are answered as [rest].
 */
export function withApiIssues(
  rows: readonly LoadRow[],
  errors: readonly { field: string; code: string; params: Readonly<Record<string, unknown>> }[]
): { rows: LoadRow[]; rest: typeof errors } {
  const added = new Map<number, CellIssue[]>();
  const rest: (typeof errors)[number][] = [];
  for (const error of errors) {
    const match = /^rows\[(\d+)\]\.(\w+)$/.exec(error.field);
    const column = match ? FIELD_COLUMN[match[2] as keyof OpeningLoadRow] : undefined;
    const at = match ? Number(match[1]) : -1;
    if (!column || at >= rows.length) {
      rest.push(error);
      continue;
    }
    added.set(at, [...(added.get(at) ?? []), { column, code: 'API', apiCode: error.code, params: error.params }]);
  }
  return { rows: rows.map((row, i) => (added.has(i) ? { ...row, issues: [...row.issues, ...added.get(i)!] } : row)), rest };
}

/** The template "Descargar plantilla" gives: the header and one example row (UC-AST-006 step 1). */
export const LOAD_TEMPLATE =
  LOAD_COLUMNS.join(',') +
  '\r\n' +
  'COMP,Laptop Lenovo T14,PF3XYZ,Contabilidad,EQ-114,FAC 4471,10/02/2025,12500.00,3819.09,12/2025,02/2025,33.33,0101,01,\r\n';

/** A movement's status tone (slice 19b): waiting `PENDIENTE` warning, `APROBADO` success, `RECHAZADO` danger, `ANULADO` neutral. */
export function movementTone(status: string): 'success' | 'warning' | 'danger' | 'neutral' {
  if (status === 'PENDIENTE') return 'warning';
  if (status === 'APROBADO' || status === 'APLICADO') return 'success';
  return status === 'RECHAZADO' ? 'danger' : 'neutral';
}

/** The fields of a movement the actions read: what UC-AST-012 answers for the session. */
export interface MovementActionFacts {
  readonly kind: string;
  readonly status: string;
  readonly mayDecide: boolean;
  readonly mayVoid: boolean;
  readonly mayCancel?: boolean;
  readonly barredReason?: string | null;
}

/**
 * Whether "Aprobar" and "Rechazar" are offered on a movement (UC-AST-013, UC-AST-014): a `PENDIENTE` one the session may decide;
 * shown disabled with the reason to its requester (BR-APR-002), hidden from who lacks `fixed_asset.move`.
 */
export function movementDecideState(m: MovementActionFacts): 'hidden' | 'requester' | 'allowed' {
  if (m.status !== 'PENDIENTE') return 'hidden';
  if (m.mayDecide) return 'allowed';
  return m.barredReason === 'REQUESTER' ? 'requester' : 'hidden';
}

/**
 * Whether "Anular baja" is offered (UC-AST-015): an `APROBADO` write-off the session may void; shown disabled with the reason to its
 * requester (A2, BR-APR-007), hidden from who lacks `fixed_asset.move`.
 */
export function movementVoidState(m: MovementActionFacts): 'hidden' | 'requester' | 'allowed' {
  if (m.kind !== 'BAJA' || m.status !== 'APROBADO') return 'hidden';
  if (m.mayVoid) return 'allowed';
  return m.barredReason === 'REQUESTER' ? 'requester' : 'hidden';
}

/**
 * Whether "Cancelar autorización" is offered (UC-AST-016): an `APROBADO` sale authorisation the session may cancel (nobody used it);
 * shown disabled with the reason to its requester (A2, BR-APR-007), hidden from who lacks `fixed_asset.move`.
 */
export function movementCancelState(m: MovementActionFacts): 'hidden' | 'requester' | 'allowed' {
  if (m.kind !== 'VENTA' || m.status !== 'APROBADO') return 'hidden';
  if (m.mayCancel) return 'allowed';
  return m.barredReason === 'REQUESTER' ? 'requester' : 'hidden';
}

/** The lowest unit price of a sale authorisation (UC-AST-011): cents, IVA included, 1 or more. */
export function validSalePrice(cents: number | null | undefined): boolean {
  return typeof cents === 'number' && Number.isSafeInteger(cents) && cents >= 1;
}

/** The causes of a write-off (BR-AST-015); a theft or a loss needs an evidence reference. */
export const WRITE_OFF_CAUSES = ['ROBO', 'EXTRAVIO', 'INSERVIBLE', 'OTRO'] as const;

export function needsEvidence(cause: string | null | undefined): boolean {
  return cause === 'ROBO' || cause === 'EXTRAVIO';
}

/** A refusal's `month` (`AST_DEPRECIATION_INCOMPLETE`) on two digits, as the screens show months. */
export function paddedMonthParams(params: Record<string, unknown>): Record<string, unknown> {
  const month = Number(params['month']);
  return Number.isInteger(month) && month >= 1 && month <= 12 ? { ...params, month: String(month).padStart(2, '0') } : params;
}
