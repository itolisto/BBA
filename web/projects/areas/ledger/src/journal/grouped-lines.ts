/** What the grouped view needs of an entry's line (UC-JRN-003's `EntryLineResponse`). */
export interface GroupableLine {
  readonly lineNo: number;
  readonly account: { readonly id: string; readonly code: string; readonly name: string };
  readonly debit: number;
  readonly credit: number;
  readonly branch?: { readonly id: string } | null;
  readonly costCenter?: { readonly id: string } | null;
  readonly businessLine?: { readonly id: string } | null;
  readonly project?: { readonly id: string } | null;
}

/** One row of the grouped view: the first line of its group (for its account and dimensions), how many it sums, and the sums. */
export interface GroupedLine<T extends GroupableLine> {
  readonly first: T;
  readonly count: number;
  readonly debit: number;
  readonly credit: number;
}

/**
 * N-21 c (T-PRICE; V231's grouped entry view): the lines of one entry summed by account, side and dimensions, in the order each group
 * first appears. The partner is the entry's (BR-JRN-017), the same on every line, so it never splits a group. The stored entry is
 * untouched: this is a view, on screen and in the print. A line has one side (BR-JRN-002), so the side is the one with an amount.
 */
export function groupLines<T extends GroupableLine>(lines: readonly T[]): GroupedLine<T>[] {
  const groups = new Map<string, { first: T; count: number; debit: number; credit: number }>();
  for (const line of lines) {
    const side = line.debit > 0 ? 'D' : 'C';
    const key = [line.account.id, side, line.branch?.id, line.costCenter?.id, line.businessLine?.id, line.project?.id].join('|');
    const group = groups.get(key);
    if (group) {
      group.count += 1;
      group.debit += line.debit;
      group.credit += line.credit;
    } else {
      groups.set(key, { first: line, count: 1, debit: line.debit, credit: line.credit });
    }
  }
  return [...groups.values()];
}
