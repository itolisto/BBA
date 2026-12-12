import { describe, expect, it } from 'vitest';
import { canMoveFirstPeriod, instalmentMonths, isPeriodEnd } from './instalment-rules';

describe('instalment rules (UC-SAL-047, UC-SAL-048)', () => {
  it('offers the months around today, latest first', () => {
    const months = instalmentMonths('2026-12-12');
    expect(months[0]).toBe('2027-02');
    expect(months).toContain('2026-12');
    expect(months.at(-1)).toBe('2026-06');
    expect(months.length).toBe(9);
  });

  it('knows a pay period end', () => {
    expect(isPeriodEnd('2026-12-15')).toBe(true);
    expect(isPeriodEnd('2026-12-31')).toBe(true);
    expect(isPeriodEnd('2028-02-29')).toBe(true);
    expect(isPeriodEnd('2027-02-27')).toBe(false);
    expect(isPeriodEnd('2026-12-16')).toBe(false);
    expect(isPeriodEnd('')).toBe(false);
  });

  it('moves the first period only while nothing is deducted', () => {
    expect(canMoveFirstPeriod({ deducted: 0 })).toBe(true);
    expect(canMoveFirstPeriod({ deducted: 1 })).toBe(false);
  });
});
