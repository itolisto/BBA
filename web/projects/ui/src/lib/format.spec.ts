import { formatCount, formatDate, formatMoney, todayInGuatemala } from './format';

describe('formatMoney (integer cents, ADR-0005)', () => {
  it('shows two decimals and groups thousands', () => {
    expect(formatMoney(0)).toBe('0.00');
    expect(formatMoney(5)).toBe('0.05');
    expect(formatMoney(12500)).toBe('125.00');
    expect(formatMoney(123456)).toBe('1,234.56');
    expect(formatMoney(100000000000)).toBe('1,000,000,000.00');
  });

  it('keeps the exact cents of the largest amount of a line', () => {
    expect(formatMoney(1_000_000_000_000)).toBe('10,000,000,000.00');
    expect(formatMoney(999_999_999_999)).toBe('9,999,999,999.99');
  });

  it('writes a negative as text', () => {
    expect(formatMoney(-12345)).toBe('-123.45');
  });
});

describe('formatDate and todayInGuatemala', () => {
  it('turns ISO into DD/MM/YYYY without a time zone shift', () => {
    expect(formatDate('2026-03-09')).toBe('09/03/2026');
  });

  it('uses the Guatemala calendar, not the UTC one', () => {
    // 05:00 UTC on 1 January is 23:00 on 31 December in Guatemala (UTC-6).
    expect(todayInGuatemala(new Date('2027-01-01T05:00:00Z'))).toBe('2026-12-31');
    expect(todayInGuatemala(new Date('2027-01-01T06:30:00Z'))).toBe('2027-01-01');
  });

  it('counts whole numbers with grouping', () => {
    expect(formatCount(1250)).toBe('1,250');
  });
});
