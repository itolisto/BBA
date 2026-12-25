import type { CustomerRefundResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { dateFilterOf, idFilterOf, pageOf } from './sale-rules';

/** UC-SAL-060 to UC-SAL-067: the refunds to customers of what is owed on their credit sales (BR-SAL-051). */
export type RefundStatus = CustomerRefundResponse['status'];
export type RefundMethod = CustomerRefundResponse['method'];

export const REFUND_STATUSES: readonly RefundStatus[] = ['PENDIENTE', 'CONTABILIZADO', 'RECHAZADO', 'RETIRADO', 'ANULADO'];
export const REFUND_METHODS: readonly RefundMethod[] = ['TRANSFERENCIA', 'CHEQUE'];

export const REFUND_TONE: Readonly<Record<RefundStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  RETIRADO: 'neutral',
  ANULADO: 'neutral'
};

export const DEFAULT_REFUND_SORT = '-refundDate';
export const DEFAULT_PAYABLE_SORT = 'saleDate';
const REFUND_SORTS = ['-refundDate', 'refundDate', '-number', 'number', '-amount', 'amount'];
const PAYABLE_SORTS = ['saleDate', '-saleDate', 'number', '-number', 'owed', '-owed'];
export const REFUND_REASON_LENGTH = 500;
export const REFUND_REFERENCE_LENGTH = 40;
const CHEQUE_NUMBER = /^[0-9]{1,20}$/;
const TRANSFER_REFERENCE = /^[A-Za-z0-9/ -]+$/;
const SEARCH_LENGTH = 40;

export const refundViewOf = (vista: string | undefined): 'lista' | 'porReembolsar' => (vista === 'porReembolsar' ? vista : 'lista');

export const refundStatusOf = (estado: string | undefined): RefundStatus | null =>
  (REFUND_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as RefundStatus) : null;

export const refundSortOf = (orden: string | undefined): string => (REFUND_SORTS.includes(orden ?? '') ? orden! : DEFAULT_REFUND_SORT);

export const payableSortOf = (orden: string | undefined): string => (PAYABLE_SORTS.includes(orden ?? '') ? orden! : DEFAULT_PAYABLE_SORT);

export function refundSearchOf(text: string | undefined): string | null {
  const q = (text ?? '').trim().slice(0, SEARCH_LENGTH);
  return q === '' ? null : q;
}

export interface RefundListUrl {
  readonly cliente?: string | undefined;
  readonly venta?: string | undefined;
  readonly estado?: string | undefined;
  readonly desde?: string | undefined;
  readonly hasta?: string | undefined;
  readonly q?: string | undefined;
  readonly orden?: string | undefined;
  readonly pagina?: string | undefined;
}

export function refundListQuery(url: RefundListUrl, size: number) {
  const customer = idFilterOf(url.cliente);
  const sale = idFilterOf(url.venta);
  const status = refundStatusOf(url.estado);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = refundSearchOf(url.q);
  return {
    ...(customer ? { customerId: customer } : {}),
    ...(sale ? { saleId: sale } : {}),
    ...(status ? { status: [status] } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-SAL-060 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: refundSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** UC-SAL-063 E2: what is wrong with the cheque number or the transfer's reference, or null. */
export function referenceProblem(method: RefundMethod, reference: string): 'required' | 'cheque' | 'transfer' | null {
  const text = reference.trim();
  if (text === '') return 'required';
  if (method === 'CHEQUE') return CHEQUE_NUMBER.test(text) ? null : 'cheque';
  return text.length <= REFUND_REFERENCE_LENGTH && TRANSFER_REFERENCE.test(text) ? null : 'transfer';
}

export interface RefundSession {
  readonly me: string | null;
  readonly canPrepare: boolean;
  readonly canApprove: boolean;
  readonly canVoid: boolean;
}

export interface RefundOffers {
  /** "Aprobar" and "Rechazar" are shown. */
  readonly decide: boolean;
  /** BR-APR-002, BR-SAL-053: why the session may not approve it (`SUBMITTER`, `CONFIRMER`), or null. */
  readonly approveBarred: string | null;
  /** BR-APR-002: the preparer does not reject either. */
  readonly rejectBarred: boolean;
  readonly withdraw: boolean;
  readonly void: boolean;
  /** BR-APR-007: neither the preparer nor the approver voids. */
  readonly voidBarred: boolean;
}

/** Which actions a refund's page offers; the server decides them again. */
export function refundOffers(
  refund: Pick<CustomerRefundResponse, 'status' | 'createdBy' | 'barred' | 'round'>,
  session: RefundSession
): RefundOffers {
  const mine = session.me !== null && refund.createdBy === session.me;
  const pending = refund.status === 'PENDIENTE';
  const posted = refund.status === 'CONTABILIZADO';
  return {
    decide: pending && session.canApprove,
    approveBarred: pending && session.canApprove ? (mine ? 'SUBMITTER' : (refund.barred?.role ?? null)) : null,
    rejectBarred: pending && session.canApprove && mine,
    withdraw: pending && session.canPrepare && mine,
    void: posted && session.canVoid,
    voidBarred: posted && session.canVoid && (mine || (session.me !== null && refund.round.decidedBy?.id === session.me))
  };
}
