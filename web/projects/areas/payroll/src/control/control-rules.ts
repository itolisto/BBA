import type { ControlDeclaration, ControlMovement, PersonnelControlResponse } from '@bba/api';
import { errorKey } from '@bba/core';
import type { StatusTone } from '@bba/ui';
import { type Failure, MOVEMENT_KINDS, type MovementKind } from '../movements/movements-rules';

/**
 * "Control de personal" (V338 HR-2; UC-PRL-109..111, BR-PRL-075, BR-PRL-076): the three declarations of a fortnight, its roster and the
 * confirmation that opens the run's steps. Pure rules the page and its spec share; the server decides every answer, the page only reads
 * the standings and the gate it sends back.
 */
export const CONTROL_KINDS = MOVEMENT_KINDS;
export type ControlKind = MovementKind;

export type ControlFrequency = 'QUINCENAL' | 'MENSUAL' | 'MENSUAL_ANTICIPO';

/**
 * The pay frequencies a period of [periodKind] (`Q1`, `Q2`, `MES`) is controlled for, the first the default (UC-PRL-109 E2): the
 * fortnights run `QUINCENAL`, the month `MENSUAL`, and `MENSUAL_ANTICIPO` is paid in the first fortnight (the advance) and the month.
 */
export function frequenciesOf(periodKind: string | null | undefined): readonly ControlFrequency[] {
  switch (periodKind) {
    case 'Q1':
      return ['QUINCENAL', 'MENSUAL_ANTICIPO'];
    case 'Q2':
      return ['QUINCENAL'];
    case 'MES':
      return ['MENSUAL', 'MENSUAL_ANTICIPO'];
    default:
      return [];
  }
}

/** The frequency the page shows: the one asked when the period runs it, else the period's first; null with no period. */
export function frequencyShown(periodKind: string | null | undefined, asked: string | null | undefined): ControlFrequency | null {
  const allowed = frequenciesOf(periodKind);
  return allowed.find((frequency) => frequency === asked) ?? allowed[0] ?? null;
}

/** The standing of a declaration (UC-PRL-109): never answered, answered on the movements as they are, or answered on others. */
export type Standing = 'NONE' | 'CURRENT' | 'STALE';

/** The tones of a declaration's standing (components.md, "Status tone table"): a stale answer must be declared again. */
export const STANDING_TONE: Readonly<Record<Standing, StatusTone>> = { NONE: 'neutral', CURRENT: 'success', STALE: 'warning' };

export function standingTone(standing: string): StatusTone {
  return STANDING_TONE[standing as Standing] ?? 'neutral';
}

/** The choice a row holds before "Declarar": "Sí", "No" or none yet. */
export type Choice = 'yes' | 'no' | null;

/** The answer a choice stands for, as the API takes it. */
export function answerOf(choice: Choice): boolean | null {
  return choice === 'yes' ? true : choice === 'no' ? false : null;
}

/** The choice that shows an answer already given (a stale answer is not preselected: it is declared again on purpose). */
export function choiceOfDeclaration(declaration: Pick<ControlDeclaration, 'standing' | 'answer'>): Choice {
  if (declaration.standing !== 'CURRENT' || declaration.answer === null || declaration.answer === undefined) return null;
  return declaration.answer ? 'yes' : 'no';
}

/** "Declarar" is offered with a choice that is not already the current answer (the API would change nothing, UC-PRL-110 A1). */
export function canDeclare(declaration: Pick<ControlDeclaration, 'standing' | 'answer'>, choice: Choice): boolean {
  if (choice === null) return false;
  return !(declaration.standing === 'CURRENT' && declaration.answer === answerOf(choice));
}

export function declarationOf(control: Pick<PersonnelControlResponse, 'declarations'>, kind: ControlKind): ControlDeclaration | undefined {
  return control.declarations.find((declaration) => declaration.kind === kind);
}

/** The movements of the control that take effect, of one kind (the count of its row). */
export function movementsOfKind(control: Pick<PersonnelControlResponse, 'movements'>, kind: ControlKind): ControlMovement[] {
  return control.movements.filter((movement) => movement.kind === kind);
}

/** The drafts that stop the confirmation, over the three kinds. */
export function draftCount(control: Pick<PersonnelControlResponse, 'declarations'>): number {
  return control.declarations.reduce((sum, declaration) => sum + declaration.drafts, 0);
}

/** A reason and the kinds it concerns, as a translation key and its params (the kinds are translated by the caller). */
export interface Blocker {
  readonly key: string;
  readonly kinds: readonly string[];
}

/**
 * Why the confirmation is not offered now, or null when it is (BR-PRL-076): the three answers current and nothing pending is `ready`;
 * a roster already confirmed and current needs nothing more. The gate's reason names the first thing missing.
 */
export function confirmBlocker(control: Pick<PersonnelControlResponse, 'ready' | 'confirmation' | 'gate'>): Blocker | null {
  if (control.confirmation?.current && control.ready) return { key: 'payroll.control.blocker.CONFIRMED', kinds: [] };
  if (control.ready) return null;
  const reason = control.gate.reason ?? 'UNKNOWN';
  return { key: `payroll.control.blocker.${reason}`, kinds: control.gate.kinds };
}

/** The state the page shows over the table: confirmed and current, confirmed and changed, ready to confirm, or still open. */
export type Readiness = 'CONFIRMED' | 'CHANGED' | 'READY' | 'OPEN';

export function readinessOf(control: Pick<PersonnelControlResponse, 'ready' | 'confirmation'>): Readiness {
  if (control.confirmation?.current && control.ready) return 'CONFIRMED';
  if (control.confirmation && !control.confirmation.current) return 'CHANGED';
  return control.ready ? 'READY' : 'OPEN';
}

export const READINESS_TONE: Readonly<Record<Readiness, 'success' | 'warning' | 'info'>> = {
  CONFIRMED: 'success',
  CHANGED: 'warning',
  READY: 'info',
  OPEN: 'warning'
};

/**
 * The text of an API refusal on this screen (UC-PRL-110, UC-PRL-111): `PRL_DECLARATION_INVALID` and `PRL_PERSONNEL_NOT_CONFIRMED` name
 * their reason (`params.reason`), `PRL_CONTROL_CHANGED` says the page was out of date and `PRL_MOVEMENT_PERIOD_CLOSED` the run left
 * `BORRADOR`; any other code is its own `core.errors` text. The kinds are translated by the caller (`params.kind`, `params.kinds`).
 */
export function controlFailure(code: string, params: Readonly<Record<string, unknown>> = {}): Failure {
  const text = (value: unknown): string => (typeof value === 'string' ? value : '');
  switch (code) {
    case 'PRL_DECLARATION_INVALID': {
      const reason = text(params['reason']);
      return reason
        ? { key: `payroll.control.errors.declarationInvalid.${reason}`, params: { ...params } }
        : { key: errorKey(code), params: { ...params } };
    }
    case 'PRL_PERSONNEL_NOT_CONFIRMED': {
      const reason = text(params['reason']);
      return reason ? { key: `payroll.control.blocker.${reason}`, params: { ...params } } : { key: errorKey(code), params: { ...params } };
    }
    case 'PRL_CONTROL_CHANGED':
      return { key: 'payroll.control.changed', params: { ...params } };
    case 'PRL_MOVEMENT_PERIOD_CLOSED':
      return { key: `payroll.movements.errors.periodClosed.${text(params['reason']) || 'NO_PERIOD'}`, params: { ...params } };
    default:
      return { key: errorKey(code), params: { ...params } };
  }
}

/** A refusal that means the page is out of date: it reloads the control and says so. */
export function isStale(code: string): boolean {
  return code === 'PRL_CONTROL_CHANGED';
}

/** The kinds a refusal or a gate names, only those the page knows, in the order of the three rows. */
export function knownKinds(value: unknown): ControlKind[] {
  const list = Array.isArray(value) ? value : typeof value === 'string' ? [value] : [];
  return CONTROL_KINDS.filter((kind) => list.includes(kind));
}

export const INCLUDED_PAGE_SIZE = 25;

/**
 * Whether a roster row shows "Pagado hasta" (HR-2d): the last day the run pays is known and is not the Baja already shown, so a
 * suspension in force on the cut-off (or a Baja that is not the last paid day) explains why the pay ends before the period does.
 */
export function payEndShown(row: { readonly payEndDate?: string | null; readonly projectedTerminationDate?: string | null }): boolean {
  return !!row.payEndDate && row.payEndDate !== row.projectedTerminationDate;
}
