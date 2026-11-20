import { type DraftLine, summarize } from './entry-math';

const line = (accountId: string | null, debit: number | null, credit: number | null): DraftLine => ({ accountId, debit, credit });

describe('summarize (the entry screen)', () => {
  it('posts a balanced entry of two lines', () => {
    const summary = summarize([line('a', 12500, null), line('b', null, 12500)], true);
    expect(summary).toMatchObject({ debit: 12500, credit: 12500, difference: 0, canPost: true });
    expect(summary.problems.size).toBe(0);
  });

  it('shows the difference and blocks posting when the sides differ', () => {
    const summary = summarize([line('a', 12500, null), line('b', null, 12000)], true);
    expect(summary.difference).toBe(500);
    expect(summary.canPost).toBe(false);
  });

  it('compares integers: one cent of difference blocks posting', () => {
    expect(summarize([line('a', 10000, null), line('b', null, 10001)], true).canPost).toBe(false);
  });

  it('flags a row with both sides, with no amount, or with no account', () => {
    const summary = summarize([line('a', 5, 5), line('b', null, null), line(null, 5, null), line('c', 0, 0)], true);
    expect(summary.problems.get(0)).toBe('bothSides');
    // An account with no amount is a problem too (the row is not blank).
    expect(summary.problems.get(1)).toBe('noAmount');
    expect(summary.problems.get(2)).toBe('noAccount');
    expect(summary.problems.get(3)).toBe('noAmount');
    expect(summary.canPost).toBe(false);
  });

  it('drops blank rows and still needs two lines', () => {
    const rows = [line('a', 100, null), line(null, null, null), line(null, null, null)];
    expect(summarize(rows, true).lines).toHaveLength(1);
    expect(summarize(rows, true).canPost).toBe(false);
    expect(summarize([...rows, line('b', null, 100)], true).canPost).toBe(true);
  });

  it('needs a valid date and an amount above zero', () => {
    expect(summarize([line('a', 100, null), line('b', null, 100)], false).canPost).toBe(false);
    expect(summarize([line('a', 0, null), line('b', null, 0)], true).canPost).toBe(false);
  });

  it('flags a line whose account requires a dimension it does not carry (BR-JRN-013)', () => {
    const requires = (account: string) => (account === 'a' ? (['costCenterId', 'projectId'] as const) : []);
    const missing = summarize([{ accountId: 'a', debit: 5, credit: null, costCenterId: 'cc' }, line('b', null, 5)], true, requires);
    expect(missing.problems.get(0)).toBe('dimensionRequired');
    expect(missing.canPost).toBe(false);
    const complete = summarize(
      [{ accountId: 'a', debit: 5, credit: null, costCenterId: 'cc', projectId: 'p' }, line('b', null, 5)],
      true,
      requires
    );
    expect(complete.canPost).toBe(true);
  });
});
