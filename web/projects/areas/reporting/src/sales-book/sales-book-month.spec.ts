import { bookMonth, bookMonths, bookYears } from './sales-book-month';

const TODAY = '2026-11-25';

describe('bookMonth (UC-SAL-005 E1)', () => {
  it('reads the URL', () => {
    expect(bookMonth('2026', '3', TODAY)).toEqual({ year: 2026, month: 3 });
  });

  it('defaults to the current month for what the API would refuse', () => {
    expect(bookMonth(undefined, undefined, TODAY)).toEqual({ year: 2026, month: 11 });
    expect(bookMonth('2025', '12', TODAY)).toEqual({ year: 2026, month: 11 });
    expect(bookMonth('2026', '12', TODAY)).toEqual({ year: 2026, month: 11 });
    expect(bookMonth('2026', '13', TODAY)).toEqual({ year: 2026, month: 11 });
    expect(bookMonth('x', '1', TODAY)).toEqual({ year: 2026, month: 11 });
  });
});

describe('bookYears and bookMonths', () => {
  it('offers 2026 up to this year, and this year up to this month', () => {
    expect(bookYears('2028-02-01')).toEqual([2028, 2027, 2026]);
    expect(bookMonths(2026, TODAY)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]);
    expect(bookMonths(2026, '2027-01-05')).toHaveLength(12);
  });
});
