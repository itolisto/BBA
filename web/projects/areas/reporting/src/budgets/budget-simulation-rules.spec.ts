import { describe, expect, it } from 'vitest';
import {
  ALL_MONTHS,
  MAX_RECORD_BYTES,
  NEUTRAL,
  bpToPercent,
  distinctCells,
  monthsOf,
  percentToBp,
  simulationRecord,
  simulationRequest,
  unitsToThousandths,
  wholeYear
} from './budget-simulation-rules';

const A = '0193a5c2-8a00-7b10-9c01-0000000000a1';
const B = '0193a5c2-8a00-7b10-9c01-0000000000a2';
const D = '0193a5c2-8a00-7b10-9c01-0000000000d1';

describe('percentages as basis points (BR-REP-035)', () => {
  it('reads whole and decimal percentages by their digits', () => {
    expect(percentToBp('5')).toBe(500);
    expect(percentToBp('5,25')).toBe(525);
    expect(percentToBp('-2.5')).toBe(-250);
    expect(percentToBp('+10')).toBe(1000);
    expect(percentToBp(' 0 ')).toBe(0);
    // No floating point: 1.15 * 100 is 114.99999999999999 in floating point.
    expect(percentToBp('1.15')).toBe(115);
  });

  it('refuses a shape or a range the API refuses', () => {
    expect(percentToBp('')).toBeNull();
    expect(percentToBp('5%')).toBeNull();
    expect(percentToBp('1.234')).toBeNull();
    expect(percentToBp('-100.01')).toBeNull();
    expect(percentToBp('1000.01')).toBeNull();
    expect(percentToBp('-100')).toBe(-10_000);
    expect(percentToBp('1000')).toBe(100_000);
  });

  it('writes basis points back as a percentage', () => {
    expect(bpToPercent(500)).toBe('5');
    expect(bpToPercent(525)).toBe('5.25');
    expect(bpToPercent(-250)).toBe('-2.5');
    expect(bpToPercent(0)).toBe('0');
  });

  it('reads units in thousandths', () => {
    expect(unitsToThousandths('1.5')).toBe(1500);
    expect(unitsToThousandths('2')).toBe(2000);
    expect(unitsToThousandths('0,250')).toBe(250);
    expect(unitsToThousandths('1.2345')).toBeNull();
    expect(unitsToThousandths('x')).toBeNull();
  });
});

describe('months', () => {
  it('sorts the picked months and ignores what is not a month', () => {
    expect(monthsOf(['12', '3', '1', 'x', '13'])).toEqual([1, 3, 12]);
    expect(wholeYear(ALL_MONTHS)).toBe(true);
    expect(wholeYear([1, 2, 3])).toBe(false);
  });
});

describe('the request and the record of a simulation (UC-REP-045)', () => {
  const rows = [
    { accountId: A, costCenterId: D, businessLineId: null, months: Array<number>(12).fill(100_000) },
    { accountId: B, costCenterId: null, businessLineId: undefined, months: Array<number>(12).fill(0) }
  ];

  it('sends the rows as they are and the neutral adjustment over the whole year', () => {
    const request = simulationRequest(2027, rows, NEUTRAL);
    expect(request.year).toBe(2027);
    expect(request.rows).toHaveLength(2);
    expect(request.rows[1].businessLineId).toBeNull();
    expect(request.adjustment).toEqual({ kind: 'PERCENT', value: 0, months: ALL_MONTHS });
    expect(request.spread).toBe('MONTHLY');
  });

  it('sends an exception with its dimensions only and the price with its units', () => {
    const request = simulationRequest(2027, rows, {
      ...NEUTRAL,
      exceptions: [
        {
          accountId: A,
          cells: [{ costCenterId: D, businessLineId: null }],
          kind: 'PERCENT',
          value: -1000,
          price: null,
          units: null,
          months: [4, 3]
        },
        { accountId: B, cells: null, kind: 'PRICE', value: null, price: 333, units: 1500, months: [5] }
      ]
    });
    const [percent, price] = request.exceptions as unknown as Record<string, unknown>[];
    expect(percent).toEqual({
      accountId: A,
      cells: [{ costCenterId: D, businessLineId: null }],
      kind: 'PERCENT',
      value: -1000,
      months: [3, 4]
    });
    expect(price).toEqual({ accountId: B, kind: 'PRICE', price: 333, units: 1500, months: [5] });
  });

  it('lists each cell of the base once', () => {
    expect(distinctCells([...rows, rows[0]])).toHaveLength(2);
  });

  it('keeps the parameters without the rows, and fits the cap of 64 KB', () => {
    const base = { baseYear: 2026, decemberBasis: 'AVERAGE', families: [4, 5, 6], costCenterId: null, businessLineId: null };
    const small = simulationRecord(2027, base, NEUTRAL);
    expect(small['rows']).toBeUndefined();
    expect(small['base']).toEqual(base);
    const cells = Array.from({ length: 2000 }, (_, index) => ({
      accountId: A,
      costCenterId: `0193a5c2-8a00-7b10-9c01-${String(index).padStart(12, '0')}`,
      businessLineId: null
    }));
    const big = simulationRecord(2027, base, { ...NEUTRAL, groups: [{ cells, rate: 500 }] });
    expect(JSON.stringify(big).length).toBeLessThanOrEqual(MAX_RECORD_BYTES);
    expect((big['groups'] as { cells: number }[])[0].cells).toBe(2000);
  });
});
