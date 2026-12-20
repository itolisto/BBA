import type { AssociationLoanPaymentRow, AssociationLoanResponse, AssociationRemainingPlanResponse } from '@bba/api';

/** What a loan's collections need: the codes of UC-ASO-069..073, held in the demo association by Operations, Treasury and Finance. */
export const PAYMENT_CREATE = 'association_payment.create';
export const PAYMENT_VOID = 'association_payment.void';
export const EXCEPTION_CREATE = 'association_exception.create';
export const EXCEPTION_APPROVE = 'association_exception.approve';
export const EXCEPTION_APPROVE_UNLIMITED = 'association_exception.approve_unlimited';

export const PAYMENT_KINDS = ['CUOTA', 'RECUPERACION', 'ABONO_CAPITAL'] as const;
export type PaymentKind = (typeof PAYMENT_KINDS)[number];

export const EXCEPTION_REASONS = ['EMERGENCIA_FAMILIAR', 'SUSPENSION_O_ACCIDENTE', 'FALLECIMIENTO_FAMILIAR', 'OTRA'] as const;
export const EXCEPTION_STATUSES = ['PENDIENTE', 'AUTORIZADA', 'RECHAZADA', 'REVOCADA'] as const;
export type ExceptionStatus = (typeof EXCEPTION_STATUSES)[number];

/** The status tone of an exception and of a payment (listed in the design system's status tone table, `components.md`). */
export const EXCEPTION_TONE: Record<ExceptionStatus, 'warning' | 'success' | 'danger' | 'neutral'> = {
  PENDIENTE: 'warning',
  AUTORIZADA: 'success',
  RECHAZADA: 'danger',
  REVOCADA: 'neutral'
};
export const PAYMENT_TONE: Record<'REGISTRADO' | 'ANULADO', 'success' | 'neutral'> = { REGISTRADO: 'success', ANULADO: 'neutral' };

/** The longest texts the API keeps: a payment's reference and reasons, an exception's request, decision and revocation. */
export const PAYMENT_REFERENCE_MAX = 80;
export const PAYMENT_REASON_MAX = 300;
export const PAYMENT_VOID_REASON_MAX = 200;
export const EXCEPTION_REFERENCE_MAX = 90;
export const EXCEPTION_DECISION_MAX = 120;
export const EXCEPTION_REVOKE_MAX = 300;

/** Whether the status of an exception is "open": one that still holds the loan's next instalment (BR-ASO-028). */
export const isOpenException = (status: string): boolean => status === 'PENDIENTE' || status === 'AUTORIZADA';

/** Why a loan takes no new payment or exception from the screen, or null when it does (BR-ASO-022, BR-ASO-028). */
export type CollectionBlock = 'STATUS' | 'OPEN_LOT' | 'OPEN_EXCEPTION';

/** The contract's status enum lists the credit's stages only; a live loan's `VIGENTE` and `PAGADO` come as plain text (UC-ASO-042). */
export const loanStatusIs = (loan: { readonly status: string }, ...wanted: string[]): boolean => wanted.includes(loan.status);

export function collectionBlock(
  loan: Pick<AssociationLoanResponse, 'openLot' | 'exceptions'> & { readonly status: string }
): CollectionBlock | null {
  if (!loanStatusIs(loan, 'VIGENTE')) return 'STATUS';
  if (loan.openLot) return 'OPEN_LOT';
  if ((loan.exceptions ?? []).some((exception) => isOpenException(exception.status))) return 'OPEN_EXCEPTION';
  return null;
}

/** The version of a payment row for the void's `If-Match`, when the answer carries it; else the call goes without it. */
export const paymentVersion = (payment: AssociationLoanPaymentRow): number | null => (payment as { version?: number }).version ?? null;

/** The payment a void may reach: the loan's newest live one, when it is not a lot's (BR-ASO-023; the server checks the rest). */
export function lastManualPayment(payments: readonly AssociationLoanPaymentRow[] | null | undefined): AssociationLoanPaymentRow | null {
  const newest = (payments ?? []).find((payment) => payment.status === 'REGISTRADO');
  return newest && newest.kind !== 'LOTE' ? newest : null;
}

/** Why a payment's void is shown disabled: the recorder never voids it (BR-APR-007), nor does a settled loan's last payment. */
export function voidBlock(
  payment: Pick<AssociationLoanPaymentRow, 'createdBy'>,
  loan: { readonly status: string },
  me: string | null
): 'RECORDER' | 'LOAN_PAID' | null {
  if (loanStatusIs(loan, 'PAGADO')) return 'LOAN_PAID';
  return me !== null && payment.createdBy === me ? 'RECORDER' : null;
}

/** The next instalment the live plan still collects: its number, date and amount, or null once all are taken. */
export function nextInstalment(
  plan: Pick<AssociationRemainingPlanResponse, 'instalments'> | null
): { number: number; dueOn: string; payment: number } | null {
  const next = plan?.instalments.find((instalment) => instalment.status !== 'TAKEN');
  return next ? { number: next.number, dueOn: next.dueOn, payment: next.payment } : null;
}

/** A regular instalment below the planned amount needs a reason (UC-ASO-069, BR-ASO-022); the server decides, the form only asks. */
export const needsReason = (kind: string | null, amount: number | null, planned: number | null): boolean =>
  kind === 'CUOTA' && amount !== null && planned !== null && amount < planned;

/** Whether the caller holds a code that decides exceptions; which route is theirs is the server's (UC-ASO-072). */
export const mayDecideExceptions = (can: (code: string) => boolean): boolean => can(EXCEPTION_APPROVE) || can(EXCEPTION_APPROVE_UNLIMITED);
