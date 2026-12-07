import {
  daysBetween,
  firstOfMonth,
  firstOfYear,
  isIsoDate,
  lastOfMonth,
  monthLinkDates,
  monthRange,
  quickChoiceOf,
  quickDates,
  rangeProblem,
  yearChoices,
  yearMonth
} from './months';

describe('quick ranges and the month links (UC-FIN-001, slice 18a)', () => {
  const today = '2026-11-19';

  it('reads an old month link as the days of its months', () => {
    expect(monthLinkDates('2026', '3', '4', today)).toEqual({ from: '2026-03-01', to: '2026-04-30' });
    expect(monthLinkDates('2024', '2', '2', today)).toEqual({ from: '2024-02-01', to: '2024-02-29' });
    expect(monthLinkDates('2025', undefined, undefined, today)).toEqual({ from: '2025-01-01', to: '2025-12-31' });
    expect(monthLinkDates(undefined, undefined, undefined, today)).toBeNull();
  });

  it('gives the dates of each choice', () => {
    expect(quickDates('thisMonth', today, 2026)).toEqual({ from: '2026-11-01', to: today });
    expect(quickDates('yearToDate', today, 2026)).toEqual({ from: '2026-01-01', to: today });
    expect(quickDates('m2', today, 2025)).toEqual({ from: '2025-02-01', to: '2025-02-28' });
  });

  it('names the choice a range is', () => {
    expect(quickChoiceOf({ from: '2026-01-01', to: today }, today)).toBe('yearToDate');
    expect(quickChoiceOf({ from: '2026-11-01', to: today }, today)).toBe('thisMonth');
    expect(quickChoiceOf({ from: '2025-03-01', to: '2025-03-31' }, today)).toBe('m3');
    expect(quickChoiceOf({ from: '2026-03-02', to: '2026-03-31' }, today)).toBeNull();
  });
});

describe('monthRange', () => {
  const today = '2026-11-19';

  it('defaults to January through the current month of this year', () => {
    expect(monthRange(undefined, undefined, undefined, today)).toEqual({ year: 2026, from: 1, to: 11 });
  });

  it('defaults to the whole year for another year', () => {
    expect(monthRange('2025', undefined, undefined, today)).toEqual({ year: 2025, from: 1, to: 12 });
  });

  it('takes valid values and replaces invalid ones', () => {
    expect(monthRange('2026', '3', '5', today)).toEqual({ year: 2026, from: 3, to: 5 });
    expect(monthRange('abc', '0', '13', today)).toEqual({ year: 2026, from: 1, to: 11 });
    expect(monthRange('1999', '2.5', '', today)).toEqual({ year: 2026, from: 1, to: 11 });
  });

  it('never lets from come after to', () => {
    expect(monthRange('2026', '9', '4', today)).toEqual({ year: 2026, from: 4, to: 4 });
  });
});

describe('yearMonth and yearChoices', () => {
  it('pads the month', () => {
    expect(yearMonth(2026, 3)).toBe('2026-03');
    expect(yearMonth(2026, 12)).toBe('2026-12');
  });

  it('offers next year down to eight back, newest first, plus a chosen year outside', () => {
    expect(yearChoices(2026, 2026)).toEqual([2027, 2026, 2025, 2024, 2023, 2022, 2021, 2020, 2019, 2018]);
    expect(yearChoices(2026, 2010).at(-1)).toBe(2010);
    expect(yearChoices(2026, 2030)[0]).toBe(2030);
  });
});

describe('dates', () => {
  it('knows a real date', () => {
    expect(isIsoDate('2026-02-28')).toBe(true);
    expect(isIsoDate('2026-02-30')).toBe(false);
    expect(isIsoDate('2026-2-3')).toBe(false);
    expect(isIsoDate(undefined)).toBe(false);
  });

  it('counts days', () => {
    expect(daysBetween('2026-03-01', '2026-03-31')).toBe(30);
    expect(daysBetween('2024-01-01', '2024-12-31')).toBe(365);
    expect(daysBetween('2026-03-10', '2026-03-01')).toBe(-9);
  });

  it('names what the API would refuse', () => {
    expect(rangeProblem('2026-03-01', '2026-03-31', false)).toBeNull();
    expect(rangeProblem('2026-04-01', '2026-03-31', false)).toBe('order');
    // 366 days inclusive is the limit: 2025-01-01 to 2026-01-01.
    expect(rangeProblem('2025-01-01', '2026-01-01', false)).toBeNull();
    expect(rangeProblem('2025-01-01', '2026-01-02', false)).toBe('tooLong');
    expect(rangeProblem('2025-12-01', '2026-01-31', true)).toBe('twoYears');
    expect(rangeProblem('2025-12-01', '2026-01-31', false)).toBeNull();
  });

  it('finds the first day of the month and of the year, and the last of the month', () => {
    expect(firstOfMonth('2026-11-19')).toBe('2026-11-01');
    expect(firstOfYear('2026-11-19')).toBe('2026-01-01');
    expect(lastOfMonth('2026-11-19')).toBe('2026-11-30');
    expect(lastOfMonth('2024-02-10')).toBe('2024-02-29');
    expect(lastOfMonth('2026-12-01')).toBe('2026-12-31');
  });
});
