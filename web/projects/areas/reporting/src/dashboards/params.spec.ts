import { asOfOf, boardYearOf, boardYears, dayBefore } from './params';

describe('asOfOf (UC-REP-003 ?fecha=)', () => {
  const today = '2026-11-30';

  it('takes a real date from 2026-01-01 to today', () => {
    expect(asOfOf('2026-10-15', today)).toBe('2026-10-15');
    expect(asOfOf('2026-01-01', today)).toBe('2026-01-01');
    expect(asOfOf(today, today)).toBe(today);
  });

  it('falls back to today for what the API would refuse', () => {
    expect(asOfOf(undefined, today)).toBe(today);
    expect(asOfOf('', today)).toBe(today);
    expect(asOfOf('2025-12-31', today)).toBe(today);
    expect(asOfOf('2026-12-01', today)).toBe(today);
    expect(asOfOf('2026-02-30', today)).toBe(today);
    expect(asOfOf('30/11/2026', today)).toBe(today);
  });
});

describe('boardYearOf (UC-REP-005 ?anio=)', () => {
  it('takes a year from 2026 to the current one', () => {
    expect(boardYearOf('2026', 2027)).toBe(2026);
    expect(boardYearOf('2027', 2027)).toBe(2027);
  });

  it('falls back to the current year for what the API would refuse', () => {
    expect(boardYearOf(undefined, 2027)).toBe(2027);
    expect(boardYearOf('2025', 2027)).toBe(2027);
    expect(boardYearOf('2028', 2027)).toBe(2027);
    expect(boardYearOf('x', 2027)).toBe(2027);
    expect(boardYearOf('2026.5', 2027)).toBe(2027);
  });

  it('offers the current year down to 2026', () => {
    expect(boardYears(2026)).toEqual([2026]);
    expect(boardYears(2028)).toEqual([2028, 2027, 2026]);
  });
});

describe('dayBefore', () => {
  it('steps back across months and years', () => {
    expect(dayBefore('2026-09-01')).toBe('2026-08-31');
    expect(dayBefore('2026-03-01')).toBe('2026-02-28');
    expect(dayBefore('2027-01-01')).toBe('2026-12-31');
    expect(dayBefore('2026-11-30')).toBe('2026-11-29');
  });
});
