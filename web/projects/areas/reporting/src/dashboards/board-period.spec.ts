import { lastDayOf, monthlyAsOfOf, monthsOf, periodDates, periodOf, periodQuery, periodUrl } from './board-period';

describe('periodOf (BR-REP-024, ?anio= and ?mes=)', () => {
  const today = '2026-12-08';

  it('takes a year from 2026 to the current one and a month that has started', () => {
    expect(periodOf('2026', '3', today)).toEqual({ year: 2026, month: 3 });
    expect(periodOf('2026', '12', today)).toEqual({ year: 2026, month: 12 });
    expect(periodOf(undefined, undefined, today)).toEqual({ year: 2026, month: null });
  });

  it('never sends what the API would refuse', () => {
    expect(periodOf('2025', '3', today)).toEqual({ year: 2026, month: 3 });
    expect(periodOf('2027', undefined, today)).toEqual({ year: 2026, month: null });
    expect(periodOf('x', '13', today)).toEqual({ year: 2026, month: null });
    expect(periodOf('2026', '0', today)).toEqual({ year: 2026, month: null });
    expect(periodOf('2027', '2', '2027-01-15')).toEqual({ year: 2027, month: null });
  });
});

describe('the period as a request and as a URL', () => {
  it('sends the month only when one is chosen', () => {
    expect(periodQuery({ year: 2026, month: null })).toEqual({ year: 2026 });
    expect(periodQuery({ year: 2026, month: 11 })).toEqual({ year: 2026, month: 11 });
    expect(periodUrl({ year: 2026, month: null })).toEqual({ anio: '2026' });
    expect(periodUrl({ year: 2026, month: 11 })).toEqual({ anio: '2026', mes: '11' });
  });
});

describe('monthsOf', () => {
  it('lists the months that have started', () => {
    expect(monthsOf(2026, '2026-03-02')).toEqual([1, 2, 3]);
    expect(monthsOf(2025, '2026-03-02')).toHaveLength(12);
    expect(monthsOf(2027, '2026-03-02')).toEqual([]);
  });
});

describe('periodDates and the monthly card', () => {
  const today = '2026-12-08';

  it('cuts the range at today', () => {
    expect(periodDates({ year: 2026, month: null }, today)).toEqual({ from: '2026-01-01', to: '2026-12-08' });
    expect(periodDates({ year: 2026, month: 12 }, today)).toEqual({ from: '2026-12-01', to: '2026-12-08' });
    expect(periodDates({ year: 2026, month: 2 }, today)).toEqual({ from: '2026-02-01', to: '2026-02-28' });
    expect(lastDayOf(2028, 2)).toBe('2028-02-29');
  });

  it('asks UC-REP-007 up to the end of the range, nothing at today', () => {
    expect(monthlyAsOfOf({ year: 2026, month: null }, today)).toBeNull();
    expect(monthlyAsOfOf({ year: 2026, month: 12 }, today)).toBeNull();
    expect(monthlyAsOfOf({ year: 2026, month: 3 }, today)).toBe('2026-03-31');
    expect(monthlyAsOfOf({ year: 2025, month: null }, today)).toBe('2025-12-31');
  });
});
