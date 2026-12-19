import type { SalaryAdvancePayroll, SalaryAdvanceRequest } from '@bba/api';
import { CHEQUE_PATTERN, REFERENCE_PATTERN } from '../payment-rules';

/** UC-PAY-071: the methods of a salary advance's payment, as the page's `?medio=` names them (the prototype's two buttons). */
export const SALARY_ADVANCE_METHODS: readonly SalaryAdvanceRequest['method'][] = ['CHEQUE', 'ACH', 'ELECTRONICO'];

/** UC-PAY-071: the discount date is at most a year after the advance's. */
export const MAX_DISCOUNT_DAYS = 365;

export const DEFAULT_PURPOSE = 'Anticipo extraordinario de sueldo';

/**
 * `?medio=cheque|transferencia` of payroll's "Emitir cheque" and "Registrar transferencia" (T-TRE, V338 L28066): a cheque, or the
 * interbank transfer (ACH) a transfer starts from; anything else leaves the cheque.
 */
export function methodOfMedium(medio: string | undefined): SalaryAdvanceRequest['method'] {
  return medio?.toLowerCase() === 'transferencia' ? 'ACH' : 'CHEQUE';
}

/** `desde=lotes` brings the way back to payroll's batches. */
export function fromBatches(desde: string | undefined): boolean {
  return desde === 'lotes';
}

/** The last day of the month of [iso] (`YYYY-MM-DD`): "Nómina de fin de mes". */
export function monthEnd(iso: string): string {
  const [year, month] = iso.split('-').map(Number);
  const last = new Date(Date.UTC(year, month, 0)).getUTCDate();
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}-${String(last).padStart(2, '0')}`;
}

/** The latest discount date UC-PAY-071 accepts for an advance dated [iso]. */
export function latestDiscount(iso: string): string {
  const [year, month, day] = iso.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day + MAX_DISCOUNT_DAYS));
  return date.toISOString().slice(0, 10);
}

/** A cheque's number is digits (BR-PAY-016); a transfer's reference may be left for UC-PAY-072. */
export function referenceProblem(method: string | null, reference: string): 'required' | 'format' | null {
  const text = reference.trim();
  if (method === 'CHEQUE') {
    if (text === '') return 'required';
    return CHEQUE_PATTERN.test(text) ? null : 'format';
  }
  return text === '' || REFERENCE_PATTERN.test(text) ? null : 'format';
}

export interface DraftSalaryAdvance {
  readonly employeeId: string;
  readonly branchId: string;
  readonly bankAccountId: string;
  readonly method: SalaryAdvanceRequest['method'];
  readonly reference: string;
  readonly advanceDate: string;
  readonly discountDate: string;
  readonly amount: number;
  readonly purpose: string;
}

/** The body of UC-PAY-071: an empty reference or purpose is left out (a transfer's reference comes later; the purpose defaults). */
export function salaryAdvanceBody(draft: DraftSalaryAdvance): SalaryAdvanceRequest {
  const reference = draft.reference.trim();
  const purpose = draft.purpose.trim();
  return {
    employeeId: draft.employeeId,
    branchId: draft.branchId,
    bankAccountId: draft.bankAccountId,
    method: draft.method,
    ...(reference === '' ? {} : { reference }),
    advanceDate: draft.advanceDate,
    discountDate: draft.discountDate,
    amount: draft.amount,
    ...(purpose === '' ? {} : { purpose })
  };
}

/** Payroll's state of a salary advance, as a status label key and tone (BR-PAY-054). */
export function payrollStateOf(
  payroll: Pick<SalaryAdvancePayroll, 'status' | 'decision'> | null | undefined
): { readonly key: string; readonly tone: 'neutral' | 'warning' | 'info' | 'success' } | null {
  if (!payroll) return null;
  switch (payroll.status) {
    case 'SIN_CONFIRMAR':
      return { key: 'purchasing.salaryAdvance.state.SIN_CONFIRMAR', tone: 'warning' };
    case 'PENDIENTE':
      return { key: 'purchasing.salaryAdvance.state.PENDIENTE', tone: 'neutral' };
    case 'EN_CORRIDA':
      return {
        key: payroll.decision === 'DIFERIR' ? 'purchasing.salaryAdvance.state.DIFERIDO' : 'purchasing.salaryAdvance.state.EN_CORRIDA',
        tone: 'info'
      };
    case 'DESCONTADO':
      return { key: 'purchasing.salaryAdvance.state.DESCONTADO', tone: 'success' };
    default:
      return null;
  }
}

/** UC-PAY-072: a posted ACH or electronic payment of a salary advance, until payroll counts it or its entry is matched. */
export function canCompleteReference(
  payment: { readonly status: string; readonly method: string; readonly advances: readonly { readonly kind?: string | null }[] },
  can: (permission: string) => boolean
): boolean {
  return (
    payment.status === 'CONTABILIZADO' &&
    (payment.method === 'ACH' || payment.method === 'ELECTRONICO') &&
    payment.advances.some((advance) => advance.kind === 'SUELDO') &&
    can('payment_reference.update')
  );
}

/**
 * The message of the reject and void confirmations (UC-PAY-063, UC-PAY-064): an ordinary advance goes back to waiting for its payment,
 * a salary advance is cancelled (BR-PAY-053).
 */
export function confirmMessageKey(
  action: 'reject' | 'void',
  payment: { readonly advances: readonly { readonly kind?: string | null }[] }
): string {
  const salary = payment.advances.some((advance) => advance.kind === 'SUELDO');
  return `purchasing.employeePaymentPage.confirm.${action}.${salary ? 'messageSalary' : 'message'}`;
}
