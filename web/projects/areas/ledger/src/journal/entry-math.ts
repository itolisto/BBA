/** One row of the entry screen as the user has filled it. Amounts are integer cents; null is empty. */
export interface DraftLine {
  readonly accountId: string | null;
  readonly debit: number | null;
  readonly credit: number | null;
}

export type LineProblem = 'bothSides' | 'noAccount' | 'noAmount';

export interface EntrySummary {
  /** The rows that count: the blank ones (no account, no amount) are dropped, as the API's contract expects. */
  readonly lines: readonly DraftLine[];
  readonly debit: number;
  readonly credit: number;
  /** Debit minus credit; zero when the entry balances. */
  readonly difference: number;
  /** Problems by row index in the original list (blank rows have none). */
  readonly problems: ReadonlyMap<number, LineProblem>;
  /** True when the entry can be sent: two or more good rows, every row fine, debit equals credit and is above zero. */
  readonly canPost: boolean;
}

const isBlank = (line: DraftLine): boolean => line.accountId === null && !line.debit && !line.credit;

/** The running totals and what blocks posting (UC-JRN-001 steps 1, 4, 5, 7). Pure: the screen only shows the answer. */
export function summarize(rows: readonly DraftLine[], dateIsValid: boolean): EntrySummary {
  const problems = new Map<number, LineProblem>();
  const lines: DraftLine[] = [];
  rows.forEach((row, index) => {
    if (isBlank(row)) return;
    const debit = row.debit ?? 0;
    const credit = row.credit ?? 0;
    if (debit > 0 && credit > 0) problems.set(index, 'bothSides');
    else if (debit === 0 && credit === 0) problems.set(index, 'noAmount');
    else if (row.accountId === null) problems.set(index, 'noAccount');
    lines.push(row);
  });
  const debit = lines.reduce((total, line) => total + (line.debit ?? 0), 0);
  const credit = lines.reduce((total, line) => total + (line.credit ?? 0), 0);
  return {
    lines,
    debit,
    credit,
    difference: debit - credit,
    problems,
    canPost: dateIsValid && lines.length >= 2 && problems.size === 0 && debit === credit && debit > 0
  };
}
