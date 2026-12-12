import type { IsrPendingMonth, IsrWithholdingResponse, SatPaymentRequest, SatPaymentResponse } from '@bba/api';
import type { SelectOption, StatusTone } from '@bba/ui';
import { dateFilterOf, idFilterOf, orderPageOf } from './order-rules';
import { type PaymentActionState, PAYMENT_STATUSES, paymentSearchOf } from './payment-rules';

export type WithholdingStatus = IsrWithholdingResponse['status'];
export type SatPaymentStatus = SatPaymentResponse['status'];

/** BR-PAY-005: the withholding's four statuses, in the order of the list's chips. */
export const WITHHOLDING_STATUSES: readonly WithholdingStatus[] = ['PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT', 'ANULADA'];

/** The status tones of components.md, "Status tone table". */
export const WITHHOLDING_TONE: Readonly<Record<WithholdingStatus, StatusTone>> = {
  PENDIENTE_SAT: 'warning',
  EN_PAGO_SAT: 'info',
  PAGADA_SAT: 'success',
  ANULADA: 'neutral'
};

/** UC-PAY-016: the sortable fields; the withholding's date descending by default. */
export const WITHHOLDING_SORTS = ['-withholdingDate', 'withholdingDate', 'dueDate', '-dueDate', 'amount', '-amount'] as const;
export const DEFAULT_WITHHOLDING_SORT = '-withholdingDate';

/** UC-PAY-018: the sortable fields; the payment date descending by default. */
export const SAT_SORTS = ['-paymentDate', 'paymentDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_SAT_SORT = '-paymentDate';

/** UC-PAY-017 E2: a certificate's number is at most 40 characters of the reference's alphabet. */
export const CERTIFICATE_LENGTH = 40;
export const CERTIFICATE_PATTERN = /^[A-Za-z0-9/ -]+$/;
/** UC-PAY-020 E2 and UC-PAY-024 E2: the reference (40), the notes and a reason (500); no payment is dated before 2026-01-01. */
export const SAT_REFERENCE_LENGTH = 40;
export const SAT_NOTES_LENGTH = 500;
export const SAT_REASON_LENGTH = 500;
export const FIRST_SAT_DATE = '2026-01-01';
/** The month's withholdings shown on the preparation page (the API's page is at most 200 rows). */
export const SAT_PREVIEW_ROWS = 200;

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

/** A `YYYY-MM` of the URL or the form, or null. */
export function monthFilterOf(month: string | undefined | null): string | null {
  return MONTH.test(month ?? '') ? month! : null;
}

/** The `YYYY-MM` of an API month (`YYYY-MM-DD`, the first day). */
export function monthOf(iso: string): string {
  return iso.slice(0, 7);
}

/** `MM/YYYY` for a `YYYY-MM` or a first-day date, as the books write a month. */
export function monthText(month: string): string {
  return `${month.slice(5, 7)}/${month.slice(0, 4)}`;
}

/** What is wrong with the text of a certificate number or a BancaSAT reference, or null (an empty text is `required`'s). */
export function referenceTextFault(text: string): 'format' | null {
  const value = text.trim();
  return value === '' || CERTIFICATE_PATTERN.test(value) ? null : 'format';
}

/** The withholdings list's state as the URL holds it (`?estado=&mes=&proveedor=&vencidas=&q=&orden=&pagina=`). */
export interface IsrListUrl {
  readonly estado?: string;
  readonly mes?: string;
  readonly proveedor?: string;
  readonly vencidas?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface IsrQuery {
  status?: WithholdingStatus[];
  month?: string;
  supplierId?: string;
  overdue?: boolean;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function withholdingStatusesOf(estado: string | undefined): WithholdingStatus[] {
  if (!estado) return [];
  const asked = new Set(estado.split(','));
  return WITHHOLDING_STATUSES.filter((status) => asked.has(status));
}

export function withholdingSortOf(orden: string | undefined): string {
  return (WITHHOLDING_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_WITHHOLDING_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function isrListQuery(url: IsrListUrl, size: number): IsrQuery {
  const status = withholdingStatusesOf(url.estado);
  const month = monthFilterOf(url.mes);
  const supplier = idFilterOf(url.proveedor);
  const q = paymentSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(month ? { month } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    // "Vencidas" is the KPI's own filter: pending and past due (UC-PAY-016 A1).
    ...(url.vencidas === '1' ? { overdue: true } : {}),
    ...(q ? { q } : {}),
    sort: withholdingSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** UC-PAY-017 step 1: "Registrar constancia" is offered on a row that is not annulled (BR-PAY-005), for `isr_withholding.update`. */
export function certificateOffered(row: Pick<IsrWithholdingResponse, 'status'>, can: (permission: string) => boolean): boolean {
  return row.status !== 'ANULADA' && can('isr_withholding.update');
}

/** UC-PAY-020: "Pagar a SAT" on a month is offered to who holds `payment.prepare`, for a month with pending withholdings. */
export function monthPayable(month: Pick<IsrPendingMonth, 'count' | 'total'>, can: (permission: string) => boolean): boolean {
  return month.count > 0 && month.total > 0 && can('payment.prepare');
}

/** The payments to SAT list's state as the URL holds it (`?estado=&mes=&cuenta=&desde=&hasta=&q=&orden=&pagina=`). */
export interface SatListUrl {
  readonly estado?: string;
  readonly mes?: string;
  readonly cuenta?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface SatQuery {
  status?: SatPaymentStatus[];
  month?: string;
  bankAccountId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function satSortOf(orden: string | undefined): string {
  return (SAT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_SAT_SORT;
}

/**
 * The statuses the list filters by. With no `estado` in the URL a user who approves payments lands on "Por aprobar" (UC-PAY-018
 * step 2), unless they arrived for a month, a bank account, a search or dates; `estado=todos` is every status on purpose.
 */
export function satStatusFilterOf(url: SatListUrl, approver: boolean): SatPaymentStatus[] {
  if (url.estado === undefined || url.estado === '') {
    const arrived = !!(monthFilterOf(url.mes) || idFilterOf(url.cuenta) || paymentSearchOf(url.q) || url.desde || url.hasta);
    return approver && !arrived ? ['PENDIENTE_APROBACION'] : [];
  }
  const asked = new Set(url.estado.split(','));
  return PAYMENT_STATUSES.filter((status) => asked.has(status));
}

export function satListQuery(url: SatListUrl, approver: boolean, size: number): SatQuery {
  const status = satStatusFilterOf(url, approver);
  const month = monthFilterOf(url.mes);
  const bank = idFilterOf(url.cuenta);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = paymentSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(month ? { month } : {}),
    ...(bank ? { bankAccountId: bank } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: satSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The preparation page's header as it is filled, named like the API's fields. */
export interface SatDraft {
  readonly month: string;
  readonly bankAccountId: string;
  readonly paymentDate: string;
  readonly total: number;
  readonly count: number;
  readonly reference: string;
  readonly notes: string;
}

/** The body of UC-PAY-020: texts trimmed, an empty reference or notes left out, the only method written down. */
export function satBody(draft: SatDraft): SatPaymentRequest {
  const reference = draft.reference.trim();
  const notes = draft.notes.trim();
  return {
    month: draft.month,
    bankAccountId: draft.bankAccountId,
    paymentDate: draft.paymentDate,
    total: draft.total,
    count: draft.count,
    method: 'BANCASAT',
    ...(reference ? { reference } : {}),
    ...(notes ? { notes } : {})
  };
}

/** What a payment to SAT pays (BR-PAY-030): a month's ISR withholdings, or another tax (slice 14h). */
export type SatPaymentKind = SatPaymentResponse['kind'];
export const SAT_KINDS: readonly SatPaymentKind[] = ['ISR_RETENCIONES', 'IMPUESTO', 'DUCA'];

/** The preparation page's header for another tax (UC-PAY-020 A1), named like the API's fields. */
export interface SatTaxDraft {
  readonly taxType: string;
  readonly month: string;
  readonly bankAccountId: string;
  readonly paymentDate: string;
  readonly amount: number;
  /** The account chosen, or null for the type's own (BR-PAY-030). */
  readonly accountId: string | null;
  readonly reference: string;
  readonly notes: string;
}

/** The body of UC-PAY-020 A1: the kind `IMPUESTO`, texts trimmed, an empty reference, notes or account left out. */
export function satTaxBody(draft: SatTaxDraft): SatPaymentRequest {
  const reference = draft.reference.trim();
  const notes = draft.notes.trim();
  return {
    kind: 'IMPUESTO',
    taxType: draft.taxType,
    month: draft.month,
    bankAccountId: draft.bankAccountId,
    paymentDate: draft.paymentDate,
    amount: draft.amount,
    method: 'BANCASAT',
    ...(draft.accountId ? { accountId: draft.accountId } : {}),
    ...(reference ? { reference } : {}),
    ...(notes ? { notes } : {})
  };
}

/** The preparation page's header for a DUCA's payment (UC-PAY-020 A2), named like the API's fields. */
export interface SatDucaDraft {
  readonly ducaId: string;
  readonly bankAccountId: string;
  readonly paymentDate: string;
  readonly reference: string;
  readonly notes: string;
}

/** The body of UC-PAY-020 A2: the kind `DUCA`, no month and no amount (the DUCA's own), texts trimmed, an empty reference or notes left out. */
export function satDucaBody(draft: SatDucaDraft): SatPaymentRequest {
  const reference = draft.reference.trim();
  const notes = draft.notes.trim();
  return {
    kind: 'DUCA',
    ducaId: draft.ducaId,
    bankAccountId: draft.bankAccountId,
    paymentDate: draft.paymentDate,
    method: 'BANCASAT',
    ...(reference ? { reference } : {}),
    ...(notes ? { notes } : {})
  };
}

/** The month another tax is paid for by default: the month before [paymentDate]'s, never before January 2026 (BR-PAY-030). */
export function defaultTaxMonth(paymentDate: string): string {
  const year = Number(paymentDate.slice(0, 4));
  const month = Number(paymentDate.slice(5, 7));
  const previous = month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, '0')}`;
  return previous < '2026-01' ? '2026-01' : previous;
}

/** The earliest date the payment may take (UC-PAY-020 E3): 2026-01-01, or the latest withholding's date. */
export function minimumSatDate(withholdingDates: readonly string[]): string {
  return withholdingDates.reduce((latest, date) => (date > latest ? date : latest), FIRST_SAT_DATE);
}

/** The month a preparation page opens on: the one asked for when it still has withholdings, else the oldest pending month. */
export function chosenMonth(asked: string | null, months: readonly Pick<IsrPendingMonth, 'month'>[]): string | null {
  const available = months.map((item) => monthOf(item.month));
  if (asked && available.includes(asked)) return asked;
  return available.length > 0 ? [...available].sort()[0] : null;
}

/** Why the signed-in user may not decide or void a payment to SAT the page shows (BR-APR-002, BR-APR-007); the API decides. */
export interface SatActions {
  readonly approve: PaymentActionState;
  readonly reject: PaymentActionState;
  readonly void: PaymentActionState;
  /** "Completar referencia bancaria" (UC-PAY-024): shown on a posted payment for `payment_reference.update`. */
  readonly reference: boolean;
}

const HIDDEN: PaymentActionState = { show: false };

/**
 * UC-PAY-019 step 3: "Aprobar" and "Rechazar" on a pending payment for who holds `payment.approve`, disabled for its preparer
 * (the round's submitter, BR-APR-002); "Anular" on a posted one for `payment.void`, disabled for its preparer (BR-APR-007);
 * "Completar referencia bancaria" (or "Cambiar referencia") on a posted one for `payment_reference.update`.
 */
export function satActionsOf(
  payment: Pick<SatPaymentResponse, 'status' | 'round' | 'preparedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): SatActions {
  const preparer = payment.round.submittedBy ?? payment.preparedBy.id ?? null;
  const barred = me !== null && me === preparer ? ('PREPARER' as const) : null;
  const deciding = payment.status === 'PENDIENTE_APROBACION' && can('payment.approve');
  const posted = payment.status === 'CONTABILIZADO';
  return {
    approve: deciding ? { show: true, barred } : HIDDEN,
    reject: deciding ? { show: true, barred } : HIDDEN,
    void: posted && can('payment.void') ? { show: true, barred: me !== null && me === payment.preparedBy.id ? 'PREPARER' : null } : HIDDEN,
    reference: posted && can('payment_reference.update')
  };
}

/** The months of a month filter: from January 2026 (no withholding or payment is older) to the month of [today], newest first. */
export function monthChoices(today: string): SelectOption[] {
  const options: SelectOption[] = [];
  let year = Number(today.slice(0, 4));
  let month = Number(today.slice(5, 7));
  while (year > 2026 || (year === 2026 && month >= 1)) {
    const value = `${year}-${String(month).padStart(2, '0')}`;
    options.push({ value, label: monthText(value) });
    month -= 1;
    if (month === 0) {
      month = 12;
      year -= 1;
    }
  }
  return options;
}
