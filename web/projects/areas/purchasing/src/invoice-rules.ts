import type { PayablesResponse, SupplierInvoiceResponse } from '@bba/api';
import type { ChartColor, ColumnChartSeries, StatusTone } from '@bba/ui';
import { dateFilterOf, idFilterOf, orderPageOf } from './order-rules';

export type InvoiceStatus = SupplierInvoiceResponse['status'];

/** UC-PAY-001: the statuses, in the order of the list's chips (the three waiting ones since slice 12c stage 3, BR-PAY-021). */
export const INVOICE_STATUSES: readonly InvoiceStatus[] = [
  'CONTABILIZADA',
  'PENDIENTE_AUTORIZACION',
  'DIFERENCIA_RECHAZADA',
  'ANULADA',
  'DESCARTADA'
];

/** The status tones of components.md, "Status tone table". */
export const INVOICE_TONE: Readonly<Record<InvoiceStatus, StatusTone>> = {
  CONTABILIZADA: 'success',
  ANULADA: 'neutral',
  PENDIENTE_AUTORIZACION: 'warning',
  DIFERENCIA_RECHAZADA: 'danger',
  DESCARTADA: 'neutral'
};

/** UC-PAY-001: the sortable fields; invoice date descending by default. */
export const INVOICE_SORTS = ['-invoiceDate', 'invoiceDate', '-number', 'number', '-total', 'total', '-dueDate', 'dueDate'] as const;
export const DEFAULT_INVOICE_SORT = '-invoiceDate';

/**
 * The limits of a void's reason (UC-PAY-004) and of the list's search (UC-PAY-001). The record's own limits, its IVA split and its
 * body are the invoice form's (`@bba/widgets`, `invoice-draft.ts`), shared with the record of a received DTE (UC-INT-004).
 */
export const VOID_REASON_LENGTH = 500;
export const INVOICE_SEARCH_LENGTH = 50;

/** The list's state as the URL holds it (`?estado=&proveedor=&oc=&saldo=si|no&desde=&hasta=&q=&orden=&pagina=`). */
export interface InvoiceListUrl {
  readonly estado?: string;
  readonly proveedor?: string;
  readonly oc?: string;
  readonly saldo?: string;
  /** `por-revisar`: the live NOFEL invoices whose support waits for its review (UC-PAY-001 revision 14b). */
  readonly soporte?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /supplier-invoices`. */
export interface InvoiceQuery {
  status?: InvoiceStatus[];
  supplierId?: string;
  purchaseOrderId?: string;
  open?: boolean;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function invoiceStatusFilterOf(estado: string | undefined): InvoiceStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return INVOICE_STATUSES.filter((status) => asked.has(status));
}

/** "Con saldo" (`si`), "Sin saldo" (`no`), or no filter. */
export function openFilterOf(saldo: string | undefined): boolean | null {
  return saldo === 'si' ? true : saldo === 'no' ? false : null;
}

/** "Soporte por revisar" (UC-PAY-001 revision 14b, BR-PAY-041): only `por-revisar` filters. */
export function supportFilterOf(soporte: string | undefined): boolean {
  return soporte === 'por-revisar';
}

/** The number search (the CMP number or the DTE number): trimmed, at most 50 characters (UC-PAY-001 E2), or null. */
export function invoiceSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, INVOICE_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function invoiceSortOf(orden: string | undefined): string {
  return (INVOICE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_INVOICE_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function invoiceListQuery(url: InvoiceListUrl, size: number): InvoiceQuery {
  const status = invoiceStatusFilterOf(url.estado);
  const supplier = idFilterOf(url.proveedor);
  const order = idFilterOf(url.oc);
  const open = openFilterOf(url.saldo);
  const supportPending = supportFilterOf(url.soporte);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = invoiceSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(order ? { purchaseOrderId: order } : {}),
    ...(open !== null ? { open } : {}),
    ...(supportPending ? { supportPending } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-PAY-001 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: invoiceSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** UC-PAY-005: the sortable fields; balance descending by default. */
export const PAYABLE_SORTS = ['-total', 'total', 'name', '-name'] as const;
export const DEFAULT_PAYABLE_SORT = '-total';

export interface PayablesUrl {
  readonly fecha?: string;
  readonly proveedor?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface PayablesQuery {
  asOf?: string;
  supplierId?: string;
  sort: string;
  page: number;
  size: number;
}

export function payableSortOf(orden: string | undefined): string {
  return (PAYABLE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_PAYABLE_SORT;
}

/** A date the report may take: complete, real and not after today; else null (the API's default, today). */
export function asOfFilterOf(fecha: string | undefined, today: string): string | null {
  const date = dateFilterOf(fecha);
  return date && date <= today ? date : null;
}

export function payablesQuery(url: PayablesUrl, today: string, size: number): PayablesQuery {
  const asOf = asOfFilterOf(url.fecha, today);
  const supplier = idFilterOf(url.proveedor);
  return {
    ...(asOf ? { asOf } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    sort: payableSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The buckets of BR-PAY-007 (six since T-AR), in the order of the tiles and the columns. */
export const BUCKETS = ['current', 'due1To30', 'due31To60', 'due61To90', 'due91To120', 'dueOver120'] as const;
export type Bucket = (typeof BUCKETS)[number];
export type PayablesTotals = PayablesResponse['totals'];

/** The chart "Antigüedad": the ordinal steps from the newest bucket to the oldest (foundations.md, "Chart colours"). */
/** Six buckets on the five steps the design system has (T-AR): the two past 90 days share the darkest. */
export const AGING_COLORS: readonly ChartColor[] = [
  'chart-seq-1',
  'chart-seq-2',
  'chart-seq-3',
  'chart-seq-4',
  'chart-seq-5',
  'chart-seq-5'
];

/**
 * UC-PAY-005 "Antigüedad" (slice 11b): one column per bucket in the tiles' order from the answer's `totals` (every row, not the page's),
 * each its own step of one hue.
 */
export function agingSeries(totals: PayablesTotals, label: string): ColumnChartSeries[] {
  return [{ key: 'balance', label, kind: 'column', color: AGING_COLORS, values: BUCKETS.map((bucket) => totals[bucket]) }];
}

// --- The waiting invoice (UC-PAY-012..015; slice 12c stage 5) ---

/** Why a shown action is disabled: its recorder (BR-PAY-022), the order's pending revision (UC-PAY-012 E9, UC-PAY-014 E4). */
export type WaitingBar = 'RECORDER' | 'REVISION';

export interface WaitingAction {
  readonly show: boolean;
  readonly disabled: WaitingBar | null;
}

export interface WaitingActions {
  readonly authorize: WaitingAction;
  readonly reject: WaitingAction;
  readonly compare: WaitingAction;
  readonly discard: WaitingAction;
}

const HIDDEN: WaitingAction = { show: false, disabled: null };

type WaitingInvoice = Pick<
  SupplierInvoiceResponse,
  'status' | 'recordedBy' | 'purchaseOrder' | 'differencesChanged' | 'orderPendingRevision'
>;

/**
 * The actions of a waiting invoice's page, by its status, the user and its order (the API decides; the page explains):
 * "Autorizar" and "Rechazar diferencia" with `supplier_invoice.approve` while PENDIENTE_AUTORIZACION with the differences its
 * round was opened on (once they changed, "Comparar con la orden" takes their place), disabled for its recorder, "Autorizar" also while its order's revision is pending (user decision 2026-12-07 (a));
 * "Comparar con la orden" with `supplier_invoice.post` on a DIFERENCIA_RECHAZADA invoice of an order, or a waiting one whose
 * differences changed (user decision 2026-12-07 (b)), disabled while the revision is pending; "Descartar" with
 * `supplier_invoice.post` on either.
 */
export function waitingActionsOf(invoice: WaitingInvoice, me: string | null, can: (permission: string) => boolean): WaitingActions {
  const pending = invoice.status === 'PENDIENTE_AUTORIZACION';
  const rejected = invoice.status === 'DIFERENCIA_RECHAZADA';
  if (!pending && !rejected) return { authorize: HIDDEN, reject: HIDDEN, compare: HIDDEN, discard: HIDDEN };
  const recorder = me !== null && invoice.recordedBy.id === me;
  const changed = invoice.differencesChanged === true;
  const revision = invoice.orderPendingRevision != null;
  const approve = pending && !changed && can('supplier_invoice.approve');
  const post = can('supplier_invoice.post');
  const comparable = post && invoice.purchaseOrder != null && (rejected || changed);
  return {
    authorize: { show: approve, disabled: recorder ? 'RECORDER' : revision ? 'REVISION' : null },
    reject: { show: approve, disabled: recorder ? 'RECORDER' : null },
    compare: { show: comparable, disabled: revision ? 'REVISION' : null },
    discard: { show: post, disabled: null }
  };
}

/** BR-PUR-009: cents per base unit, from cents per presentation and its units, rounded half up; null when either is missing. */
export function unitPrice(cents: number | null | undefined, factor: number | null | undefined): number | null {
  if (cents == null || factor == null || factor <= 0) return null;
  return Math.floor((2 * cents + factor) / (2 * factor));
}
