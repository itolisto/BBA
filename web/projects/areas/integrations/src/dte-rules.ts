import type { DteBatchResponse, DteIssue, DteRowResponse } from '@bba/api';
import { type StatusTone, formatDate, formatMoney } from '@bba/ui';

/**
 * The received DTEs' screens (UC-INT-001, UC-INT-003..006) as pure functions: the states and their tones, the URLs' filters, what
 * a row offers by its state, an issue's text params, the invoice form's prefill from a row, the bulk's requests.
 */

export type RowStatus = DteRowResponse['status'];

/** The states of the analysis, in its order (BR-INT-004): the filter's chips and the tiles follow it. */
export const ROW_STATUSES: readonly RowStatus[] = [
  'LISTA',
  'CON_OC',
  'EXCEPCION',
  'BLOQUEADA',
  'DUPLICADA',
  'ANULADA_SAT',
  'REGISTRADA',
  'DESCARTADA'
];

/** The status tones of components.md, "Status tone table". */
export const ROW_TONE: Readonly<Record<RowStatus, StatusTone>> = {
  LISTA: 'info',
  CON_OC: 'info',
  EXCEPCION: 'warning',
  BLOQUEADA: 'danger',
  DUPLICADA: 'neutral',
  ANULADA_SAT: 'danger',
  REGISTRADA: 'success',
  DESCARTADA: 'neutral'
};

/** Every issue code the analysis answers (UseCase-INT.md, "Error Codes Used", the row's issue codes). */
export const ISSUE_CODES = [
  'SAT_ANNULLED',
  'DUPLICATE_INVOICE',
  'SUPPLIER_UNKNOWN',
  'NOTE_NOT_SUPPORTED',
  'TYPE_NOT_SUPPORTED',
  'CURRENCY_NOT_GTQ',
  'IDP_PRESENT',
  'SUPPLIER_NOT_ACTIVE',
  'SUPPLIER_WITHHOLDING',
  'ORDER_MATCH',
  'OPEN_ORDERS',
  'NO_DEBIT_ACCOUNT',
  'DEBIT_ACCOUNT_NOT_ALLOWED',
  'DIMENSION_REQUIRED',
  'COST_CENTER_INACTIVE',
  'SYSTEM_ACCOUNT_MISSING',
  'SUPPLIER_ACCOUNT_NOT_ALLOWED',
  'ACCOUNT_INACTIVE',
  'VAT_DIFFERS'
] as const;

/** The tiles of UC-INT-003, keys of `counts`: a count per state and "Listas para registro masivo". */
export const TILES: readonly { readonly key: RowStatus | 'bulkReady'; readonly filter: RowFilter }[] = [
  { key: 'LISTA', filter: { status: ['LISTA'] } },
  { key: 'bulkReady', filter: { bulkReady: true } },
  { key: 'CON_OC', filter: { status: ['CON_OC'] } },
  { key: 'EXCEPCION', filter: { status: ['EXCEPCION'] } },
  { key: 'BLOQUEADA', filter: { status: ['BLOQUEADA'] } },
  { key: 'DUPLICADA', filter: { status: ['DUPLICADA'] } },
  { key: 'ANULADA_SAT', filter: { status: ['ANULADA_SAT'] } },
  { key: 'REGISTRADA', filter: { status: ['REGISTRADA'] } },
  { key: 'DESCARTADA', filter: { status: ['DESCARTADA'] } }
];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^\d{4}-\d{2}-\d{2}$/;
export const SEARCH_LENGTH = 100;
export const PAGE_SIZE = 50;
/** UC-INT-005: at most 50 rows a request (its request limit). */
export const BULK_SIZE = 50;
export const REASON_LENGTH = 500;

export function idOf(text: string | undefined): string | null {
  return text && UUID.test(text) ? text : null;
}

export function pageOf(pagina: string | undefined): number {
  const page = Number(pagina);
  return Number.isInteger(page) && page >= 1 ? page : 1;
}

/** A search as the API takes it: trimmed, 1 to 100 characters, no control character; else null. */
export function searchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, SEARCH_LENGTH);
  return text === '' || /[\u0000-\u001f\u007f]/.test(text) ? null : text;
}

/** A real ISO date, else null. */
export function dateOf(text: string | undefined): string | null {
  if (!text || !ISO.test(text)) return null;
  const [year, month, day] = text.split('-').map(Number);
  const real = new Date(Date.UTC(year, month - 1, day));
  return real.getUTCMonth() === month - 1 && real.getUTCDate() === day ? text : null;
}

// ---- UC-INT-001 --------------------------------------------------------------------------------------------------------------

export const BATCH_SORTS = ['-importedAt', 'importedAt', '-dateFrom', 'dateFrom'] as const;
export const DEFAULT_BATCH_SORT = '-importedAt';

/** The list's state in the URL: `?desde=&hasta=&q=&orden=&pagina=`. */
export interface BatchListUrl {
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface BatchQuery {
  importedFrom?: string;
  importedTo?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function batchSortOf(orden: string | undefined): string {
  return (BATCH_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_BATCH_SORT;
}

/** The query for the URL's state; what the API would refuse (a malformed date, the end before the start) is left out. */
export function batchListQuery(url: BatchListUrl, size: number): BatchQuery {
  const from = dateOf(url.desde);
  const to = dateOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(from ? { importedFrom: from } : {}),
    ...(to && !(from && from > to) ? { importedTo: to } : {}),
    ...(q ? { q } : {}),
    sort: batchSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** The rows neither recorded nor discarded (UC-INT-001, "Pendientes"). */
export function pendingOf(batch: Pick<DteBatchResponse, 'rowCount' | 'recordedCount' | 'discardedCount'>): number {
  return Math.max(0, batch.rowCount - batch.recordedCount - batch.discardedCount);
}

// ---- UC-INT-003 --------------------------------------------------------------------------------------------------------------

export const ROW_SORTS = ['issueDate', '-issueDate', 'position', '-position', 'issuer', '-issuer', 'total', '-total'] as const;
export const DEFAULT_ROW_SORT = 'issueDate';

/** The batch page's state in the URL: `?estado=LISTA,CON_OC&masivo=si&alerta=si&q=&orden=&pagina=`. */
export interface RowListUrl {
  readonly estado?: string;
  readonly masivo?: string;
  readonly alerta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface RowFilter {
  readonly status?: readonly RowStatus[];
  readonly bulkReady?: boolean;
  readonly alert?: boolean;
}

export interface RowQuery {
  status?: RowStatus[];
  bulkReady?: boolean;
  alert?: boolean;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function statusFilterOf(estado: string | undefined): RowStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return ROW_STATUSES.filter((status) => asked.has(status));
}

export function rowSortOf(orden: string | undefined): string {
  return (ROW_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_ROW_SORT;
}

export function rowQuery(url: RowListUrl, size: number): RowQuery {
  const status = statusFilterOf(url.estado);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(url.masivo === 'si' ? { bulkReady: true } : {}),
    ...(url.alerta === 'si' ? { alert: true } : {}),
    ...(q ? { q } : {}),
    sort: rowSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** Whether the URL filters the rows (the filtered-empty state, "Quitar filtros"). */
export function rowsFiltered(url: RowListUrl): boolean {
  return statusFilterOf(url.estado).length > 0 || url.masivo === 'si' || url.alerta === 'si' || searchOf(url.q) !== null;
}

/** Whether a tile's filter is the one the URL holds, alone. */
export function tileOn(tile: (typeof TILES)[number], url: RowListUrl): boolean {
  const current = rowQuery(url, PAGE_SIZE);
  if (current.alert) return false;
  return tile.filter.bulkReady === true
    ? current.bulkReady === true && !current.status
    : current.status?.length === 1 && current.status[0] === tile.filter.status?.[0] && !current.bulkReady;
}

/** The URL's params for a tile: its filter alone, or none when it is the one already on (a second click clears it). */
export function tileParams(tile: (typeof TILES)[number], url: RowListUrl): Record<string, string | null> {
  const on = tileOn(tile, url);
  return {
    estado: on ? null : (tile.filter.status?.join(',') ?? null),
    masivo: !on && tile.filter.bulkReady ? 'si' : null,
    alerta: null,
    pagina: null
  };
}

/** What a row offers by its state (UC-INT-003): who may do it is decided by the caller with the user's permissions. */
export interface RowActions {
  /** "Registrar" (UC-INT-004): `LISTA` and `CON_OC`. */
  readonly record: boolean;
  /** "Descartar" (UC-INT-006): every state but `REGISTRADA` with its live invoice and `DESCARTADA`. */
  readonly discard: boolean;
  /** "Crear proveedor": the NIT names no supplier of the company. */
  readonly createSupplier: boolean;
}

export function rowActions(row: Pick<DteRowResponse, 'status' | 'issues'>): RowActions {
  return {
    record: row.status === 'LISTA' || row.status === 'CON_OC',
    discard: row.status !== 'REGISTRADA' && row.status !== 'DESCARTADA',
    createSupplier: row.issues.some((issue) => issue.code === 'SUPPLIER_UNKNOWN')
  };
}

/** The money params of the issues (cents in the API), shown as quetzales. */
const MONEY_PARAMS = ['idp', 'computed', 'file'];

/**
 * An issue's text params: amounts as quetzales; a supplier's status, its withholding mode and regime, a dimension, a role or a
 * supplier's account field through [label] (their own labels; an unknown code shows as it comes).
 */
export function issueParams(issue: DteIssue, label: (group: string, code: string) => string): Record<string, unknown> {
  const params: Record<string, unknown> = { ...issue.params };
  for (const name of MONEY_PARAMS) if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
  const coded: Record<string, string> = {
    status: 'supplierStatus',
    mode: 'withholdingMode',
    regime: 'isrRegime',
    dimension: 'dimension',
    role: 'role',
    field: 'accountField',
    by: 'duplicateBy'
  };
  for (const [name, group] of Object.entries(coded)) {
    if (typeof params[name] === 'string') params[name] = label(group, params[name] as string);
  }
  return params;
}

/** The ready rows' sums for the bulk's dialog (UC-INT-005 step 1): count, base, IVA and total, and per supplier. */
export interface BulkSummary {
  readonly count: number;
  readonly base: number;
  readonly vat: number;
  readonly total: number;
  readonly suppliers: readonly { readonly name: string; readonly count: number; readonly total: number }[];
}

export function bulkSummary(rows: readonly DteRowResponse[]): BulkSummary {
  const suppliers = new Map<string, { name: string; count: number; total: number }>();
  let base = 0;
  let vat = 0;
  let total = 0;
  for (const row of rows) {
    base += row.expense?.base ?? row.total;
    vat += row.expense?.vat ?? 0;
    total += row.total;
    const key = row.supplier?.id ?? row.issuer.nit;
    const entry = suppliers.get(key) ?? { name: row.supplier?.legalName ?? row.issuer.name, count: 0, total: 0 };
    entry.count += 1;
    entry.total += row.total;
    suppliers.set(key, entry);
  }
  return { count: rows.length, base, vat, total, suppliers: [...suppliers.values()].sort((a, b) => a.name.localeCompare(b.name, 'es')) };
}

/** UC-INT-005 A1: the ready rows' ids in requests of 50, in row order (by position). */
export function bulkChunks(rows: readonly Pick<DteRowResponse, 'id' | 'position'>[], size = BULK_SIZE): string[][] {
  const ids = [...rows].sort((a, b) => a.position - b.position).map((row) => row.id);
  const chunks: string[][] = [];
  for (let i = 0; i < ids.length; i += size) chunks.push(ids.slice(i, i + size));
  return chunks;
}

/**
 * The params of an `INT_BULK_ROW_REFUSED` refusal's reason (E5): its amounts as quetzales; a `VALIDATION_FAILED` reason, which has
 * no params of its own, gives its first field error (`reasonParams.fieldErrors`) as `field` and `code`.
 */
export function bulkReasonParams(reasonParams: unknown): Record<string, unknown> {
  const params: Record<string, unknown> = { ...((reasonParams as Record<string, unknown> | null) ?? {}) };
  for (const name of ['limit', 'balance', 'total', 'available', 'amount'])
    if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
  const errors = params['fieldErrors'];
  if (Array.isArray(errors) && errors.length > 0) {
    const first = errors[0] as { field?: unknown; code?: unknown };
    params['field'] = String(first.field ?? '');
    params['code'] = String(first.code ?? '');
  }
  return params;
}

// ---- UC-INT-004 --------------------------------------------------------------------------------------------------------------

/** The direct line's description, as the bulk writes it (UC-INT-005): "DTE {serie}-{número} {emisor}", cut at 200, one line. */
export function dteLineDescription(row: Pick<DteRowResponse, 'series' | 'number' | 'issuer'>): string {
  return `DTE ${row.series}-${row.number} ${row.issuer.name}`.replace(/\t/g, ' ').slice(0, 200);
}

/** The DTE above the form: what the row says, as key and value pairs. */
export function dteFacts(row: DteRowResponse, t: (key: string) => string): { label: string; value: string }[] {
  return [
    { label: t('dte.nit'), value: row.issuer.nit },
    { label: t('dte.issuer'), value: row.issuer.name },
    { label: t('dte.type'), value: row.dteType },
    { label: t('dte.dte'), value: `${row.series}-${row.number}` },
    { label: t('dte.date'), value: formatDate(row.issueDate) },
    { label: t('dte.total'), value: `Q ${formatMoney(row.total)}` },
    { label: t('dte.vat'), value: row.vat === null || row.vat === undefined ? '—' : `Q ${formatMoney(row.vat)}` }
  ];
}

/** The quoted `If-Match` of a version. */
export const ifMatch = (version: number): string => `"${version}"`;
