import {
  budgetable,
  inTheWorks,
  lineProblem,
  lockedMonths,
  requestLines,
  sectionOf,
  sectionTotals,
  spread,
  workableYear,
  yearChoices,
  yearOf
} from './budget-rules';

const months = (values: (number | null)[]) => values;
const empty = () => Array.from({ length: 12 }, () => null);

describe('budget rules (UC-REP-011, UC-REP-013)', () => {
  it('spreads an annual amount in twelve equal parts, December the rest (BR-REP-014)', () => {
    expect(spread(120_000)).toEqual(Array.from({ length: 12 }, () => 10_000));
    const odd = spread(100_005)!;
    expect(odd.slice(0, 11)).toEqual(Array.from({ length: 11 }, () => 8_333));
    expect(odd[11]).toBe(100_005 - 8_333 * 11);
    expect(odd.reduce((a, b) => a + b, 0)).toBe(100_005);
  });

  it('keeps the closed months of a modification and spreads the rest over the open ones (BR-REP-018)', () => {
    const locked = new Map([
      [1, 5_000],
      [2, 7_000]
    ]);
    const result = spread(112_000, locked)!;
    expect(result[0]).toBe(5_000);
    expect(result[1]).toBe(7_000);
    expect(result.slice(2)).toEqual(Array.from({ length: 10 }, () => 10_000));
    expect(spread(10_000, locked)).toBeNull();
    const all = new Map(Array.from({ length: 12 }, (_, i) => [i + 1, 1] as [number, number]));
    expect(spread(12, all)).toEqual(Array.from({ length: 12 }, () => 1));
    expect(spread(13, all)).toBeNull();
  });

  it('says what keeps a line from being saved', () => {
    expect(lineProblem({ accountId: 'a', annual: null, months: empty() })).toEqual({ kind: 'ANNUAL_REQUIRED' });
    expect(lineProblem({ accountId: 'a', annual: 0, months: empty() })).toEqual({ kind: 'ANNUAL_REQUIRED' });
    expect(lineProblem({ accountId: 'a', annual: 1_200, months: empty() })).toBeNull();
    const typed = months([100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, null]);
    expect(lineProblem({ accountId: 'a', annual: 1_200, months: typed })).toEqual({ kind: 'MONTHS_MISMATCH', annual: 1_200, sum: 1_100 });
    expect(lineProblem({ accountId: 'a', annual: 1_100, months: typed })).toBeNull();
  });

  it('sends a line with no month typed by its annual amount only', () => {
    const typed = months([100, null, null, null, null, null, null, null, null, null, null, 1_100]);
    expect(
      requestLines([
        { accountId: 'a', annual: 1_200, months: empty() },
        { accountId: 'b', annual: 1_200, months: typed }
      ])
    ).toEqual([
      { accountId: 'a', annual: 1_200, months: null },
      { accountId: 'b', annual: 1_200, months: [100, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1_100] }
    ]);
  });

  it('adds up a section', () => {
    const totals = sectionTotals('OPERATING_EXPENSES', [
      { accountId: 'a', annual: 1_200, months: spread(1_200)!, creditSide: false },
      { accountId: 'b', annual: 2_400, months: empty(), creditSide: false }
    ]);
    expect(totals.annual).toBe(3_600);
    expect(totals.months[0]).toBe(100);
  });

  it('subtracts the discounts from net sales (BR-REP-014, BR-REP-020)', () => {
    const totals = sectionTotals('NET_SALES', [
      { accountId: 'sales', annual: 12_000, months: spread(12_000)!, creditSide: true },
      { accountId: 'discount', annual: 1_200, months: spread(1_200)!, creditSide: false }
    ]);
    expect(totals.annual).toBe(10_800);
    expect(totals.months[0]).toBe(900);
    expect(totals.months[11]).toBe(900);
  });

  it('nets the financial items as income less expenses (BR-REP-020)', () => {
    const totals = sectionTotals('FINANCIAL_ITEMS', [
      { accountId: 'expense', annual: 6_000, months: spread(6_000)!, creditSide: false },
      { accountId: 'income', annual: 2_400, months: spread(2_400)!, creditSide: true }
    ]);
    expect(totals.annual).toBe(-3_600);
    expect(totals.months[0]).toBe(-300);
  });

  it('leaves out a line whose direction the save has not answered yet (UC-REP-011 A3)', () => {
    const totals = sectionTotals('NET_SALES', [
      { accountId: 'sales', annual: 12_000, months: spread(12_000)!, creditSide: true },
      { accountId: 'new', annual: 1_200, months: empty(), creditSide: null }
    ]);
    expect(totals.annual).toBe(12_000);
  });

  it('places an account in its section of the income statement (BR-FIN-004)', () => {
    expect(sectionOf('411010101')).toBe('NET_SALES');
    expect(sectionOf('421010103')).toBe('OTHER_INCOME');
    expect(sectionOf('511010101')).toBe('COST_OF_SALES');
    expect(sectionOf('613010101')).toBe('FINANCIAL_ITEMS');
    expect(sectionOf('613010201')).toBe('FINANCIAL_ITEMS');
    expect(sectionOf('612010109')).toBe('OPERATING_EXPENSES');
  });

  it('offers only active budgetable posting accounts of families 4 to 6 (BR-REP-014)', () => {
    const base = { role: 'POSTING', status: 'ACTIVE', budgetable: true, family: 'INCOME' } as const;
    expect(budgetable(base)).toBe(true);
    expect(budgetable({ ...base, role: 'GROUP' })).toBe(false);
    expect(budgetable({ ...base, status: 'INACTIVE' })).toBe(false);
    expect(budgetable({ ...base, budgetable: false })).toBe(false);
    expect(budgetable({ ...base, family: 'ASSET' })).toBe(false);
  });

  it('locks the closed months only in a modification', () => {
    expect([...lockedMonths([1, 2], true)]).toEqual([1, 2]);
    expect([...lockedMonths([1, 2], false)]).toEqual([]);
  });

  it('reads the year and says which years may be worked (BR-REP-015)', () => {
    expect(yearOf('2027', '2026-12-08')).toBe(2027);
    expect(yearOf('x', '2026-12-08')).toBe(2026);
    expect(yearOf(undefined, '2026-12-08')).toBe(2026);
    expect(yearChoices('2026-12-08')).toEqual([2027, 2026, 2025, 2024, 2023]);
    expect(workableYear(2026, '2026-12-08')).toBe(true);
    expect(workableYear(2027, '2026-12-08')).toBe(true);
    expect(workableYear(2025, '2026-12-08')).toBe(false);
    expect(inTheWorks([{ status: 'APROBADA' }, { status: 'DESCARTADA' }])).toBe(false);
    expect(inTheWorks([{ status: 'EN_APROBACION' }])).toBe(true);
  });
});
