import type { PayrollRunResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { showsEntries } from './monthly-entry-rules';

/**
 * The operator's check on a run's page (T-PRL-RUN RUN-5; UC-PRL-091 the cards, UC-PRL-092 and UC-PRL-093 the report, BR-PRL-062): pure
 * helpers the two panels and their spec share. The API says a card or a report is current only while the run is a draft; once the
 * run has left it the figures are frozen and there is nothing to compare, so `current` is null: a third state, never "stale".
 */

/** The cards exist for an ordinary run of a closing period (`Q2` or `MES`): the same runs that take the month's entries (UC-PRL-091). */
export const hasCards = showsEntries;

/** The report exists for an ordinary run and an advance (UC-PRL-092). */
export function hasReport(run: Pick<PayrollRunResponse, 'kind'>): boolean {
  return run.kind === 'ORDINARIA' || run.kind === 'ANTICIPO';
}

/** Cards and the report are written while the run is a draft, by someone who may prepare (the server decides; this hides the buttons). */
export function canOperate(run: Pick<PayrollRunResponse, 'status'>, mayPrepare: boolean): boolean {
  return mayPrepare && run.status === 'BORRADOR';
}

/** An employee's card: not saved, saved with the figures read now, saved and the figures moved since, or frozen with the run. */
export type CardState = 'MISSING' | 'CURRENT' | 'STALE' | 'FROZEN';

export const CARD_TONE: Readonly<Record<CardState, StatusTone>> = {
  MISSING: 'neutral',
  CURRENT: 'success',
  STALE: 'warning',
  FROZEN: 'info'
};

export function cardState(card: { current?: boolean | null } | null | undefined): CardState {
  if (!card) return 'MISSING';
  if (card.current === null || card.current === undefined) return 'FROZEN';
  return card.current ? 'CURRENT' : 'STALE';
}

/** The employees whose card the preparer still has to save: none yet, or the figures moved after it. */
export function pendingCards<T extends { card?: { current?: boolean | null } | null }>(employees: readonly T[]): T[] {
  return employees.filter((employee) => {
    const state = cardState(employee.card);
    return state === 'MISSING' || state === 'STALE';
  });
}

/** The report: of the figures now, behind them, or frozen with the run. */
export type ReportState = 'CURRENT' | 'STALE' | 'FROZEN';

export const REPORT_TONE: Readonly<Record<ReportState, StatusTone>> = {
  CURRENT: 'success',
  STALE: 'warning',
  FROZEN: 'info'
};

export function reportState(report: { current?: boolean | null }): ReportState {
  if (report.current === null || report.current === undefined) return 'FROZEN';
  return report.current ? 'CURRENT' : 'STALE';
}

/** Whether a draft still needs a (new) report: none yet, or the one it has no longer matches the figures. */
export function needsReport(report: { current?: boolean | null } | null | undefined): boolean {
  return !report || reportState(report) === 'STALE';
}

/** The report cannot be generated while a card of the run is unsaved or stale (UC-PRL-092 E8): the button waits and says why. */
export function reportBlockedByCards(run: Pick<PayrollRunResponse, 'kind' | 'periodKind' | 'employees'>): boolean {
  return hasCards(run) && pendingCards(run.employees).length > 0;
}
