import type { StatusTone } from '@bba/ui';

/** A payroll run's kinds (BR-PRL-030, BR-PRL-036) and states; `PAGADA` is slice 20e's payment. */
export const RUN_KINDS = ['ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14'] as const;
export type RunKind = (typeof RUN_KINDS)[number];

export const RUN_STATUSES = ['BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA', 'ANULADA', 'DESCARTADA'] as const;
export type RunStatus = (typeof RUN_STATUSES)[number];

export const RUN_STATUS_TONE: Readonly<Record<RunStatus, StatusTone>> = {
  BORRADOR: 'info',
  EN_APROBACION: 'warning',
  APROBADA: 'success',
  PAGADA: 'success',
  ANULADA: 'danger',
  DESCARTADA: 'neutral'
};

/** The kinds a person prepares from the screen (the aguinaldo and Bono 14 come with slice 20h). */
export const PREPARABLE_KINDS = ['ORDINARIA', 'COMPLEMENTARIA'] as const;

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
