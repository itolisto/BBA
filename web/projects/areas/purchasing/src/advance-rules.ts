import type { AdvanceRefundResponse, AdvanceRequest, AdvanceResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { dateFilterOf, idFilterOf, orderPageOf } from './order-rules';

/**
 * Slice 14c-1 stage d: the advances to suppliers and imports (UC-PAY-027..029, UC-PAY-040, BR-PAY-045) and their refunds
 * (UC-PAY-031..034, BR-PAY-031), as the web shows and sends them.
 */
export type AdvanceStatus = AdvanceResponse['status'];
export type AdvanceKind = AdvanceResponse['kind'];
export type RefundStatus = AdvanceRefundResponse['status'];

/**
 * What the page says of an advance: its stored status, except a paid one whose balance is 0 (applied or refunded whole), which is
 * "Liquidado" (the 14-rest list: "A paid supplier advance with balance 0 shows Liquidado"); `LIQUIDADO` stored is 14c-2's.
 */
export type AdvanceShown = AdvanceStatus;

export function advanceShownOf(advance: Pick<AdvanceResponse, 'status' | 'balance'>): AdvanceShown {
  return advance.status === 'PAGADO' && advance.balance === 0 ? 'LIQUIDADO' : advance.status;
}

/** The status tones of components.md, "Status tone table". */
export const ADVANCE_TONE: Readonly<Record<AdvanceShown, StatusTone>> = {
  PENDIENTE_PAGO: 'warning',
  PAGADO: 'info',
  LIQUIDADO: 'success',
  CANCELADO: 'neutral'
};

export const REFUND_TONE: Readonly<Record<RefundStatus, StatusTone>> = { CONTABILIZADO: 'success', ANULADO: 'neutral' };

/** The list's status chips: the stored statuses a supplier's advance takes (`LIQUIDADO` is an employee's, slice 14c-2). */
export const ADVANCE_STATUSES: readonly AdvanceStatus[] = ['PENDIENTE_PAGO', 'PAGADO', 'CANCELADO'];
export const REFUND_STATUSES: readonly RefundStatus[] = ['CONTABILIZADO', 'ANULADO'];

/** The kinds a person records here (UC-PAY-029; `EMPLEADO` is slice 14c-2's). */
export const ADVANCE_KINDS: readonly AdvanceRequest['kind'][] = ['PROVEEDOR', 'IMPORTACION'];

/** UC-PAY-027 and UC-PAY-031: the sortable fields, newest first by default. */
export const ADVANCE_SORTS = ['-advanceDate', 'advanceDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_ADVANCE_SORT = '-advanceDate';
export const REFUND_SORTS = ['-refundDate', 'refundDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_REFUND_SORT = '-refundDate';

/** The body's limits (UC-PAY-029 E2, UC-PAY-033 E2, UC-PAY-040 E2, UC-PAY-034 E2). */
export const PURPOSE_LENGTH = 500;
export const ADVANCE_REASON_LENGTH = 500;
export const REFUND_REFERENCE_LENGTH = 40;
export const ADVANCE_SEARCH_LENGTH = 50;
export const MAX_ADVANCE_AMOUNT = 1_000_000_000_000;
export const FIRST_ADVANCE_DATE = '2026-01-01';

/** `vista=reintegros`: the page's second tab. */
export type AdvancesView = 'anticipos' | 'reintegros';

export function advancesViewOf(vista: string | undefined): AdvancesView {
  return vista === 'reintegros' ? 'reintegros' : 'anticipos';
}

/** The list's state as the URL holds it (`?vista=&estado=&tipo=&proveedor=&saldo=&desde=&hasta=&q=&orden=&pagina=`). */
export interface AdvanceListUrl {
  readonly estado?: string;
  readonly tipo?: string;
  readonly proveedor?: string;
  readonly saldo?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface AdvanceQuery {
  status?: AdvanceStatus[];
  kind?: AdvanceKind[];
  supplierId?: string;
  open?: boolean;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function advanceSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, ADVANCE_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function advanceStatusFilterOf(estado: string | undefined): AdvanceStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return ADVANCE_STATUSES.filter((status) => asked.has(status));
}

export function advanceKindOf(tipo: string | undefined): AdvanceKind | null {
  return (ADVANCE_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as AdvanceKind) : null;
}

export function advanceSortOf(orden: string | undefined): string {
  return (ADVANCE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_ADVANCE_SORT;
}

/** The query for the URL's state; a malformed value is left out (the API would refuse it). `saldo=1`: only those with a balance. */
export function advanceListQuery(url: AdvanceListUrl, size: number): AdvanceQuery {
  const status = advanceStatusFilterOf(url.estado);
  const kind = advanceKindOf(url.tipo);
  const supplier = idFilterOf(url.proveedor);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = advanceSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(kind ? { kind: [kind] } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(url.saldo === '1' ? { open: true } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: advanceSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

export interface RefundListUrl {
  readonly estado?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface RefundQuery {
  status?: RefundStatus[];
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function refundStatusFilterOf(estado: string | undefined): RefundStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return REFUND_STATUSES.filter((status) => asked.has(status));
}

export function refundSortOf(orden: string | undefined): string {
  return (REFUND_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_REFUND_SORT;
}

export function refundListQuery(url: RefundListUrl, size: number): RefundQuery {
  const status = refundStatusFilterOf(url.estado);
  const q = advanceSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(q ? { q } : {}),
    sort: refundSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The advance's form as the dialog fills it (UC-PAY-029 step 1). */
export interface DraftAdvance {
  readonly kind: AdvanceRequest['kind'];
  readonly supplierId: string;
  readonly branchId: string;
  readonly advanceDate: string;
  readonly amount: number;
  readonly purpose: string;
  readonly purchaseOrderId: string | null;
}

/** UC-PAY-029's body: the purpose on one line, trimmed; an order only for a supplier's advance (E2). */
export function advanceBody(draft: DraftAdvance): AdvanceRequest {
  const purpose = draft.purpose.replace(/\s+/g, ' ').trim();
  return {
    kind: draft.kind,
    supplierId: draft.supplierId,
    branchId: draft.branchId,
    advanceDate: draft.advanceDate,
    amount: draft.amount,
    purpose,
    ...(draft.kind === 'PROVEEDOR' && draft.purchaseOrderId ? { purchaseOrderId: draft.purchaseOrderId } : {})
  };
}

/** A reason or reference typed on one line (the API refuses a line break, `INVALID_FORMAT`). */
export function oneLine(text: string): string {
  return text.replace(/\s+/g, ' ').trim();
}

/** An action of the advance's page: hidden, or shown (the API decides again). */
export interface AdvanceActions {
  /** "Pagar anticipo": the payment form with the supplier, for who prepares payments (UC-PAY-008 A7). */
  readonly pay: boolean;
  /** "Cancelar anticipo" (UC-PAY-040). */
  readonly cancel: boolean;
  /** "Registrar reintegro" (UC-PAY-033): a paid advance with a balance, for who records refunds and reads the bank accounts. */
  readonly refund: boolean;
}

export function advanceActionsOf(
  advance: Pick<AdvanceResponse, 'status' | 'balance' | 'kind'>,
  can: (permission: string) => boolean
): AdvanceActions {
  const pending = advance.status === 'PENDIENTE_PAGO';
  return {
    pay: pending && can('payment.prepare'),
    cancel: pending && can('advance.cancel'),
    refund:
      advance.status === 'PAGADO' && advance.balance > 0 && advance.kind !== 'EMPLEADO' && can('advance_refund.create') && can('bank.read')
  };
}

/**
 * "Anular reintegro" (UC-PAY-034): on a posted refund for who holds `advance_refund.void`, disabled for its recorder (BR-APR-007,
 * E4: `JRN_VOID_BY_AUTHOR`).
 */
export type RefundVoidState = { readonly show: false } | { readonly show: true; readonly barred: boolean };

export function refundVoidOf(
  refund: Pick<AdvanceRefundResponse, 'status' | 'recordedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): RefundVoidState {
  if (refund.status !== 'CONTABILIZADO' || !can('advance_refund.void')) return { show: false };
  return { show: true, barred: me !== null && me === refund.recordedBy.id };
}

/**
 * The earliest date a refund may take (UC-PAY-033 E9): the latest of 2026-01-01, the advance's date and the date of the posted
 * payment that paid it.
 */
export function refundMinDate(advance: Pick<AdvanceResponse, 'advanceDate' | 'payments'>): string {
  const paid = (advance.payments ?? []).filter((payment) => payment.status === 'CONTABILIZADO').map((payment) => payment.paymentDate);
  return [FIRST_ADVANCE_DATE, advance.advanceDate, ...paid].reduce((latest, date) => (date > latest ? date : latest));
}
