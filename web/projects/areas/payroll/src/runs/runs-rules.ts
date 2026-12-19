import type { StatusTone } from '@bba/ui';

/**
 * A payroll run's kinds (BR-PRL-030, BR-PRL-036) and states; `PAGADA` is slice 20e's payment. An `ANTICIPO` (T-PRL P2, BR-PRL-021) is the
 * fortnight's advance of the files paid in two halves: it ends at `APROBADA` and is paid from there. Since RUN-1 (V338:Q5) no run is
 * closed: the approval opens its payment lots, and `CERRADA` remains only for the runs closed before (and the runs of net 0).
 */
export const RUN_KINDS = ['ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14', 'ANTICIPO'] as const;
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

/** The step a person takes on a run in each status of its flow (UC-PRL-048, UC-PRL-022, UC-PRL-026). */
export type RunStep = 'review' | 'approve' | 'pay';

/** Each step, the status a run waits in for it and the permission it takes. */
const STEPS: readonly { step: RunStep; status: RunStatus; permission: string }[] = [
  { step: 'review', status: 'EN_REVISION', permission: 'payroll.review' },
  { step: 'approve', status: 'VALIDADA', permission: 'payroll.approve' },
  { step: 'pay', status: 'APROBADA', permission: 'payroll.pay' }
];
export const RUN_STEPS: readonly RunStep[] = STEPS.map((entry) => entry.step);
export const STEP_STATUS = Object.fromEntries(STEPS.map((entry) => [entry.step, entry.status])) as Readonly<Record<RunStep, RunStatus>>;
/** The statuses of the runs a tray lists: the payer's also holds the runs closed before the lots (UC-PRL-050). */
export const STEP_STATUSES: Readonly<Record<RunStep, readonly RunStatus[]>> = {
  review: ['EN_REVISION'],
  approve: ['VALIDADA'],
  pay: ['APROBADA', 'CERRADA']
};
export const STEP_PERMISSION = Object.fromEntries(STEPS.map((entry) => [entry.step, entry.permission])) as Readonly<
  Record<RunStep, string>
>;

/**
 * The step whose holder returns a run to its draft: the reviewer from `EN_REVISION`, the approver from `VALIDADA` and from `APROBADA`
 * (a return of an approved run drops its lots to pay; the server bars whoever acted in the run and refuses once a lot is paid, UC-PRL-023).
 */
export function returnStep(status: string): RunStep | null {
  if (status === STEP_STATUS.review) return 'review';
  if (status === STEP_STATUS.approve || status === 'APROBADA') return 'approve';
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
 * refuse (the preparer reviews nothing, the reviewer does not approve, the payer is none of the run's people and makers). The API
 * decides (`APR_SEGREGATION_OF_DUTIES`, `PRL_PAYER_NOT_INDEPENDENT`).
 */
export function barredFrom(step: RunStep, run: RunPeople, userId: string | null | undefined): boolean {
  if (!userId) return false;
  const is = (id: string | null | undefined) => id === userId;
  switch (step) {
    case 'review':
      return is(run.preparedBy);
    case 'approve':
      return is(run.preparedBy) || is(run.reviewedBy);
    case 'pay':
      return is(run.preparedBy) || is(run.reviewedBy) || is(run.approvedBy) || is(run.closedBy);
  }
}

/** The steps of the flow whose permission [can] answers for, in the order of the flow. */
export function stepsOf(can: (code: string) => boolean): RunStep[] {
  return RUN_STEPS.filter((step) => can(STEP_PERMISSION[step]));
}

/** Whether the run is the fortnight's advance (T-PRL P2): no entry PL, paid whole by one transfer from `APROBADA`. */
export function isAdvance(kind: string | null | undefined): boolean {
  return kind === 'ANTICIPO';
}

/**
 * Whether a run built before the lots waits for its one payment: a `CERRADA` one, or an `APROBADA` advance with no lot (UC-PRL-026,
 * UC-PRL-050). A run with lots is paid lot by lot (`isPayableLot`).
 */
export function isPayable(run: { status: string; kind: string; lots?: readonly unknown[] }): boolean {
  if ((run.lots?.length ?? 0) > 0) return false;
  return run.status === 'CERRADA' || (run.status === 'APROBADA' && isAdvance(run.kind));
}

/** The lot statuses (BR-PRL-051) and their tones. */
export const LOT_STATUSES = ['POR_PAGAR', 'PAGADO', 'ANULADO'] as const;
export type LotStatus = (typeof LOT_STATUSES)[number];
export const LOT_STATUS_TONE: Readonly<Record<LotStatus, StatusTone>> = {
  POR_PAGAR: 'warning',
  PAGADO: 'success',
  ANULADO: 'danger'
};

/** Whether a lot waits for its payment: an unpaid one of an `APROBADA` run with an amount to pay (UC-PRL-026). */
export function isPayableLot(lot: { status: string; amount: number }): boolean {
  return lot.status === 'POR_PAGAR' && lot.amount > 0;
}

/** Whether a lot is paid, so that it has its bank file, its pay slips and a payment to void (UC-PRL-027, UC-PRL-028, UC-PRL-029). */
export function isPaidLot(lot: { status: string; amount: number }): boolean {
  return lot.status === 'PAGADO' && lot.amount > 0;
}

/** Whether Gerencia may hold an employee out of the run: it is reviewed and waits for the approval (UC-PRL-075). */
export function canHold(run: { status: string }, can: (code: string) => boolean): boolean {
  return run.status === 'VALIDADA' && can(STEP_PERMISSION.approve);
}

/**
 * Each employee's method as the payment reads it: an advance is paid whole by one transfer, whatever the file's method (UC-PRL-026,
 * T-PRL P2: a body with cheques is `PRL_CHEQUES_MISMATCH`).
 */
export function payMethods<T extends { paymentMethod: string; net: number }>(run: { kind: string; employees: readonly T[] }): T[] {
  return run.employees.map((employee) => (isAdvance(run.kind) ? { ...employee, paymentMethod: 'TRANSFERENCIA' } : employee));
}

/** The pay frequencies a `MES` period can settle: the plain month, or the settlement of the files advanced in `Q1` (BR-PRL-021). */
export const MONTH_FREQUENCIES = ['MENSUAL', 'MENSUAL_ANTICIPO'] as const;

/**
 * The frequency of a run on a period of [periodKind]: a `Q1` advance is `MENSUAL_ANTICIPO` and any other kind on a fortnight is
 * `QUINCENAL`; on a month it is the one chosen, `MENSUAL` by default (UC-PRL-017).
 */
export function runFrequency(kind: string | null, periodKind: string, chosen: string | null | undefined): string {
  if (isAdvance(kind)) return 'MENSUAL_ANTICIPO';
  if (periodKind !== 'MES') return 'QUINCENAL';
  return chosen === 'MENSUAL_ANTICIPO' ? 'MENSUAL_ANTICIPO' : 'MENSUAL';
}

/**
 * Whether a period can carry a run of [kind]: an advance takes the month's first fortnight in any state (it reads no novelty, BR-PRL-021);
 * every other kind needs the period validated (BR-PRL-030).
 */
export function periodTakes(kind: string | null, period: { kind: string; noveltyStatus: string }): boolean {
  return isAdvance(kind) ? period.kind === 'Q1' : period.noveltyStatus === 'VALIDADO';
}

/** The entry preview's lines of one business line and cost centre, with their debits and credits (BR-PRL-041: each pair nets to 0). */
export interface PairGroup<T> {
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly debit: number;
  readonly credit: number;
  readonly lines: T[];
}

/**
 * The preview's lines grouped by pair of business line and cost centre in the order the pairs first appear (the API sorts them), a
 * line with neither dimension (the bank-side roles) in the pair of `null`s.
 */
export function groupByPair<T extends { costCenterId?: string | null; businessLineId?: string | null; debit: number; credit: number }>(
  lines: readonly T[]
): PairGroup<T>[] {
  const groups = new Map<
    string,
    { costCenterId: string | null; businessLineId: string | null; debit: number; credit: number; lines: T[] }
  >();
  for (const line of lines) {
    const costCenterId = line.costCenterId ?? null;
    const businessLineId = line.businessLineId ?? null;
    const key = `${costCenterId}|${businessLineId}`;
    const group = groups.get(key) ?? { costCenterId, businessLineId, debit: 0, credit: 0, lines: [] };
    group.debit += line.debit;
    group.credit += line.credit;
    group.lines.push(line);
    groups.set(key, group);
  }
  return [...groups.values()];
}

/** Whether an approved or closed-before run can still be voided (UC-PRL-025; the API refuses one with a paid lot or a live case). */
export function isVoidable(status: string): boolean {
  return status === 'APROBADA' || status === 'CERRADA';
}

/** Whether the run holds its own entry PL: a run closed before the lots, or of net 0 (BR-PRL-031). */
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
  'COMISION',
  'BONO_EXTRA',
  'INCENTIVO_PRODUCTIVIDAD',
  'AGUINALDO_PAGO',
  'BONO14_PAGO',
  // T-PRL P4 (UC-PRL-017, BR-PRL-050): a paid cash application an aguinaldo or Bono 14 run nets, a negative line of the gross.
  'APLICACION_NETEADA',
  'AJUSTE',
  'ANTICIPO'
] as const;
/** T-PRL P3 adds the loan's instalment and the association fee: positive deductions (BR-PRL-046), so a pay slip shows them on the employee's side. */
export const DEDUCTION_CONCEPTS = ['IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION'] as const;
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
