import type { BusinessLineMatrixResponse, MatrixColumn, MatrixFigures } from '@bba/api';

/** The value of `?linea=` that stands for the column "Sin línea asignada" (it has no line id). */
export const NO_LINE = 'none';

/** BR-REP-023's 13 rows, in the order the matrix shows them, each with how it is written and whether it is a sum (stressed). */
export interface MatrixRowDef {
  readonly key: keyof MatrixFigures;
  readonly kind: 'money' | 'percent';
  readonly sum: boolean;
}

export const MATRIX_ROWS: readonly MatrixRowDef[] = [
  { key: 'goodsSales', kind: 'money', sum: false },
  { key: 'servicesSales', kind: 'money', sum: false },
  { key: 'returnsAndDiscounts', kind: 'money', sum: false },
  { key: 'netSales', kind: 'money', sum: true },
  { key: 'productCost', kind: 'money', sum: false },
  { key: 'serviceCost', kind: 'money', sum: false },
  { key: 'otherCosts', kind: 'money', sum: false },
  { key: 'costOfSales', kind: 'money', sum: true },
  { key: 'grossProfit', kind: 'money', sum: true },
  { key: 'operatingExpenses', kind: 'money', sum: true },
  { key: 'operatingResult', kind: 'money', sum: true },
  { key: 'operatingMarginBp', kind: 'percent', sum: false },
  { key: 'salesShareBp', kind: 'percent', sum: false }
];

/** The key of a column in the screen: its line's id, or {@link NO_LINE}. */
export function columnKey(column: MatrixColumn): string {
  return column.line?.id ?? NO_LINE;
}

/**
 * The columns the screen shows for `?linea=` (UC-REP-018 A4): every column with the chosen "Todas las líneas"; with one line only its
 * column, and no "Total" nor bars. A `linea` that names no column is "Todas las líneas".
 */
export function chosenColumns(
  response: BusinessLineMatrixResponse,
  linea: string | undefined
): { columns: readonly MatrixColumn[]; single: MatrixColumn | null } {
  const single = linea ? (response.columns.find((column) => columnKey(column) === linea) ?? null) : null;
  return { columns: single ? [single] : response.columns, single };
}

/** The figures the four tiles show: the chosen line's column, or the company's total. */
export function tileFigures(response: BusinessLineMatrixResponse, single: MatrixColumn | null): MatrixFigures {
  return single ? single.figures : response.total;
}

/** Whether the range has no movement at all (A1): every sales and cost row of the total is 0. */
export function isEmpty(response: BusinessLineMatrixResponse): boolean {
  const total = response.total;
  return [total.goodsSales, total.servicesSales, total.returnsAndDiscounts, total.costOfSales, total.operatingExpenses].every(
    (v) => v === 0
  );
}

/** One bar of "Aporte al resultado operativo": each column's operating result, with its label. */
export function contributions(response: BusinessLineMatrixResponse, unassigned: string): { label: string; value: number }[] {
  return response.columns.map((column) => ({
    label: column.line ? `${column.line.code} ${column.line.name}` : unassigned,
    value: column.figures.operatingResult
  }));
}
