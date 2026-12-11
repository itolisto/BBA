import type { DteBatchResponse, DteIssue, DteLineView, DteRowResponse } from '@bba/api';
import { type StatusTone, formatDate, formatMoney, formatQuantity } from '@bba/ui';
import { type InvoicePrefill, type InvoicePrefillLine, MAX_UNIT_PRICE } from '@bba/widgets';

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

/** The alerts a row may carry (UC-INT-003, the row's shape): each has its tag's label (`integrations.alert.<VALUE>`). */
export const ROW_ALERTS: readonly NonNullable<DteRowResponse['alert']>[] = ['ANULADA_SAT_REGISTRADA', 'DUPLICADA_DIFIERE'];

/** The fields a duplicate's live invoice may differ in (`DUPLICATE_DIFFERS`' `fields`), each labelled `integrations.duplicateField.*`. */
export const DIFFER_FIELDS = ['dteType', 'vatCredit'] as const;

/** Every issue code the analysis answers (UseCase-INT.md, "Error Codes Used", the row's issue codes). */
export const ISSUE_CODES = [
  'SAT_ANNULLED',
  'DUPLICATE_INVOICE',
  'SUPPLIER_UNKNOWN',
  'NOTE_NOT_SUPPORTED',
  'TYPE_NOT_SUPPORTED',
  'CURRENCY_NOT_GTQ',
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
  'VAT_DIFFERS',
  'DUPLICATE_DIFFERS',
  'RECEIVER_NOT_COMPANY',
  'LINES_PRESENT'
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

/**
 * The params each issue's text reads (`integrations.issue.<CODE>`). A reader without `supplier.read`, `supplier_invoice.read` or
 * `purchase_order.read` gets the supplier's, the expense's, the duplicate's and the orders' issues with empty params (UC-INT-003,
 * "Visibility", the 10b fix round): such an issue is said by its generic text (`integrations.issueHidden.<CODE>`), never with an
 * empty placeholder.
 */
export const ISSUE_PARAMS: Readonly<Partial<Record<(typeof ISSUE_CODES)[number], readonly string[]>>> = {
  DUPLICATE_INVOICE: ['by'],
  NOTE_NOT_SUPPORTED: ['type'],
  TYPE_NOT_SUPPORTED: ['type'],
  CURRENCY_NOT_GTQ: ['currency'],
  SUPPLIER_NOT_ACTIVE: ['status'],
  SUPPLIER_WITHHOLDING: ['mode', 'regime'],
  ORDER_MATCH: ['count'],
  OPEN_ORDERS: ['count'],
  DEBIT_ACCOUNT_NOT_ALLOWED: ['account'],
  DIMENSION_REQUIRED: ['dimension'],
  COST_CENTER_INACTIVE: ['costCenter'],
  SYSTEM_ACCOUNT_MISSING: ['role'],
  SUPPLIER_ACCOUNT_NOT_ALLOWED: ['field', 'account'],
  ACCOUNT_INACTIVE: ['account'],
  VAT_DIFFERS: ['computed', 'file'],
  DUPLICATE_DIFFERS: ['fields'],
  RECEIVER_NOT_COMPANY: ['receiverNit'],
  LINES_PRESENT: ['count']
};

/** The translation key of an issue's text: its own when the params it reads came, else its generic one (above). */
export function issueTextKey(issue: DteIssue): string {
  const needed = ISSUE_PARAMS[issue.code as (typeof ISSUE_CODES)[number]] ?? [];
  const params = (issue.params ?? {}) as Record<string, unknown>;
  const complete = needed.every((name) => params[name] !== undefined && params[name] !== null);
  return complete ? `integrations.issue.${issue.code}` : `integrations.issueHidden.${issue.code}`;
}

/** Texts joined as a Spanish list: "a", "a y b", "a, b y c". */
export function spanishList(items: readonly string[]): string {
  return items.length < 2 ? (items[0] ?? '') : `${items.slice(0, -1).join(', ')} y ${items[items.length - 1]}`;
}

/** The money params of the issues (cents in the API), shown as quetzales. */
const MONEY_PARAMS = ['computed', 'file'];

/**
 * An issue's text params: amounts as quetzales; a supplier's status, its withholding mode and regime, a dimension, a role or a
 * supplier's account field through [label] (their own labels; an unknown code shows as it comes); the fields a duplicate's invoice
 * differs in (`DUPLICATE_DIFFERS`, a list) each through its label, joined as a Spanish list ("a, b y c").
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
  if (Array.isArray(params['fields'])) {
    params['fields'] = spanishList((params['fields'] as unknown[]).map((field) => label('duplicateField', String(field))));
  }
  return params;
}

/**
 * The rows' sums for the bulk's dialog (UC-INT-005 step 1): count, base, IVA and total, and per supplier (by its NIT). The base and
 * the IVA are the expense's the record would post; a reader who cannot see the expense (no `supplier.read`, "Visibility") gets
 * null for them rather than a base equal to the total and no IVA.
 */
export interface BulkSupplierSum {
  readonly nit: string;
  readonly name: string;
  readonly count: number;
  readonly base: number | null;
  readonly vat: number | null;
  readonly total: number;
}

export interface BulkSummary {
  readonly count: number;
  readonly base: number | null;
  readonly vat: number | null;
  readonly total: number;
  readonly suppliers: readonly BulkSupplierSum[];
}

export function bulkSummary(rows: readonly DteRowResponse[]): BulkSummary {
  const suppliers = new Map<string, { nit: string; name: string; count: number; base: number | null; vat: number | null; total: number }>();
  const add = (sum: number | null, value: number | null | undefined) => (sum === null || value == null ? null : sum + value);
  let base: number | null = 0;
  let vat: number | null = 0;
  let total = 0;
  for (const row of rows) {
    base = add(base, row.expense?.base);
    vat = add(vat, row.expense?.vat);
    total += row.total;
    const key = row.issuer.nit;
    const entry = suppliers.get(key) ?? { nit: key, name: row.supplier?.legalName ?? row.issuer.name, count: 0, base: 0, vat: 0, total: 0 };
    entry.count += 1;
    entry.base = add(entry.base, row.expense?.base);
    entry.vat = add(entry.vat, row.expense?.vat);
    entry.total += row.total;
    suppliers.set(key, entry);
  }
  return { count: rows.length, base, vat, total, suppliers: [...suppliers.values()].sort((a, b) => a.name.localeCompare(b.name, 'es')) };
}

// ---- UC-INT-005: the rows the user picks (P1, the user's decision 2026-11-28) ----------------------------------------------------

/** The rows of a page the user may pick for "Registrar listas": the ones ready for bulk. */
export function pickableIds(rows: readonly Pick<DteRowResponse, 'id' | 'bulkReady'>[]): string[] {
  return rows.filter((row) => row.bulkReady).map((row) => row.id);
}

/** The header checkbox of a page: every pickable row of it picked, some, or none (none too when the page has none). */
export function pageSelection(pageIds: readonly string[], selected: ReadonlySet<string>): 'all' | 'some' | 'none' {
  const picked = pageIds.filter((id) => selected.has(id)).length;
  return picked === 0 ? 'none' : picked === pageIds.length ? 'all' : 'some';
}

/** The header checkbox clicked: the page's pickable rows all added, or, when all were picked, all taken out. */
export function togglePage(pageIds: readonly string[], selected: ReadonlySet<string>): Set<string> {
  const next = new Set(selected);
  if (pageSelection(pageIds, selected) === 'all') for (const id of pageIds) next.delete(id);
  else for (const id of pageIds) next.add(id);
  return next;
}

/**
 * The picks after a read of the batch: a shown row that is no longer ready (discarded, recorded or changed since) is unpicked, and
 * every pick goes when the batch has no ready row left ([readyCount], its `counts.bulkReady`). The same set when nothing changes.
 */
export function prunePicked(
  selected: ReadonlySet<string>,
  shown: readonly Pick<DteRowResponse, 'id' | 'bulkReady'>[],
  readyCount: number
): ReadonlySet<string> {
  if (selected.size === 0) return selected;
  if (readyCount === 0) return new Set();
  const stale = shown.filter((row) => !row.bulkReady && selected.has(row.id));
  if (stale.length === 0) return selected;
  const next = new Set(selected);
  for (const row of stale) next.delete(row.id);
  return next;
}

/**
 * What "Registrar listas" records: the picked rows that are still ready for bulk now, in the order the API read them; with nothing
 * picked, every ready row. `dropped` counts the picked rows that are no longer ready (recorded, discarded or changed since).
 */
export function bulkPick<T extends Pick<DteRowResponse, 'id'>>(
  ready: readonly T[],
  selected: ReadonlySet<string>
): { readonly rows: T[]; readonly picked: boolean; readonly dropped: number } {
  if (selected.size === 0) return { rows: [...ready], picked: false, dropped: 0 };
  const rows = ready.filter((row) => selected.has(row.id));
  return { rows, picked: true, dropped: selected.size - rows.length };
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
  // PAY_ADVANCE_CONFIRMATION_REQUIRED (slice 14c-1) names the supplier's open advances.
  if (Array.isArray(params['advances'])) params['advances'] = (params['advances'] as unknown[]).map(String).join(', ');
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

/** Why a received DTE's invoice is prefilled without IVA credit, the form's hint saying it (UC-INT-004 step 5). */
export type VatCreditOff = 'SMALL_TAXPAYER' | 'FILE_VAT_ZERO';

/**
 * Whether the invoice of a received DTE may claim IVA credit (UC-INT-004 step 5, E4): never for a small taxpayer's `FPEQ`, whatever
 * the supplier's regime on record (BR-TAX-016), nor when SAT's file gives the DTE's IVA as 0 (BR-INT-005, the user's decision
 * 2026-11-28); a file without the IVA (`vat` null) is no reason. `FPEQ` is said first: it holds whatever the IVA.
 */
export function vatCreditOf(row: Pick<DteRowResponse, 'dteType' | 'vat'>): {
  readonly vatCredit: boolean;
  readonly off: VatCreditOff | null;
} {
  if (row.dteType === 'FPEQ') return { vatCredit: false, off: 'SMALL_TAXPAYER' };
  if (row.vat === 0) return { vatCredit: false, off: 'FILE_VAT_ZERO' };
  return { vatCredit: true, off: null };
}

/**
 * The invoice form's prefill from a row (UC-INT-004 step 1): the supplier its NIT names, the DTE's type, series, number, authorisation and
 * date, the IVA credit as [vatCreditOf] says with its reason for the hint, the one suggested order or none, the suggested ones, and
 * the direct line. Since slice 17-rest stage 5 (BR-TAX-030) the row's IDP, fixed on the form, and the direct line its total less
 * the IDP. Null when the row names no supplier the reader can see.
 */
export function invoicePrefill(row: DteRowResponse): InvoicePrefill | null {
  if (!row.supplier) return null;
  const vat = vatCreditOf(row);
  return {
    supplierId: row.supplier.id,
    // Only FACT, FCAM and FPEQ rows are recordable (BR-INT-004): the form shows the row's type, read-only (slice 11a-1).
    dteType: row.dteType as InvoicePrefill['dteType'],
    dteSeries: row.series,
    dteNumber: row.number,
    dteAuthorization: row.authorization ?? null,
    invoiceDate: row.issueDate,
    vatCredit: vat.vatCredit,
    vatCreditOff: vat.off,
    order: row.orders.length === 1 ? row.orders[0].id : null,
    suggestedOrders: row.orders.map((order) => order.id),
    line: { description: dteLineDescription(row), total: row.total - (row.idp ?? 0) },
    idp: row.idp ?? 0
  };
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
    { label: t('dte.vat'), value: row.vat === null || row.vat === undefined ? '—' : `Q ${formatMoney(row.vat)}` },
    ...(row.idp ? [{ label: t('dte.idp'), value: `Q ${formatMoney(row.idp)}` }] : [])
  ];
}

/** The quoted `If-Match` of a version. */
export const ifMatch = (version: number): string => `"${version}"`;

/** The most lines an invoice takes (UC-PAY-003); the XML's lines past it are not split (the user's decision 7, 2026-12-10). */
export const MAX_PREFILL_LINES = 50;

/** A line of the DTE's XML as the supplier gave it: "description · quantity unit · Q total". */
export function supplierLineText(line: Pick<DteLineView, 'description' | 'quantity' | 'unit' | 'total'>): string {
  const unit = line.unit ? ` ${line.unit}` : '';
  return `${line.description} · ${formatQuantity(line.quantity)}${unit} · Q ${formatMoney(line.total)}`;
}

/**
 * UC-INT-004 revision 17-rest: the form's lines from the row's XML. The resolved goods lines grouped by item and price per base
 * unit, each an inventory line of the summed base quantity at that price; an unresolved goods line an empty inventory line with
 * the supplier's line beside it; the service lines and every unresolved goods line's total one expense line of their sum (so the
 * form's total is the row's while a line is unresolved). Each line's IDP is left out (slice 17-rest stage 5, BR-TAX-030): the form
 * carries the row's IDP apart, and the resolved price is the line's total less its IDP already. Null when there are no lines or more
 * than the invoice takes.
 */
export function xmlPrefillLines(
  row: Pick<DteRowResponse, 'series' | 'number' | 'issuer'>,
  lines: readonly DteLineView[]
): InvoicePrefillLine[] | null {
  if (lines.length === 0) return null;
  const grouped = new Map<string, { productId: string; quantity: number; unitPrice: number }>();
  const open: InvoicePrefillLine[] = [];
  let expense = 0;
  for (const line of lines) {
    // A price of 0 or above the form's limit cannot be an invoice line's (UC-PAY-003 E2): such a line is left for the person.
    const resolved = line.resolved;
    if (resolved && resolved.unitPrice >= 1 && resolved.unitPrice <= MAX_UNIT_PRICE) {
      const key = `${resolved.productId}|${resolved.unitPrice}`;
      const group = grouped.get(key);
      if (group) group.quantity += resolved.baseQuantity;
      else grouped.set(key, { productId: resolved.productId, quantity: resolved.baseQuantity, unitPrice: resolved.unitPrice });
      continue;
    }
    expense += line.total - (line.idp ?? 0);
    if (line.kind === 'B') {
      open.push({ kind: 'INVENTARIO', productId: null, quantity: null, unitPrice: null, note: supplierLineText(line) });
    }
  }
  const result: InvoicePrefillLine[] = [...[...grouped.values()].map((group) => ({ kind: 'INVENTARIO' as const, ...group })), ...open];
  if (expense > 0) result.push({ kind: 'GASTO', description: dteLineDescription(row), quantity: 1000, unitPrice: expense });
  return result.length > MAX_PREFILL_LINES ? null : result;
}
