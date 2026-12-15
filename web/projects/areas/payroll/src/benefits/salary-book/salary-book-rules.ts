import type { SalaryBookMonth } from '../benefits-models';

/** The sixteen money columns of the book's yearly page, in V270's order (UC-PRL-033, T-PRL P4); each a key of `SalaryBookMonth`. */
export const SALARY_COLUMNS = [
  'ordinary',
  'overtime',
  'otherSalaries',
  'vacation',
  'incentive',
  'aguinaldo',
  'bono14',
  'severance',
  'totalIncome',
  'igss',
  'isr',
  'otherDeductions',
  'totalDeductions',
  'net',
  'advance',
  'balance'
] as const satisfies readonly (keyof SalaryBookMonth)[];
export type SalaryColumn = (typeof SALARY_COLUMNS)[number];

/** The years the picker offers: this one and the five before it, newest first. */
export function bookYears(today: string, count = 6): string[] {
  const year = Number(today.slice(0, 4));
  return Array.from({ length: count }, (_, back) => String(year - back));
}

/** The file name of the book's CSV: `libro-de-salarios-<year>[-<employee code>].csv`. */
export function bookFileName(year: string, employeeCode?: string | null): string {
  return `libro-de-salarios-${year}${employeeCode ? `-${employeeCode}` : ''}.csv`;
}

/** The query of the book's `GET` (and of its CSV): the year, and the file when one is picked. */
export function bookQuery(year: string, employeeId: string | null): Record<string, string> {
  return employeeId ? { year, employeeId } : { year };
}

/** The months of a page that carry any figure, so a year a person joined in mid-way shows only what happened (the totals row stays). */
export function activeMonths(months: readonly SalaryBookMonth[]): SalaryBookMonth[] {
  return months.filter((m) => SALARY_COLUMNS.some((column) => m[column] !== 0));
}
