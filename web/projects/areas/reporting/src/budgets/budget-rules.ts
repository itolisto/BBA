import type { AccountResponse, BudgetLineRequest, BudgetLineResponse, BudgetVersionItem } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** A version's states (BR-REP-015). */
export type BudgetStatus = BudgetVersionItem['status'];

export const BUDGET_STATUSES: readonly BudgetStatus[] = ['BORRADOR', 'EN_APROBACION', 'APROBADA', 'REEMPLAZADA', 'DESCARTADA'];

/**
 * The tone of each state (components.md, "Status tone table"): a version in approval waits for someone; the approved one is the
 * year's version in force; a draft, a replaced and a discarded version are neutral.
 */
export const BUDGET_TONE: Record<BudgetStatus, StatusTone> = {
  BORRADOR: 'neutral',
  EN_APROBACION: 'warning',
  APROBADA: 'success',
  REEMPLAZADA: 'neutral',
  DESCARTADA: 'neutral'
};

/** A line's section of the income statement (BR-FIN-004), in the statement's order: the version's page groups its lines by it. */
export type BudgetSection = BudgetLineResponse['account']['section'];

export const SECTIONS: readonly BudgetSection[] = ['NET_SALES', 'COST_OF_SALES', 'OPERATING_EXPENSES', 'OTHER_INCOME', 'FINANCIAL_ITEMS'];

export const MONTHS = 12;

/** A modification's reason (UC-REP-012): 5 to 200 characters, one line. A rejection's (UC-REP-024): 5 to 500. */
export const REASON_LENGTH = 200;
export const REJECT_REASON_LENGTH = 500;

/** At most 1 000 lines a version (UC-REP-013). */
export const MAX_LINES = 1000;

/** The families a budget may carry (BR-REP-014): income, cost and expense, the families 4, 5 and 6. */
export const BUDGET_FAMILIES = ['INCOME', 'COST', 'EXPENSE'] as const;

/**
 * The section of an account code, as the server's `BudgetSection.of` cuts it (BR-FIN-004, `StatementService.income`): family 41 net
 * sales, the rest of 4 other income, 5 cost of sales, the financial expenses 6130101 and income 6130102, the rest of 6 operating
 * expenses. A line added on screen is placed by it until the save answers its section.
 */
export function sectionOf(code: string): BudgetSection {
  if (code.startsWith('41')) return 'NET_SALES';
  if (code.startsWith('4')) return 'OTHER_INCOME';
  if (code.startsWith('5')) return 'COST_OF_SALES';
  if (code.startsWith('6130101') || code.startsWith('6130102')) return 'FINANCIAL_ITEMS';
  return 'OPERATING_EXPENSES';
}

/** Whether an account may get a new line (BR-REP-014): a posting account, active and budgetable, of families 4 to 6. */
export function budgetable(account: Pick<AccountResponse, 'role' | 'status' | 'budgetable' | 'family'>): boolean {
  return (
    account.role === 'POSTING' &&
    account.status === 'ACTIVE' &&
    account.budgetable &&
    (BUDGET_FAMILIES as readonly string[]).includes(account.family)
  );
}

/**
 * The twelve months of an annual amount (BR-REP-014): January to November the floor of the annual ÷ 12, December the rest. In a
 * modification the closed months keep their amounts ([locked], BR-REP-018) and the rest of the annual is spread over the open
 * months the same way, the last open month taking the rest. Null when the closed months already exceed the annual, or when every
 * month is closed and the annual differs from them.
 */
export function spread(annual: number, locked: ReadonlyMap<number, number> = new Map()): number[] | null {
  const kept = [...locked.values()].reduce((sum, amount) => sum + amount, 0);
  const open = Array.from({ length: MONTHS }, (_, index) => index + 1).filter((month) => !locked.has(month));
  const rest = annual - kept;
  if (rest < 0 || (open.length === 0 && rest !== 0)) return null;
  const part = open.length === 0 ? 0 : Math.floor(rest / open.length);
  const last = open[open.length - 1];
  return Array.from({ length: MONTHS }, (_, index) => {
    const month = index + 1;
    if (locked.has(month)) return locked.get(month)!;
    return month === last ? rest - part * (open.length - 1) : part;
  });
}

export function sum(amounts: readonly (number | null)[]): number {
  return amounts.reduce<number>((total, amount) => total + (amount ?? 0), 0);
}

/** A line of the grid as the user has it: the annual amount and the months, each null while empty. */
export interface GridLine {
  readonly accountId: string;
  readonly annual: number | null;
  readonly months: readonly (number | null)[];
}

/** What keeps a line from being saved, said on its row before anything is sent (UC-REP-013 E2, E5). */
export type LineProblem = { kind: 'ANNUAL_REQUIRED' } | { kind: 'MONTHS_MISMATCH'; annual: number; sum: number };

/**
 * A line's problem, or null. An annual amount above 0 is required. Months left all empty are the server's twelve equal parts; once
 * any month is typed, the twelve (an empty one is 0) must add up to the annual amount.
 */
export function lineProblem(line: GridLine): LineProblem | null {
  if (line.annual === null || line.annual <= 0) return { kind: 'ANNUAL_REQUIRED' };
  if (line.months.every((month) => month === null)) return null;
  const total = sum(line.months);
  return total === line.annual ? null : { kind: 'MONTHS_MISMATCH', annual: line.annual, sum: total };
}

/** UC-REP-013's body: every line of the grid; a line with no month typed goes with its annual amount only. */
export function requestLines(lines: readonly GridLine[]): BudgetLineRequest[] {
  return lines.map((line) => {
    const annual = line.annual ?? 0;
    return line.months.every((month) => month === null)
      ? { accountId: line.accountId, annual, months: null }
      : { accountId: line.accountId, annual, months: line.months.map((month) => month ?? 0) };
  });
}

/** The months of a modification whose period is closed (BR-REP-018): the version's `closedMonths`, only when it copies another. */
export function lockedMonths(closedMonths: readonly number[], modification: boolean): ReadonlySet<number> {
  return modification ? new Set(closedMonths) : new Set();
}

/**
 * The sections whose figures are in the credit direction (BR-REP-020, the server's `BudgetSection.creditSide`): net sales, other
 * income and the financial items' net. Cost of sales and operating expenses are on the debit side.
 */
export const CREDIT_SECTIONS: ReadonlySet<BudgetSection> = new Set<BudgetSection>(['NET_SALES', 'OTHER_INCOME', 'FINANCIAL_ITEMS']);

/** A grid line with its account's own direction as the server answers it (`account.creditSide`), null until a save answers it. */
export interface SectionLine extends GridLine {
  readonly creditSide: boolean | null;
}

/**
 * A section's totals over its lines, the annual amount and the twelve months in cents, in the section's direction (BR-REP-014,
 * BR-REP-020, as the income statement cuts it, `reporting.fin.IncomeSection`): a line whose own direction differs from the
 * section's is subtracted (net sales less its contra accounts, the financial items' income less their expenses). A line whose
 * direction is not known yet (added on screen, not saved) is left out until the save answers it (UC-REP-011 A3).
 */
export function sectionTotals(section: BudgetSection, lines: readonly SectionLine[]): { annual: number; months: number[] } {
  const credit = CREDIT_SECTIONS.has(section);
  const counted = lines.filter((line) => line.creditSide !== null);
  const signed = (line: SectionLine, amount: number | null): number | null =>
    amount === null || line.creditSide === credit ? amount : -amount;
  return {
    annual: sum(counted.map((line) => signed(line, line.annual))),
    months: Array.from({ length: MONTHS }, (_, index) => sum(counted.map((line) => signed(line, line.months[index] ?? null))))
  };
}

/** The year the page opens: `?anio=` when it is a year, else the current fiscal year (BR-FIN-007, the calendar year in Guatemala). */
export function yearOf(text: string | undefined, today: string): number {
  return /^\d{4}$/.test(text ?? '') ? Number(text) : Number(today.slice(0, 4));
}

/** The years "Presupuestos" offers: three before the current one, the current one and the next one, newest first. */
export function yearChoices(today: string): number[] {
  const current = Number(today.slice(0, 4));
  return [current + 1, current, current - 1, current - 2, current - 3];
}

/** Whether a year may get a version (UC-REP-012 E4, BR-REP-015): the current fiscal year or the next one. */
export function workableYear(year: number, today: string): boolean {
  const current = Number(today.slice(0, 4));
  return year === current || year === current + 1;
}

/** Whether the year has a version in the works (a draft or one in approval), which blocks a new one (BR-REP-015). */
export function inTheWorks(items: readonly Pick<BudgetVersionItem, 'status'>[]): boolean {
  return items.some((item) => item.status === 'BORRADOR' || item.status === 'EN_APROBACION');
}
