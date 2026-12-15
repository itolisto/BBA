import type { BudgetGoalBlock, BudgetStatementSection } from '@bba/api';

/** The sections the API computes from the others: they read as subtotals, the last one as the result (BR-FIN-004). */
const COMPUTED = new Set(['NET_SALES', 'GROSS_PROFIT', 'OPERATING_RESULT']);
const RESULT = 'RESULT_BEFORE_TAX';

/** The look of a section's row: its subtotals and the result stand out (the income statement's classes). */
export function rowClass(key: string): 'result' | 'computed' | 'section' {
  return key === RESULT ? 'result' : COMPUTED.has(key) ? 'computed' : 'section';
}

/** Whether the Original column is worth showing: the version shown is not the original and some section carries its figure (BR-REP-017). */
export function showsOriginal(sections: readonly Pick<BudgetStatementSection, 'original'>[]): boolean {
  return sections.some((section) => section.original !== null && section.original !== undefined);
}

/** A figure that may be missing: its cents, or null for a dash. */
export const figureOf = (cents: number | null | undefined): number | null => (cents === null || cents === undefined ? null : cents);

/** How the budgeted result stands against the goal (BR-REP-037): over it, on it or short of it. */
export type GoalOutcome = 'SURPLUS' | 'MET' | 'SHORTFALL';

export function goalOutcome(goal: Pick<BudgetGoalBlock, 'difference'>): GoalOutcome {
  return goal.difference > 0 ? 'SURPLUS' : goal.difference < 0 ? 'SHORTFALL' : 'MET';
}

/** The extra sales the API computes only for a shortfall with a margin that can answer (UC-REP-046 A4). */
export const extraSalesOf = (goal: Pick<BudgetGoalBlock, 'extraSales'>): number | null => goal.extraSales ?? null;

/** The gross margin in basis points as a percentage text with two decimals at most ("40", "33.33"), or null. */
export function marginText(bp: number | null | undefined): string | null {
  if (bp === null || bp === undefined) return null;
  const sign = bp < 0 ? '-' : '';
  const magnitude = Math.abs(bp);
  const fraction = String(magnitude % 100)
    .padStart(2, '0')
    .replace(/0+$/, '');
  return `${sign}${Math.trunc(magnitude / 100)}${fraction ? `.${fraction}` : ''}`;
}
