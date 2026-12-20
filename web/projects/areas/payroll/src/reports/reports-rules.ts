import type { StatusTone } from '@bba/ui';

/**
 * The reports of slice 20g: the salary book (UC-PRL-033), the month's IGSS payroll (UC-PRL-034), the ISR withheld in a month
 * (UC-PRL-035) and an employee's yearly certificate (UC-PRL-044); T-PRL P4 adds the provisions (UC-PRL-064), the benefit balances
 * (UC-PRL-065) and payroll's event log (UC-PRL-066), each a component of its own; the loans of every employee (UC-PRL-055) and the advance ledger of a month (UC-PRL-084,
 * RUN-2) join them.
 */
export const REPORT_KINDS = ['SALARY_BOOK', 'IGSS', 'ISR', 'CERTIFICATE', 'PROVISIONS', 'BENEFITS', 'EVENTS', 'LOANS', 'ADVANCES'] as const;
export type ReportKind = (typeof REPORT_KINDS)[number];

/** The reports T-PRL P3 and P4 added: they own their filters and their requests. */
export const INSIGHT_KINDS: readonly ReportKind[] = ['PROVISIONS', 'BENEFITS', 'EVENTS', 'LOANS', 'ADVANCES'];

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
