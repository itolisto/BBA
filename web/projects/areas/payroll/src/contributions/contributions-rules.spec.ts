import { describe, expect, it } from 'vitest';
import { isPaid, monthChoices, monthLabel, previousMonth } from './contributions-rules';

describe('contribution payments', () => {
  it('names the month before today, across a year', () => {
    expect(previousMonth('2026-12-12')).toBe('2026-11');
    expect(previousMonth('2026-01-03')).toBe('2025-12');
  });

  it('lists the months newest first from today', () => {
    const months = monthChoices('2026-02-10', 4);
    expect(months).toEqual(['2026-02', '2026-01', '2025-12', '2025-11']);
  });

  it('shows a month as MM/YYYY', () => {
    expect(monthLabel('2026-11')).toBe('11/2026');
  });

  it('voids only a paid payment', () => {
    expect(isPaid('PAGADO')).toBe(true);
    expect(isPaid('ANULADO')).toBe(false);
  });
});
