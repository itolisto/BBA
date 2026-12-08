import type { ColumnChartSeries } from '@bba/ui';

/** One month of UC-REP-007's answer, as far as the chart needs it. */
export interface MonthFigures {
  readonly month: string;
  readonly to: string;
  readonly netSales: number;
  readonly result: number;
  /** The month's figures in the year's budget in force (UC-REP-007, slice 18d); null or absent without `budget.read` or a version. */
  readonly budget?: { readonly netSales: number; readonly result: number } | null;
}

/** The labels the chart needs, translated by the page: the short month names (index 0 is January) and the cut month's form. */
export interface MonthLabels {
  readonly short: readonly string[];
  readonly cut: (month: string, day: number) => string;
}

/** The last day of a month (1-12), by UTC arithmetic so no time zone moves it. */
export function lastDayOf(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/**
 * A month's label on the chart and in its table: "ene" … "dic", and the month `asOf` cuts before its end "dic (al 1)" (UseCase-REP.md,
 * "Web of slice 11b"). A month is cut when its `to` is not its last day.
 */
export function monthLabel(month: MonthFigures, labels: MonthLabels): string {
  const { short, day } = monthParts(month, labels);
  return day === null ? short : labels.cut(short, day);
}

/**
 * A month's label under its column: the short name, and the cut month's marked "dic*", short enough that the axis never drops its
 * neighbour for it (stage 3; the caption says where the asterisk stops, `cutNote`). The tooltip and the table keep `monthLabel`.
 */
export function monthAxisLabel(month: MonthFigures, labels: MonthLabels): string {
  const { short, day } = monthParts(month, labels);
  return day === null ? short : `${short}*`;
}

/** The cut month's short name and day, for the caption's note on the asterisk; null when the last month is whole. */
export function cutOf(months: readonly MonthFigures[], labels: MonthLabels): { month: string; day: number } | null {
  const last = months.at(-1);
  if (!last) return null;
  const { short, day } = monthParts(last, labels);
  return day === null ? null : { month: short, day };
}

/** The short name and, for a month `asOf` cuts before its end, the day it stops at. */
function monthParts(month: MonthFigures, labels: MonthLabels): { short: string; day: number | null } {
  const [year, number] = month.month.split('-').map(Number);
  const short = labels.short[number - 1] ?? month.month;
  const day = Number(month.to.slice(8, 10));
  return { short, day: day === lastDayOf(year, number) ? null : day };
}

/** The series' names, translated by the card: the actual's two and, when the answer carries the budget, the plan's two. */
export interface MonthlyNames {
  readonly netSales: string;
  readonly result: string;
  readonly budgetNetSales: string;
  readonly budgetResult: string;
}

/**
 * "Ventas y resultado por mes": a column of net sales per month (`chart-series-1`) and a line of the result (`chart-series-2`) on one
 * axis, in the answer's calendar order. When the answer carries the budget (UC-REP-007, slice 18d, BR-REP-021: every month or none),
 * the budgeted net sales as an outlined column beside each month's and the budgeted result as a dashed line, each in its measure's
 * colour (components.md, "Charts", series styles), in the order net sales, its budget, result, its budget.
 */
export function monthlySeries(months: readonly MonthFigures[], names: MonthlyNames): ColumnChartSeries[] {
  const actual = (key: 'netSales' | 'result') => months.map((month) => month[key]);
  const planned = (key: 'netSales' | 'result') => months.map((month) => month.budget?.[key] ?? 0);
  const withBudget = months.length > 0 && months.every((month) => month.budget);
  const sales: ColumnChartSeries = {
    key: 'netSales',
    label: names.netSales,
    kind: 'column',
    color: 'chart-series-1',
    values: actual('netSales')
  };
  const result: ColumnChartSeries = { key: 'result', label: names.result, kind: 'line', color: 'chart-series-2', values: actual('result') };
  if (!withBudget) return [sales, result];
  return [
    sales,
    {
      key: 'budgetNetSales',
      label: names.budgetNetSales,
      kind: 'column',
      color: 'chart-series-1',
      style: 'outlined',
      values: planned('netSales')
    },
    result,
    { key: 'budgetResult', label: names.budgetResult, kind: 'line', color: 'chart-series-2', style: 'dashed', values: planned('result') }
  ];
}

/** "Comparación de años" (UC-REP-005): per year a column of net sales (`chart-series-1`) and one of the result (`chart-series-2`). */
export function yearsSeries(
  years: readonly { netSales: number; result: number }[],
  names: { netSales: string; result: string }
): ColumnChartSeries[] {
  return [
    { key: 'netSales', label: names.netSales, kind: 'column', color: 'chart-series-1', values: years.map((year) => year.netSales) },
    { key: 'result', label: names.result, kind: 'column', color: 'chart-series-2', values: years.map((year) => year.result) }
  ];
}

/** The board's `asOf` for its monthly chart: December 31 of a past year, none for the current year (the server's today). */
export function boardMonthlyAsOf(year: number, currentYear: number): string | null {
  return year === currentYear ? null : `${year}-12-31`;
}
