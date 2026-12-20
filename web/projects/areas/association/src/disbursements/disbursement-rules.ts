import type { DisbursementOrder, LoanDisbursementResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** The three ways a loan is paid out (UC-ASO-053, BR-PAY-042's methods). */
export const DISBURSEMENT_METHODS = ['CHEQUE', 'ACH', 'ELECTRONICO'] as const;
export type DisbursementMethod = (typeof DISBURSEMENT_METHODS)[number];

/** The sorts the orders list accepts (UC-ASO-052); the default is the newest order first. */
export const ORDER_SORTS = [
  'releasedAt',
  '-releasedAt',
  'orderNumber',
  '-orderNumber',
  'amount',
  '-amount',
  'disbursedOn',
  '-disbursedOn',
  'memberName',
  '-memberName'
] as const;
export const DEFAULT_ORDER_SORT = '-releasedAt';

/** The lists of the page: the orders waiting (UC-ASO-052) and the loans already disbursed (UC-ASO-042, `VIGENTE`). */
export const DISBURSEMENT_VIEWS = ['ordenes', 'desembolsados'] as const;
export type DisbursementView = (typeof DISBURSEMENT_VIEWS)[number];
export const viewOf = (value: string | null | undefined): DisbursementView =>
  (DISBURSEMENT_VIEWS as readonly string[]).includes(value ?? '') ? (value as DisbursementView) : 'ordenes';

/** What the member's bank details are worth to a transfer now (UC-ASO-052, BR-ASO-004, BR-ASO-021). */
export type PayeeState = 'NONE' | 'UNVERIFIED' | 'CHANGED' | 'READY';

/** The tones of the payee's state tag (components.md, "Status tone table"). */
export const PAYEE_TONE: Record<PayeeState, StatusTone> = { NONE: 'neutral', UNVERIFIED: 'warning', CHANGED: 'danger', READY: 'success' };

/**
 * The state of an order's payee: no bank details; details changed since the release (a transfer needs a new release); details not
 * verified by another person; or verified and still the order's. A cheque pays the order in every state.
 */
export function payeeState(payee: DisbursementOrder['payee'] | undefined): PayeeState {
  if (!payee) return 'NONE';
  if (payee.changedSinceOrder) return 'CHANGED';
  if (!payee.verified) return 'UNVERIFIED';
  return 'READY';
}

/** A method the order cannot use now, with the reason in words; `null` for a method it can. */
export function methodRefusal(method: DisbursementMethod, state: PayeeState): PayeeState | null {
  return method === 'CHEQUE' || state === 'READY' ? null : state;
}

/** The methods the order allows now: a cheque always, a transfer only while the details are verified and unchanged. */
export const allowedMethods = (state: PayeeState): DisbursementMethod[] =>
  DISBURSEMENT_METHODS.filter((method) => methodRefusal(method, state) === null);

/** Why a reference is refused before it is sent: a cheque's 1 to 20 digits, a transfer's 3 to 40 characters (BR-PAY-016). */
export type ReferenceError = 'REQUIRED' | 'CHEQUE_FORMAT' | 'TRANSFER_LENGTH';

export function referenceError(method: DisbursementMethod, reference: string): ReferenceError | null {
  const text = reference.trim();
  if (text === '') return 'REQUIRED';
  if (method === 'CHEQUE') return /^\d{1,20}$/.test(text) ? null : 'CHEQUE_FORMAT';
  return text.length >= 3 && text.length <= 40 ? null : 'TRANSFER_LENGTH';
}

/** The longest reason of a void (UC-ASO-054); one line, as the API keeps it. */
export const VOID_REASON_MAX = 200;

/** The void is open until a payment is applied (UC-ASO-054, `ASO_DISBURSEMENT_HAS_PAYMENTS`); the server still decides. */
export const mayVoid = (disbursement: Pick<LoanDisbursementResponse, 'status' | 'paymentsApplied'>): boolean =>
  disbursement.status === 'REGISTRADO' && disbursement.paymentsApplied === 0;
