import type { StatusTone } from '@bba/ui';

/**
 * A figure's judgement (UC-REP-016, BR-REP-020): at or above the budget on the credit side, at or below it on the debit side, as the
 * server decides it (`favourable`); `null` is not judged (a "Sin presupuesto" row, a year with no approved version). In words and a
 * tone of the status tone table (components.md): "A favor" success, "En contra" danger.
 */
export function judgementOf(favourable: boolean | null | undefined): { tone: StatusTone; key: string } | null {
  if (favourable === null || favourable === undefined) return null;
  return favourable
    ? { tone: 'success', key: 'reporting.budgetExecution.favourable' }
    : { tone: 'danger', key: 'reporting.budgetExecution.unfavourable' };
}

/** A row's key for its open months: the section and the account's id, or the section's "Sin presupuesto". */
export function rowKey(section: string, account: { id: string } | null | undefined): string {
  return `${section}:${account?.id ?? 'unbudgeted'}`;
}
