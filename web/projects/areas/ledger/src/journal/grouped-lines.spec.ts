import { describe, expect, it } from 'vitest';
import { groupLines } from './grouped-lines';

const account = (id: string) => ({ id, code: id, name: id });
const line = (lineNo: number, accountId: string, debit: number, credit: number, branch?: string) => ({
  lineNo,
  account: account(accountId),
  debit,
  credit,
  branch: branch ? { id: branch } : null,
  costCenter: null,
  businessLine: null,
  project: null
});

describe('groupLines (N-21 c)', () => {
  it('sums the lines of one account, side and dimensions, in the order each group first appears', () => {
    const groups = groupLines([line(1, 'A', 100, 0), line(2, 'B', 0, 125), line(3, 'A', 25, 0)]);
    expect(groups.map((g) => [g.first.lineNo, g.count, g.debit, g.credit])).toEqual([
      [1, 2, 125, 0],
      [2, 1, 0, 125]
    ]);
  });

  it('keeps apart the two sides of one account and two branches of one side', () => {
    const groups = groupLines([line(1, 'A', 100, 0), line(2, 'A', 0, 40), line(3, 'A', 0, 60, 'b1'), line(4, 'A', 0, 0 + 0, 'b1')]);
    expect(groups.map((g) => [g.first.lineNo, g.count, g.debit, g.credit])).toEqual([
      [1, 1, 100, 0],
      [2, 1, 0, 40],
      [3, 2, 0, 60]
    ]);
  });
});
