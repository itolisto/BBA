import type { SalaryBookMonth } from '../benefits-models';
import { SALARY_COLUMNS, activeMonths, bookFileName, bookQuery, bookYears } from './salary-book-rules';

const empty = (month: number): SalaryBookMonth => ({
  month,
  ordinary: 0,
  overtime: 0,
  otherSalaries: 0,
  vacation: 0,
  incentive: 0,
  aguinaldo: 0,
  bono14: 0,
  severance: 0,
  totalIncome: 0,
  igss: 0,
  isr: 0,
  otherDeductions: 0,
  totalDeductions: 0,
  net: 0,
  advance: 0,
  balance: 0
});

describe('salary book rules', () => {
  it('has the sixteen columns of the yearly page', () => {
    expect(SALARY_COLUMNS).toHaveLength(16);
    expect(SALARY_COLUMNS[0]).toBe('ordinary');
    expect(SALARY_COLUMNS[15]).toBe('balance');
  });

  it('offers this year and the five before', () => {
    expect(bookYears('2026-12-15')).toEqual(['2026', '2025', '2024', '2023', '2022', '2021']);
  });

  it('names the CSV after the year and, when picked, the employee', () => {
    expect(bookFileName('2026')).toBe('libro-de-salarios-2026.csv');
    expect(bookFileName('2026', 'G-1')).toBe('libro-de-salarios-2026-G-1.csv');
  });

  it('asks for the file only when one is picked', () => {
    expect(bookQuery('2026', null)).toEqual({ year: '2026' });
    expect(bookQuery('2026', 'abc')).toEqual({ year: '2026', employeeId: 'abc' });
  });

  it('keeps the months that carry a figure', () => {
    const months = [empty(1), { ...empty(2), ordinary: 100 }, empty(3)];
    expect(activeMonths(months).map((m) => m.month)).toEqual([2]);
  });
});
