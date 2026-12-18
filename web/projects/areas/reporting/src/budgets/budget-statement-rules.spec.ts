import { describe, expect, it } from 'vitest';
import { extraSalesOf, figureOf, goalOutcome, marginText, rowClass, showsOriginal } from './budget-statement-rules';

describe('the budgeted income statement (UC-REP-046)', () => {
  it('stands out the subtotals and the result', () => {
    expect(rowClass('RESULT_BEFORE_TAX')).toBe('result');
    expect(rowClass('GROSS_PROFIT')).toBe('computed');
    expect(rowClass('NET_SALES')).toBe('computed');
    expect(rowClass('COST_OF_SALES')).toBe('section');
  });

  it('shows the original only when some section carries it', () => {
    expect(showsOriginal([{ original: null }, {}])).toBe(false);
    expect(showsOriginal([{ original: 0 }])).toBe(true);
  });

  it('reads a surplus, a met goal and a shortfall by the sign of the difference', () => {
    expect(goalOutcome({ difference: 1 })).toBe('SURPLUS');
    expect(goalOutcome({ difference: 0 })).toBe('MET');
    expect(goalOutcome({ difference: -100_000 })).toBe('SHORTFALL');
  });

  it('keeps a missing figure and a missing extra sales as null', () => {
    expect(figureOf(undefined)).toBeNull();
    expect(figureOf(0)).toBe(0);
    expect(extraSalesOf({})).toBeNull();
    expect(extraSalesOf({ extraSales: 333_334 })).toBe(333_334);
  });

  it('writes the margin in percent from basis points', () => {
    expect(marginText(3000)).toBe('30');
    expect(marginText(3333)).toBe('33.33');
    expect(marginText(4050)).toBe('40.5');
    expect(marginText(-250)).toBe('-2.5');
    expect(marginText(null)).toBeNull();
  });
});
