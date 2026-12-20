import type { StatusTone } from '@bba/ui';
import { STEP_PERMISSION } from '../runs/runs-rules';

/** The accountant's code answers a case; Gerencia's releases it, sends it back or takes a mark back (the run's review and approval steps). */
const ANSWER = STEP_PERMISSION.review;
const DECIDE = STEP_PERMISSION.approve;

/**
 * The held cases on screen (RUN-1, BR-PRL-052, BR-PRL-053; UC-PRL-075..080): Gerencia holds an employee out of a reviewed run with a note
 * (`MARCADA`), the approval sends it to the accountant (`CONTABILIDAD`), who answers with an outcome (`GERENCIA`); Gerencia releases it
 * (`RESUELTA`, the employee joins a lot) or sends it back to the accountant with a note.
 */
export const CASE_STAGES = ['MARCADA', 'CONTABILIDAD', 'GERENCIA', 'RESUELTA'] as const;
export type CaseStage = (typeof CASE_STAGES)[number];

export const CASE_STAGE_TONE: Readonly<Record<CaseStage, StatusTone>> = {
  MARCADA: 'info',
  CONTABILIDAD: 'warning',
  GERENCIA: 'warning',
  RESUELTA: 'success'
};

/** What the accountant says about the case (UC-PRL-077). */
export const CASE_OUTCOMES = ['CONFIRMAR', 'RETIRAR_ALTA', 'RETIRAR_BAJA', 'SUELDO_ANTERIOR'] as const;
export type CaseOutcome = (typeof CASE_OUTCOMES)[number];

/** A note, an answer's note or a question: 3 to 400 characters, and not just a refusal such as "no" (UC-PRL-075 E4). */
export const NOTE_LIMITS = { min: 3, max: 400 } as const;
const REFUSALS = ['no', 'n/a', 'na', '-', 'ok'];

/** Whether a note would pass the API's check: a hint, the API decides (`INVALID_FORMAT`). */
export function noteValid(note: string): boolean {
  const text = note.trim();
  return text.length >= NOTE_LIMITS.min && text.length <= NOTE_LIMITS.max && !REFUSALS.includes(text.toLowerCase());
}

/** The case as the screens read it: the fields the actions' hints need. */
export interface CaseView {
  readonly stage: string;
  readonly runStatus: string;
  readonly markedBy: string;
  readonly answeredBy?: string | null;
}

export type CaseAction = 'answer' | 'release' | 'ask' | 'remove';

/**
 * The actions a person may try on a case, from its stage and the person's permissions (a hint to leave the buttons the API would refuse
 * out: the accountant answers a `CONTABILIDAD` case, Gerencia releases or sends back a `GERENCIA` case except the one who answered it,
 * and takes a `MARCADA` mark back while the run is still reviewed; the API decides, BR-PRL-053).
 */
export function caseActions(item: CaseView, can: (code: string) => boolean, userId: string | null | undefined): CaseAction[] {
  const actions: CaseAction[] = [];
  if (item.stage === 'CONTABILIDAD' && can(ANSWER)) actions.push('answer');
  if (item.stage === 'GERENCIA' && can(DECIDE) && (!userId || item.answeredBy !== userId)) actions.push('release', 'ask');
  if (item.stage === 'MARCADA' && item.runStatus === 'VALIDADA' && can(DECIDE)) actions.push('remove');
  return actions;
}

/** The stages a person finds waiting for them: `CONTABILIDAD` for the accountant, `GERENCIA` for Gerencia (UC-REP-004). */
export function stagesFor(can: (code: string) => boolean): CaseStage[] {
  const stages: CaseStage[] = [];
  if (can(ANSWER)) stages.push('CONTABILIDAD');
  if (can(DECIDE)) stages.push('GERENCIA');
  return stages;
}

/** The stage the URL's `?etapa=` asks for, or null for every stage. */
export function stageOf(value: string | null | undefined): CaseStage | null {
  return (CASE_STAGES as readonly string[]).includes(value ?? '') ? (value as CaseStage) : null;
}
