import {
  budgetable,
  cellKey,
  groupOf,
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
const cell = { costCenterId: null, businessLineId: null };

describe('budget rules (UC-REP-011, UC-REP-013)', () => {
  it('spreads an annual amount in twelve equal parts, December the rest (BR-REP-014)', () => {
    expect(spread(120_000)).toEqual(Array.from({ length: 12 }, () => 10_000));
    const odd = spread(100_005)!;
    expect(odd.slice(0, 11)).toEqual(Array.from({ length: 11 }, () => 8_333));
    expect(odd[11]).toBe(100_005 - 8_333 * 11);
    expect(odd.reduce((a, b) => a + b, 0)).toBe(100_005);
  });

  it('spreads a negative annual amount toward zero, December the rest (V270 R-27)', () => {
    const result = spread(-100_005)!;
    expect(result.slice(0, 11)).toEqual(Array.from({ length: 11 }, () => -8_333));
    expect(result[11]).toBe(-100_005 + 8_333 * 11);
    expect(result.reduce((a, b) => a + b, 0)).toBe(-100_005);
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
    expect(spread(10_000, locked)![2]).toBe(-200);
    const all = new Map(Array.from({ length: 12 }, (_, i) => [i + 1, 1] as [number, number]));
    expect(spread(12, all)).toEqual(Array.from({ length: 12 }, () => 1));
    expect(spread(13, all)).toBeNull();
  });

  it('says what keeps a line from being saved', () => {
    expect(lineProblem({ accountId: 'a', ...cell, annual: null, months: empty() })).toEqual({ kind: 'ANNUAL_REQUIRED' });
    // Zero and negative amounts are amounts (V270 R-27).
    expect(lineProblem({ accountId: 'a', ...cell, annual: 0, months: empty() })).toBeNull();
    expect(lineProblem({ accountId: 'a', ...cell, annual: -1_200, months: empty() })).toBeNull();
    expect(lineProblem({ accountId: 'a', ...cell, annual: 1_200, months: empty() })).toBeNull();
    const typed = months([100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, null]);
    expect(lineProblem({ accountId: 'a', ...cell, annual: 1_200, months: typed })).toEqual({
      kind: 'MONTHS_MISMATCH',
      annual: 1_200,
      sum: 1_100
    });
    expect(lineProblem({ accountId: 'a', ...cell, annual: 1_100, months: typed })).toBeNull();
    // Months alone are enough: the annual amount is their sum.
    expect(lineProblem({ accountId: 'a', ...cell, annual: null, months: typed })).toBeNull();
  });

  it('sends a line with no month typed by its annual amount only', () => {
    const typed = months([100, null, null, null, null, null, null, null, null, null, null, 1_100]);
    expect(
      requestLines([
        { accountId: 'a', ...cell, annual: 1_200, months: empty() },
        { accountId: 'b', costCenterId: 'cc', businessLineId: null, annual: 1_200, months: typed }
      ])
    ).toEqual([
      { accountId: 'a', costCenterId: null, businessLineId: null, annual: 1_200, months: null },
      { accountId: 'b', costCenterId: 'cc', businessLineId: null, annual: 1_200, months: [100, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1_100] }
    ]);
  });

  it('adds up a section', () => {
    const totals = sectionTotals('OPERATING_EXPENSES', [
      { accountId: 'a', ...cell, annual: 1_200, months: spread(1_200)!, creditSide: false },
      { accountId: 'b', ...cell, annual: 2_400, months: empty(), creditSide: false }
    ]);
    expect(totals.annual).toBe(3_600);
    expect(totals.months[0]).toBe(100);
  });

  it('subtracts the discounts from net sales (BR-REP-014, BR-REP-020)', () => {
    const totals = sectionTotals('NET_SALES', [
      { accountId: 'sales', ...cell, annual: 12_000, months: spread(12_000)!, creditSide: true },
      { accountId: 'discount', ...cell, annual: 1_200, months: spread(1_200)!, creditSide: false }
    ]);
    expect(totals.annual).toBe(10_800);
    expect(totals.months[0]).toBe(900);
    expect(totals.months[11]).toBe(900);
  });

  it('nets the financial items as income less expenses (BR-REP-020)', () => {
    const totals = sectionTotals('FINANCIAL_ITEMS', [
      { accountId: 'expense', ...cell, annual: 6_000, months: spread(6_000)!, creditSide: false },
      { accountId: 'income', ...cell, annual: 2_400, months: spread(2_400)!, creditSide: true }
    ]);
    expect(totals.annual).toBe(-3_600);
    expect(totals.months[0]).toBe(-300);
  });

  it('leaves out a line whose direction the save has not answered yet (UC-REP-011 A3)', () => {
    const totals = sectionTotals('NET_SALES', [
      { accountId: 'sales', ...cell, annual: 12_000, months: spread(12_000)!, creditSide: true },
      { accountId: 'new', ...cell, annual: 1_200, months: empty(), creditSide: null }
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

  it('places an account in a group: its section, or its balance family (V270 R-26)', () => {
    expect(groupOf('411010101')).toBe('NET_SALES');
    expect(groupOf('111010101')).toBe('ASSET');
    expect(groupOf('211010101')).toBe('LIABILITY');
    expect(groupOf('311010101')).toBe('EQUITY');
  });

  it('keys a cell by its account and its two optional dimensions', () => {
    expect(cellKey('a', null, null)).toBe('a||');
    expect(cellKey('a', 'cc', null)).not.toBe(cellKey('a', null, 'cc'));
  });

  it('offers only active budgetable posting accounts (BR-REP-014)', () => {
    const base = { role: 'POSTING', status: 'ACTIVE', budgetable: true, family: 'INCOME' } as const;
    expect(budgetable(base)).toBe(true);
    expect(budgetable({ ...base, role: 'GROUP' })).toBe(false);
    expect(budgetable({ ...base, status: 'INACTIVE' })).toBe(false);
    expect(budgetable({ ...base, budgetable: false })).toBe(false);
    expect(budgetable({ ...base, family: 'ASSET' })).toBe(true);
  });

  it('locks the closed months only in a modification', () => {
    expect([...lockedMonths([1, 2], true)]).toEqual([1, 2]);
    expect([...lockedMonths([1, 2], false)]).toEqual([]);
  });

  it('reads the year and says which years may be worked (BR-REP-015)', () => {
    expect(yearOf('2027', '2026-12-08')).toBe(2027);
    expect(yearOf('x', '2026-12-08')).toBe(2026);
    expect(yearOf(undefined, '2026-12-08')).toBe(2026);
    expect(yearChoices('2026-12-08')).toEqual([2031, 2030, 2029, 2028, 2027, 2026, 2025, 2024, 2023]);
    expect(workableYear(2026, '2026-12-08')).toBe(true);
    expect(workableYear(2031, '2026-12-08')).toBe(true);
    expect(workableYear(2023, '2026-12-08')).toBe(true);
    expect(workableYear(2022, '2026-12-08')).toBe(false);
    expect(workableYear(2032, '2026-12-08')).toBe(false);
    expect(inTheWorks([{ status: 'APROBADA' }, { status: 'DESCARTADA' }])).toBe(false);
    expect(inTheWorks([{ status: 'EN_APROBACION' }])).toBe(true);
  });
});
