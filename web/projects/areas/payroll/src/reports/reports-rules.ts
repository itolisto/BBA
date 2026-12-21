import type { StatusTone } from '@bba/ui';

/** The permission of Gerencia's payment control (UC-PRL-094, BR-PRL-063): it names every employee with their net, so `payroll.read` does not imply it. */
const PAYMENT_CONTROL_NEEDS = { permission: 'payroll.payment_control' } as const;
const READ_NEEDS = { permission: 'payroll.read' } as const;
export const PAYMENT_CONTROL_PERMISSION: string = PAYMENT_CONTROL_NEEDS.permission;

/** The reports a person may open: payment control needs its own code, every other one `payroll.read` (decided by the code, never by a profile). */
export function kindsFor(can: (code: string) => boolean): ReportKind[] {
  return REPORT_KINDS.filter((kind) => can(kind === 'PAYMENT_CONTROL' ? PAYMENT_CONTROL_PERMISSION : READ_NEEDS.permission));
}

/**
 * The reports of slice 20g: the salary book (UC-PRL-033), the month's IGSS payroll (UC-PRL-034), the ISR withheld in a month
 * (UC-PRL-035) and an employee's yearly certificate (UC-PRL-044); T-PRL P4 adds the provisions (UC-PRL-064), the benefit balances
 * (UC-PRL-065) and payroll's event log (UC-PRL-066), each a component of its own; the loans of every employee (UC-PRL-055), the advance ledger of a month (UC-PRL-084,
 * RUN-2) and Gerencia's payment control of a run (UC-PRL-094, RUN-5) join them.
 */
export const REPORT_KINDS = [
  'SALARY_BOOK',
  'IGSS',
  'ISR',
  'CERTIFICATE',
  'PROVISIONS',
  'BENEFITS',
  'EVENTS',
  'LOANS',
  'ADVANCES',
  'PAYMENT_CONTROL'
] as const;
export type ReportKind = (typeof REPORT_KINDS)[number];

/** The reports T-PRL P3 and P4 added: they own their filters and their requests. */
export const INSIGHT_KINDS: readonly ReportKind[] = ['PROVISIONS', 'BENEFITS', 'EVENTS', 'LOANS', 'ADVANCES', 'PAYMENT_CONTROL'];

export function isInsight(kind: string | null | undefined): boolean {
  return (INSIGHT_KINDS as readonly string[]).includes(kind ?? '');
}

/** The dimensions the provisions report may be grouped by (UC-PRL-064). */
export const PROVISION_GROUPS = ['BRANCH', 'COST_CENTRE', 'BUSINESS_LINE'] as const;

/** The last [count] years up to [today]'s (an ISO date), newest first, as text. */
export function yearChoices(today: string, count = 6): string[] {
  const year = Number(today.slice(0, 4));
  return Array.from({ length: count }, (_, back) => String(year - back));
}

/** The entity types payroll's event log may be narrowed to (UC-PRL-066): the benefit accounts' two and the runs' main ones. */
export const EVENT_ENTITIES = [
  'payroll_benefit_opening',
  'payroll_benefit_application',
  'payroll_run',
  'payroll_employee',
  'payroll_pay_change',
  'payroll_staff_document',
  'payroll_payment'
] as const;

/** The orders the loans report may be read in (UC-PRL-055): newest first, the largest balance first, by employee code. */
export const LOAN_SORTS = ['-createdAt', '-balance', 'employeeCode'] as const;

/** The month the advance ledger takes (UC-PRL-084): `YYYY-MM`, the pattern the endpoint accepts. */
export function isLedgerMonth(month: string | null | undefined): month is string {
  return /^[0-9]{4}-(0[1-9]|1[0-2])$/.test(month ?? '');
}

/** The ledger's reconciliation (UC-PRL-084, BR-PRL-056): payroll's balance of an account against what the books hold on it. */
export const RECONCILIATION_TONE: Readonly<Record<'RECONCILED' | 'DIFFERENCE', StatusTone>> = {
  RECONCILED: 'success',
  DIFFERENCE: 'danger'
};

export function reconciliationState(reconciled: boolean): 'RECONCILED' | 'DIFFERENCE' {
  return reconciled ? 'RECONCILED' : 'DIFFERENCE';
}

/** The payment-control report's `state` (UC-PRL-094), in the order of the table there. */
export const PAYMENT_STATES = [
  'PENDING_AUTHORISATION',
  'NO_DISBURSEMENT',
  'PENDING_LOT',
  'PENDING_PAYMENT',
  'PARTIAL_PAYMENT',
  'PAID',
  'DIFFERENCE',
  'VOIDED'
] as const;
export type PaymentState = (typeof PAYMENT_STATES)[number];

/** A run's state tag: a defect (a lot missing) or a difference is danger, a payment on its way warning, paid success. */
export const PAYMENT_STATE_TONE: Readonly<Record<PaymentState, StatusTone>> = {
  PENDING_AUTHORISATION: 'neutral',
  NO_DISBURSEMENT: 'neutral',
  PENDING_LOT: 'danger',
  PENDING_PAYMENT: 'warning',
  PARTIAL_PAYMENT: 'warning',
  PAID: 'success',
  DIFFERENCE: 'danger',
  VOIDED: 'neutral'
};

/** One employee's mark in the payment-control table. */
export type EmployeeMark = 'HELD' | 'DIFFERENCE' | 'RECONCILED' | 'OPEN';

export const EMPLOYEE_MARK_TONE: Readonly<Record<EmployeeMark, StatusTone>> = {
  HELD: 'warning',
  DIFFERENCE: 'danger',
  RECONCILED: 'success',
  OPEN: 'neutral'
};

/**
 * What the row says in words beside its figures (never colour alone): a held case explains a difference until it is released; a
 * lot net that is not the authorised one is a difference (UC-PRL-094's comparison skips a held employee); what is authorised and
 * posted to the cent is reconciled; the rest is still to pay.
 */
export function employeeMark(row: { authorised: number; batched?: number | null; difference: number }, held: boolean): EmployeeMark {
  if (held) return 'HELD';
  if (row.batched !== null && row.batched !== undefined && row.batched !== row.authorised) return 'DIFFERENCE';
  return row.difference === 0 ? 'RECONCILED' : 'OPEN';
}

/** The run's label in the picker: its number, the period and the status ("NOM-2026-000123 · 01/12/2026 - 31/12/2026"). */
export function runChoice(run: { number: string; periodStart: string; periodEnd: string }, date: (iso: string) => string): string {
  return `${run.number} · ${date(run.periodStart)} - ${date(run.periodEnd)}`;
}
