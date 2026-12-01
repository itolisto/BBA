import {
  formatAmount,
  formatAxisMoney,
  formatQuantity,
  formatInstant,
  formatCount,
  formatDate,
  formatMoney,
  todayInGuatemala
} from './format';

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

describe('formatInstant', () => {
  it('shows Guatemala time, a 24-hour clock and the four-digit year', () => {
    expect(formatInstant('2026-11-20T19:53:07Z')).toBe('20/11/2026 13:53');
    expect(formatInstant('2026-11-20T19:53:07Z', true)).toBe('20/11/2026 13:53:07');
    expect(formatInstant('2027-01-01T05:59:59Z')).toBe('31/12/2026 23:59');
  });
});

describe('formatQuantity', () => {
  it('shows whole units grouped and only the decimals a quantity has', () => {
    expect(formatQuantity(1250000)).toBe('1,250');
    expect(formatQuantity(12500)).toBe('12.5');
    expect(formatQuantity(250)).toBe('0.25');
    expect(formatQuantity(1)).toBe('0.001');
    expect(formatQuantity(0)).toBe('0');
    expect(formatQuantity(-3000)).toBe('-3');
  });
});

describe('formatAmount and formatAxisMoney (the charts)', () => {
  it('writes the sign before the currency', () => {
    expect(formatAmount(123400)).toBe('Q 1,234.00');
    expect(formatAmount(-123400)).toBe('-Q 1,234.00');
    expect(formatAmount(0)).toBe('Q 0.00');
  });

  it('writes an axis under Q 10,000 in full, with cents only when a tick has them', () => {
    expect(formatAxisMoney([0, 200000, 400000, 600000])).toEqual(['Q 0', 'Q 2,000', 'Q 4,000', 'Q 6,000']);
    expect(formatAxisMoney([-5, 0, 5])).toEqual(['-Q 0.05', 'Q 0.00', 'Q 0.05']);
  });

  it('writes a larger axis compact, in thousands or millions, one style for every tick', () => {
    expect(formatAxisMoney([-5000000, 0, 5000000, 10000000, 15000000])).toEqual(['-Q 50 mil', 'Q 0', 'Q 50 mil', 'Q 100 mil', 'Q 150 mil']);
    expect(formatAxisMoney([0, 25000000, 50000000, 75000000, 100000000, 125000000])).toEqual([
      'Q 0',
      'Q 0.25 M',
      'Q 0.50 M',
      'Q 0.75 M',
      'Q 1.00 M',
      'Q 1.25 M'
    ]);
  });
});
