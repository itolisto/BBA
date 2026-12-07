import { type MonthRange, yearMonth } from './months';

/**
 * The comparative column of the income statement and the balance sheet (UC-FIN-004, UC-FIN-005, BR-FIN-010), kept in the URL as
 * `?comparar=`: absent for the default (on by default, user 2026-12-07: the same months a year earlier, or the December before the
 * balance sheet's year), `no` when the person removed it, or the period chosen (`2026-01:2026-02`, or `2026-01` for a balance sheet).
 */
export type CompareChoice = 'default' | 'other' | 'none';

export interface Comparison {
  readonly choice: CompareChoice;
  /** The compared months, as the months filter shows them (a balance sheet's month is `to`); null without a comparative. */
  readonly range: MonthRange | null;
}

const PERIOD = /^(\d{4})-(\d{2}):(\d{4})-(\d{2})$/;
const MONTH = /^(\d{4})-(\d{2})$/;
const NONE = 'no';

const realMonth = (month: number): boolean => month >= 1 && month <= 12;

/** The income statement's comparative from `?comparar=`, for the statement's own [current] months. */
export function incomeComparison(param: string | undefined, current: MonthRange): Comparison {
  if (param === NONE) return { choice: 'none', range: null };
  const match = param?.match(PERIOD);
  if (match && match[1] === match[3]) {
    const [year, from, to] = [Number(match[1]), Number(match[2]), Number(match[4])];
    if (realMonth(from) && realMonth(to) && from <= to) return { choice: 'other', range: { year, from, to } };
  }
  return { choice: 'default', range: { year: current.year - 1, from: current.from, to: current.to } };
}

/** The balance sheet's comparative from `?comparar=`, for the month it is cut at ([current]'s `to`). */
export function sheetComparison(param: string | undefined, current: MonthRange): Comparison {
  if (param === NONE) return { choice: 'none', range: null };
  const match = param?.match(MONTH);
  if (match && realMonth(Number(match[2]))) return { choice: 'other', range: { year: Number(match[1]), from: 1, to: Number(match[2]) } };
  return { choice: 'default', range: { year: current.year - 1, from: 1, to: 12 } };
}

/** The value of `?comparar=` for a choice: null (the default) drops it from the URL. */
export function comparisonParam(choice: CompareChoice, range: MonthRange | null, single: boolean): string | null {
  if (choice === 'none') return NONE;
  if (choice === 'default' || range === null) return null;
  return single ? yearMonth(range.year, range.to) : `${yearMonth(range.year, range.from)}:${yearMonth(range.year, range.to)}`;
}

/**
 * Whether the API takes the comparative (BR-FIN-010): it ends before the statement's first month (the income statement) or before
 * its month (the balance sheet, where [current]'s `from` is 1 and the check is against `to`).
 */
export function comparisonFits(range: MonthRange, current: MonthRange, single: boolean): boolean {
  return yearMonth(range.year, range.to) < yearMonth(current.year, single ? current.to : current.from);
}
