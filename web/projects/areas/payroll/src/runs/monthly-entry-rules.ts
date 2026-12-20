import type { MonthlyEntryRequest, MonthlyEntryRow, PayrollRunResponse } from '@bba/api';
import { parseQuantity } from '@bba/ui';

/** UC-PRL-095's limits: hours in thousandths (at most two decimals), cents, a text. */
export const ENTRY_LIMITS = { hours: 100_000, cents: 100_000_000, textMin: 3, textMax: 160 } as const;

export type EntryStatus = 'BORRADOR' | 'EN_PLANILLA' | 'INTEGRADA' | 'DESCARTADA';

/** The month's entries are for the ordinary run of a period that closes a month (`Q2` or `MES`, BR-PRL-057). */
export function showsEntries(run: Pick<PayrollRunResponse, 'kind' | 'periodKind'>): boolean {
  return run.kind === 'ORDINARIA' && run.periodKind !== 'Q1';
}

/** Entries are written while the run is a draft, by someone who may prepare (the server decides; this only hides the buttons). */
export function canEditEntries(run: Pick<PayrollRunResponse, 'kind' | 'periodKind' | 'status'>, mayPrepare: boolean): boolean {
  return mayPrepare && showsEntries(run) && run.status === 'BORRADOR';
}

export function entryTone(status: string): 'neutral' | 'info' | 'success' {
  if (status === 'INTEGRADA') return 'success';
  if (status === 'EN_PLANILLA') return 'info';
  return 'neutral';
}

/** What the entry dialog holds. */
export interface EntryDraft {
  readonly hours: string;
  readonly bonus: number | null;
  readonly productivity: number | null;
  readonly support: string;
  readonly agreement: string;
  readonly indicator: string;
}

export type EntryProblem = 'hoursInvalid' | 'moneyInvalid' | 'supportRequired' | 'textLength' | 'pairRequired' | 'productivityPaper';

/** The body of UC-PRL-095 from the draft, or the first problem the form can see before asking the server. */
export function entryBody(
  draft: EntryDraft,
  row: Pick<MonthlyEntryRow, 'standing'>
):
  | { body: MonthlyEntryRequest }
  | { problem: EntryProblem; field: 'hours' | 'bonus' | 'productivity' | 'support' | 'agreement' | 'indicator' } {
  const hours = draft.hours.trim() === '' ? 0 : parseQuantity(draft.hours);
  if (hours === null || hours < 0 || hours > ENTRY_LIMITS.hours || hours % 10 !== 0) return { problem: 'hoursInvalid', field: 'hours' };
  const bonus = draft.bonus ?? 0;
  if (!Number.isInteger(bonus) || bonus < 0 || bonus > ENTRY_LIMITS.cents) return { problem: 'moneyInvalid', field: 'bonus' };
  const productivity = draft.productivity ?? 0;
  if (!Number.isInteger(productivity) || productivity < 0 || productivity > ENTRY_LIMITS.cents) {
    return { problem: 'moneyInvalid', field: 'productivity' };
  }
  const support = draft.support.trim();
  const agreement = draft.agreement.trim();
  const indicator = draft.indicator.trim();
  for (const [field, text] of [
    ['support', support],
    ['agreement', agreement],
    ['indicator', indicator]
  ] as const) {
    if (text !== '' && (text.length < ENTRY_LIMITS.textMin || text.length > ENTRY_LIMITS.textMax)) return { problem: 'textLength', field };
  }
  const changed = hours > 0 || bonus !== row.standing.extraBonus || productivity !== row.standing.productivity;
  if (changed && support === '') return { problem: 'supportRequired', field: 'support' };
  if ((agreement === '') !== (indicator === '')) {
    return { problem: 'pairRequired', field: agreement === '' ? 'agreement' : 'indicator' };
  }
  if (productivity > 0 && productivity !== row.standing.productivity && agreement === '') {
    return { problem: 'productivityPaper', field: 'agreement' };
  }
  return {
    body: {
      overtimeHours: hours,
      extraBonus: bonus,
      productivity,
      support: support === '' ? null : support,
      agreement: agreement === '' ? null : agreement,
      indicator: indicator === '' ? null : indicator
    }
  };
}
