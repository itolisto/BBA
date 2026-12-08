import { boardMonthlyAsOf, cutOf, lastDayOf, monthAxisLabel, monthLabel, monthlySeries, yearsSeries } from './monthly';

const LABELS = {
  short: ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'],
  cut: (month: string, day: number) => `${month} (al ${day})`
};

const NAMES = {
  netSales: 'Ventas netas',
  result: 'Resultado',
  budgetNetSales: 'Presupuesto ventas',
  budgetResult: 'Presupuesto resultado'
};

const month = (yearMonth: string, to: string, netSales = 0, result = 0) => ({ month: yearMonth, to, netSales, result });

describe('lastDayOf', () => {
  it('knows the months and leap years', () => {
    expect(lastDayOf(2026, 1)).toBe(31);
    expect(lastDayOf(2026, 2)).toBe(28);
    expect(lastDayOf(2028, 2)).toBe(29);
    expect(lastDayOf(2026, 4)).toBe(30);
    expect(lastDayOf(2026, 12)).toBe(31);
  });
});

describe('monthLabel (UseCase-REP.md, "Web of slice 11b")', () => {
  it('writes a whole month by its short name', () => {
    expect(monthLabel(month('2026-01', '2026-01-31'), LABELS)).toBe('ene');
    expect(monthLabel(month('2026-02', '2026-02-28'), LABELS)).toBe('feb');
    expect(monthLabel(month('2026-12', '2026-12-31'), LABELS)).toBe('dic');
  });

  it('writes the month cut at asOf with its last day', () => {
    expect(monthLabel(month('2026-11', '2026-11-17'), LABELS)).toBe('nov (al 17)');
    expect(monthLabel(month('2026-12', '2026-12-01'), LABELS)).toBe('dic (al 1)');
    expect(monthLabel(month('2026-02', '2026-02-27'), LABELS)).toBe('feb (al 27)');
  });

  it('keeps the raw month when it has no name', () => {
    expect(monthLabel(month('2026-13', '2026-13-15'), LABELS)).toBe('2026-13 (al 15)');
  });
});

describe('monthAxisLabel and cutOf (stage 3: the cut month under its column)', () => {
  it('marks the cut month with an asterisk and leaves a whole month as it is', () => {
    expect(monthAxisLabel(month('2026-12', '2026-12-01'), LABELS)).toBe('dic*');
    expect(monthAxisLabel(month('2026-11', '2026-11-30'), LABELS)).toBe('nov');
  });

  it('names the cut month and its day for the caption, or nothing when the last month is whole', () => {
    expect(cutOf([month('2026-11', '2026-11-30'), month('2026-12', '2026-12-01')], LABELS)).toEqual({ month: 'dic', day: 1 });
    expect(cutOf([month('2026-12', '2026-12-31')], LABELS)).toBeNull();
    expect(cutOf([], LABELS)).toBeNull();
  });
});

describe('monthlySeries', () => {
  it('draws net sales as columns and the result as a line, in the answer order', () => {
    const series = monthlySeries([month('2026-01', '2026-01-31', 1800000, 245000), month('2026-02', '2026-02-28', 1200000, -40000)], NAMES);
    expect(series).toEqual([
      { key: 'netSales', label: 'Ventas netas', kind: 'column', color: 'chart-series-1', values: [1800000, 1200000] },
      { key: 'result', label: 'Resultado', kind: 'line', color: 'chart-series-2', values: [245000, -40000] }
    ]);
  });

  it('adds the budget as an outlined column and a dashed line when the answer carries it (slice 18d)', () => {
    const series = monthlySeries(
      [
        { ...month('2026-01', '2026-01-31', 1800000, 245000), budget: { netSales: 2000000, result: 300000 } },
        { ...month('2026-02', '2026-02-28', 1200000, -40000), budget: { netSales: 1500000, result: -10000 } }
      ],
      NAMES
    );
    expect(series.map((s) => [s.key, s.kind, s.color, s.style ?? 'solid'])).toEqual([
      ['netSales', 'column', 'chart-series-1', 'solid'],
      ['budgetNetSales', 'column', 'chart-series-1', 'outlined'],
      ['result', 'line', 'chart-series-2', 'solid'],
      ['budgetResult', 'line', 'chart-series-2', 'dashed']
    ]);
    expect(series[1].values).toEqual([2000000, 1500000]);
    expect(series[3].values).toEqual([300000, -10000]);
    expect(series[1].label).toBe('Presupuesto ventas');
  });

  it('draws no budget when the answer has none (no budget.read, no version)', () => {
    const series = monthlySeries([{ ...month('2026-01', '2026-01-31', 1800000, 245000), budget: null }], NAMES);
    expect(series.map((s) => s.key)).toEqual(['netSales', 'result']);
  });
});

describe('yearsSeries (UC-REP-005, "Comparación de años")', () => {
  it('groups two columns per year: net sales, then the result', () => {
    const series = yearsSeries(
      [
        { netSales: 5000000, result: 750000 },
        { netSales: 6200000, result: -120000 }
      ],
      { netSales: 'Ventas netas', result: 'Resultado' }
    );
    expect(series.map((s) => [s.key, s.kind, s.color, s.values])).toEqual([
      ['netSales', 'column', 'chart-series-1', [5000000, 6200000]],
      ['result', 'column', 'chart-series-2', [750000, -120000]]
    ]);
  });
});

describe('boardMonthlyAsOf (UC-REP-005)', () => {
  it('asks December 31 of a past year and nothing for the current one', () => {
    expect(boardMonthlyAsOf(2026, 2027)).toBe('2026-12-31');
    expect(boardMonthlyAsOf(2027, 2027)).toBeNull();
  });
});
