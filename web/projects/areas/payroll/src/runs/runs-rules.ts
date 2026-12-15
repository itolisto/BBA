import type { StatusTone } from '@bba/ui';

/** A payroll run's kinds (BR-PRL-030, BR-PRL-036) and states; `PAGADA` is slice 20e's payment. */
export const RUN_KINDS = ['ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14'] as const;
export type RunKind = (typeof RUN_KINDS)[number];

export const RUN_STATUSES = ['BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA', 'DESCARTADA'] as const;
export type RunStatus = (typeof RUN_STATUSES)[number];

export const RUN_STATUS_TONE: Readonly<Record<RunStatus, StatusTone>> = {
  BORRADOR: 'info',
  EN_REVISION: 'warning',
  VALIDADA: 'warning',
  APROBADA: 'success',
  CERRADA: 'success',
  PAGADA: 'success',
  ANULADA: 'danger',
  DESCARTADA: 'neutral'
};

/** The step a person takes on a run in each status of its flow (UC-PRL-048, UC-PRL-022, UC-PRL-049, UC-PRL-026). */
export type RunStep = 'review' | 'approve' | 'close' | 'pay';

/** Each step, the status a run waits in for it and the permission it takes. */
const STEPS: readonly { step: RunStep; status: RunStatus; permission: string }[] = [
  { step: 'review', status: 'EN_REVISION', permission: 'payroll.review' },
  { step: 'approve', status: 'VALIDADA', permission: 'payroll.approve' },
  { step: 'close', status: 'APROBADA', permission: 'payroll.close' },
  { step: 'pay', status: 'CERRADA', permission: 'payroll.pay' }
];
export const RUN_STEPS: readonly RunStep[] = STEPS.map((entry) => entry.step);
export const STEP_STATUS = Object.fromEntries(STEPS.map((entry) => [entry.step, entry.status])) as Readonly<Record<RunStep, RunStatus>>;
export const STEP_PERMISSION = Object.fromEntries(STEPS.map((entry) => [entry.step, entry.permission])) as Readonly<
  Record<RunStep, string>
>;

/** The step whose holder returns a run to its draft: the reviewer from `EN_REVISION`, the approver from `VALIDADA` (UC-PRL-023). */
export function returnStep(status: string): RunStep | null {
  if (status === STEP_STATUS.review) return 'review';
  if (status === STEP_STATUS.approve) return 'approve';
  return null;
}

/** The four people of a run's flow, by user id (the independence rules' inputs, BR-PRL-030, BR-PRL-040). */
export interface RunPeople {
  readonly preparedBy?: string | null;
  readonly reviewedBy?: string | null;
  readonly approvedBy?: string | null;
  readonly closedBy?: string | null;
}

/**
 * Whether [userId] is barred from taking [step] by the run's own people: a hint to leave a person's tray free of rows the API would
 * refuse (the preparer reviews nothing, the reviewer does not approve, the closer is neither the preparer nor the approver, the payer
 * is none of the four). The API decides (`APR_SEGREGATION_OF_DUTIES`, `PRL_CLOSER_NOT_INDEPENDENT`, `PRL_PAYER_NOT_INDEPENDENT`).
 */
export function barredFrom(step: RunStep, run: RunPeople, userId: string | null | undefined): boolean {
  if (!userId) return false;
  const is = (id: string | null | undefined) => id === userId;
  switch (step) {
    case 'review':
      return is(run.preparedBy);
    case 'approve':
      return is(run.preparedBy) || is(run.reviewedBy);
    case 'close':
      return is(run.preparedBy) || is(run.approvedBy);
    case 'pay':
      return is(run.preparedBy) || is(run.reviewedBy) || is(run.approvedBy) || is(run.closedBy);
  }
}

/** The steps of the flow whose permission [can] answers for, in the order of the flow. */
export function stepsOf(can: (code: string) => boolean): RunStep[] {
  return RUN_STEPS.filter((step) => can(STEP_PERMISSION[step]));
}

/** Whether an unpaid, closed or approved run can still be voided (UC-PRL-025). */
export function isVoidable(status: string): boolean {
  return status === 'APROBADA' || status === 'CERRADA';
}

/** Whether the run has its entry PL: from its close on (BR-PRL-031). */
export function hasEntry(status: string): boolean {
  return status === 'CERRADA' || status === 'PAGADA';
}

/** Whether somebody of the run is paid by transfer, so that it has a bank file (UC-PRL-027). */
export function hasTransfer(employees: readonly { paymentMethod: string; net: number }[]): boolean {
  return employees.some((employee) => employee.paymentMethod === 'TRANSFERENCIA' && employee.net > 0);
}

/** The kinds a person prepares from the screen (BR-PRL-036: the aguinaldo and Bono 14 come with slice 20h). */
export const PREPARABLE_KINDS = RUN_KINDS;

/** The parts of an aguinaldo a run pays (BR-PRL-036): the whole one by default, or a half for the employees chosen. */
export const AGUINALDO_PARTS = ['FULL', 'FIRST_HALF', 'SECOND_HALF'] as const;
export type AguinaldoPart = (typeof AGUINALDO_PARTS)[number];

/** Whether a part of the aguinaldo is paid to the employees chosen (a half) rather than to everyone not yet paid. */
export function isHalf(part: string | null | undefined): boolean {
  return part === 'FIRST_HALF' || part === 'SECOND_HALF';
}

/**
 * Whether a validated period (`kind`, `YYYY-MM`) can carry a benefit run of [kind]: the period that closes the benefit's year, the
 * last of November for the aguinaldo and the last of June for Bono 14 (BR-PRL-036). Every other kind takes any period.
 */
export function periodSuits(kind: string | null, periodKind: string, month: string): boolean {
  if (kind !== 'AGUINALDO' && kind !== 'BONO14') return true;
  return periodKind !== 'Q1' && month.endsWith(kind === 'AGUINALDO' ? '-11' : '-06');
}

/** The concepts of a run's lines, in the order the API answers them (BR-PRL-026), by the side of the pay slip they sit on. */
export const EARNING_CONCEPTS = [
  'SALARIO',
  'AUSENCIA',
  'RELEVO_ORDINARIO',
  'HORAS_EXTRA',
  'HORAS_DOBLES',
  'VACACION',
  'BONIFICACION',
  'AGUINALDO_PAGO',
  'BONO14_PAGO',
  'AJUSTE'
] as const;
export const DEDUCTION_CONCEPTS = ['IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA'] as const;
export const EMPLOYER_CONCEPTS = ['IGSS_PATRONAL', 'INTECAP', 'IRTRA'] as const;
export const PROVISION_CONCEPTS = ['PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION'] as const;

export type ConceptSide = 'earning' | 'deduction' | 'employer' | 'provision';

export function sideOf(concept: string): ConceptSide {
  if ((DEDUCTION_CONCEPTS as readonly string[]).includes(concept)) return 'deduction';
  if ((EMPLOYER_CONCEPTS as readonly string[]).includes(concept)) return 'employer';
  if ((PROVISION_CONCEPTS as readonly string[]).includes(concept)) return 'provision';
  return 'earning';
}

/** Concepts whose quantity is days (thousandths) rather than hours, for the text beside the amount. */
const DAY_CONCEPTS: readonly string[] = ['AUSENCIA', 'VACACION'];

export function quantityUnit(concept: string): 'days' | 'hours' {
  return DAY_CONCEPTS.includes(concept) ? 'days' : 'hours';
}

/** Whether the draft can still be changed by its preparer: only a `BORRADOR` is recomputed, sent or discarded (BR-PRL-030). */
export function isDraft(status: string): boolean {
  return status === 'BORRADOR';
}

/** The `YYYY-MM` of a month as "mes año" for a heading, from the API's text. */
export function monthParts(month: string): { year: string; month: string } {
  const [year, mm] = month.split('-');
  return { year, month: mm };
}

/** A cheque's number: one to twenty digits (UC-PRL-026); the API checks it again. */
export const CHEQUE_NUMBER = /^\d{1,20}$/;
/** The transfer's bank reference: 3 to 40 characters (UC-PRL-026). */
export const REFERENCE_LIMITS = { min: 3, max: 40 } as const;

/** Who a run pays by transfer and by cheque, from each employee's method and net (an employee with a net of 0 is paid by neither). */
export function paymentSplit(employees: readonly { paymentMethod: string; net: number }[]): {
  transfer: number;
  cheques: number;
  transferTotal: number;
  chequeTotal: number;
} {
  const paid = employees.filter((employee) => employee.net > 0);
  const cheques = paid.filter((employee) => employee.paymentMethod === 'CHEQUE');
  const transfers = paid.filter((employee) => employee.paymentMethod !== 'CHEQUE');
  return {
    transfer: transfers.length,
    cheques: cheques.length,
    transferTotal: transfers.reduce((sum, employee) => sum + employee.net, 0),
    chequeTotal: cheques.reduce((sum, employee) => sum + employee.net, 0)
  };
}
