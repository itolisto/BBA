import { monthEnd, parseDisplayDate } from './date-text';

describe('parseDisplayDate (DD/MM/YYYY to ISO)', () => {
  it('reads day first', () => {
    expect(parseDisplayDate('03/04/2026')).toBe('2026-04-03');
    expect(parseDisplayDate('3/4/2026')).toBe('2026-04-03');
    expect(parseDisplayDate(' 31/12/2026 ')).toBe('2026-12-31');
  });

  it('knows month lengths and leap years', () => {
    expect(parseDisplayDate('29/02/2028')).toBe('2028-02-29');
    expect(parseDisplayDate('29/02/2026')).toBeNull();
    expect(parseDisplayDate('30/02/2028')).toBeNull();
    expect(parseDisplayDate('31/04/2026')).toBeNull();
    expect(parseDisplayDate('29/02/2100')).toBeNull();
  });

  it('refuses anything else', () => {
    for (const text of ['', '2026-04-03', '32/01/2026', '01/13/2026', '1/1/26', 'ayer']) expect(parseDisplayDate(text), text).toBeNull();
  });
});

describe('monthEnd', () => {
  it('gives the last day of a month', () => {
    expect(monthEnd('2026-11')).toBe('2026-11-30');
    expect(monthEnd('2026-12')).toBe('2026-12-31');
    expect(monthEnd('2026-02')).toBe('2026-02-28');
    expect(monthEnd('2028-02')).toBe('2028-02-29');
  });
});
