import { comparisonFits, comparisonParam, incomeComparison, sheetComparison } from './compare';

describe('the comparative in the URL (BR-FIN-010)', () => {
  const months = { year: 2026, from: 3, to: 5 };
  const november = { year: 2026, from: 1, to: 11 };

  it('defaults to the same months a year earlier, and to the December before for a balance sheet', () => {
    expect(incomeComparison(undefined, months)).toEqual({ choice: 'default', range: { year: 2025, from: 3, to: 5 } });
    expect(sheetComparison(undefined, november)).toEqual({ choice: 'default', range: { year: 2025, from: 1, to: 12 } });
  });

  it('reads a removed comparative and a chosen period', () => {
    expect(incomeComparison('no', months)).toEqual({ choice: 'none', range: null });
    expect(incomeComparison('2026-01:2026-02', months)).toEqual({ choice: 'other', range: { year: 2026, from: 1, to: 2 } });
    expect(sheetComparison('no', november)).toEqual({ choice: 'none', range: null });
    expect(sheetComparison('2026-06', november)).toEqual({ choice: 'other', range: { year: 2026, from: 1, to: 6 } });
  });

  it('takes the default for anything else', () => {
    for (const text of ['2025-01:2026-02', '2026-03:2026-01', '2026-13:2026-14', 'x', '']) {
      expect(incomeComparison(text, months).choice, text).toBe('default');
    }
    for (const text of ['2026-13', '2026', 'x']) expect(sheetComparison(text, november).choice, text).toBe('default');
  });

  it('writes the URL value: none for the default', () => {
    expect(comparisonParam('default', { year: 2025, from: 3, to: 5 }, false)).toBeNull();
    expect(comparisonParam('none', null, false)).toBe('no');
    expect(comparisonParam('other', { year: 2026, from: 1, to: 2 }, false)).toBe('2026-01:2026-02');
    expect(comparisonParam('other', { year: 2026, from: 1, to: 6 }, true)).toBe('2026-06');
  });

  it('knows a comparative must end before the statement', () => {
    expect(comparisonFits({ year: 2026, from: 1, to: 2 }, months, false)).toBe(true);
    expect(comparisonFits({ year: 2026, from: 1, to: 3 }, months, false)).toBe(false);
    expect(comparisonFits({ year: 2026, from: 1, to: 10 }, november, true)).toBe(true);
    expect(comparisonFits({ year: 2026, from: 1, to: 11 }, november, true)).toBe(false);
  });
});
