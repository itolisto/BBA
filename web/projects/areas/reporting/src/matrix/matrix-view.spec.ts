import type { BusinessLineMatrixResponse, MatrixColumn, MatrixFigures } from '@bba/api';
import { NO_LINE, MATRIX_ROWS, chosenColumns, columnKey, contributions, isEmpty, tileFigures } from './matrix-view';

const figures = (netSales: number, operatingResult: number): MatrixFigures => ({
  goodsSales: netSales,
  servicesSales: 0,
  returnsAndDiscounts: 0,
  netSales,
  productCost: 0,
  serviceCost: 0,
  otherCosts: 0,
  costOfSales: 0,
  grossProfit: netSales,
  operatingExpenses: 0,
  operatingResult,
  operatingMarginBp: null,
  salesShareBp: null
});

const transport: MatrixColumn = { line: { id: 'a', code: '01', name: 'Transporte', active: true }, figures: figures(300, 200) };
const corporate: MatrixColumn = { line: { id: 'b', code: '08', name: 'Corporativo', active: true }, figures: figures(0, -50) };
const none: MatrixColumn = { line: null, figures: figures(0, 0) };
const response = (columns: MatrixColumn[], total: MatrixFigures): BusinessLineMatrixResponse => ({
  year: 2026,
  month: null,
  from: '2026-01-01',
  to: '2026-12-08',
  preliminary: true,
  columns,
  total,
  accounts: null
});

describe('the business-line matrix view (UC-REP-018)', () => {
  const all = response([transport, corporate, none], figures(300, 150));

  it('has the 13 rows of BR-REP-023', () => {
    expect(MATRIX_ROWS).toHaveLength(13);
    expect(MATRIX_ROWS.filter((row) => row.kind === 'percent').map((row) => row.key)).toEqual(['operatingMarginBp', 'salesShareBp']);
  });

  it('shows every column, or one line alone (A4)', () => {
    expect(chosenColumns(all, undefined).columns).toHaveLength(3);
    expect(chosenColumns(all, undefined).single).toBeNull();
    const one = chosenColumns(all, 'b');
    expect(one.columns).toEqual([corporate]);
    expect(one.single).toBe(corporate);
    expect(chosenColumns(all, NO_LINE).single).toBe(none);
    expect(chosenColumns(all, 'zzz').single).toBeNull();
    expect(columnKey(none)).toBe(NO_LINE);
  });

  it('shows the chosen line in the tiles, else the company', () => {
    expect(tileFigures(all, null).netSales).toBe(300);
    expect(tileFigures(all, corporate).operatingResult).toBe(-50);
  });

  it('draws one bar per column, signed', () => {
    expect(contributions(all, 'Sin línea asignada')).toEqual([
      { label: '01 Transporte', value: 200 },
      { label: '08 Corporativo', value: -50 },
      { label: 'Sin línea asignada', value: 0 }
    ]);
  });

  it('knows a range without movement (A1)', () => {
    expect(isEmpty(response([none], figures(0, 0)))).toBe(true);
    expect(isEmpty(all)).toBe(false);
  });
});
