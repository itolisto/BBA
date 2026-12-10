import type { CashFlowActivityFigure, CashFlowFigure, CashFlowResponse } from '@bba/api';

export type Activity = CashFlowActivityFigure['activity'];
/** What UC-FIN-012 takes as `bucket`: the three activities and the two parts of the cash outside them. */
export type Bucket = Activity | 'SIN_CLASIFICAR' | 'SALDOS_APERTURA';
export type Direction = 'IN' | 'OUT';

export const ACTIVITIES: readonly Activity[] = ['OPERACION', 'INVERSION', 'FINANCIAMIENTO'];

export type RowKind = 'opening' | 'activity' | 'rubro' | 'direction' | 'unclassified' | 'openingEntries' | 'netChange' | 'closing';

/**
 * One row of the statement, a figure for each month of the range and one for the range (UC-FIN-011 step 6). A row that names a
 * `bucket` opens the movements behind its figure (UC-FIN-012) from any month's cell; the cash rows (opening, net change, closing)
 * open nothing. Outflows are negative, so a rubro's inflow and outflow rows add up to its net.
 */
export interface FlowRow {
  readonly key: string;
  readonly kind: RowKind;
  /** The rubro's name; absent on a row the screen names itself. */
  readonly label?: string;
  readonly code?: string;
  readonly activity?: Activity;
  readonly cells: readonly number[];
  readonly total: number;
  readonly bucket?: Bucket;
  readonly rubroId?: string;
  readonly direction?: Direction;
}

type Pick = (figure: CashFlowFigure) => number;
const net: Pick = (figure) => figure.net;
const inflow: Pick = (figure) => figure.inflow;
const outflow: Pick = (figure) => -figure.outflow;

const ZERO: CashFlowFigure = { inflow: 0, outflow: 0, net: 0 };

/** Every month's figure of one thing, then the range's own. */
function series(
  report: CashFlowResponse,
  of: (month: CashFlowResponse['months'][number]) => CashFlowFigure | undefined,
  total: CashFlowFigure | undefined,
  pick: Pick
) {
  return { cells: report.months.map((month) => pick(of(month) ?? ZERO)), total: pick(total ?? ZERO) };
}

const isZero = (cells: readonly number[], total: number): boolean => cells.every((cell) => cell === 0) && total === 0;

/** The two direction rows under a figure that opens movements, shown when the screen asks for the gross figures. */
function directions(
  parent: Omit<FlowRow, 'cells' | 'total' | 'kind' | 'key' | 'direction'>,
  key: string,
  report: CashFlowResponse,
  of: (month: CashFlowResponse['months'][number]) => CashFlowFigure | undefined,
  total: CashFlowFigure | undefined
): FlowRow[] {
  return (
    [
      ['IN', inflow],
      ['OUT', outflow]
    ] as const
  ).map(([direction, pick]) => ({
    ...parent,
    key: `${key}:${direction}`,
    kind: 'direction' as const,
    direction,
    ...series(report, of, total, pick)
  }));
}

/**
 * The statement's rows for a range (UC-FIN-011 step 6), in the order the user reads it: the opening cash, each activity with the
 * rubros that had cash in the range, "Sin clasificar" and "Saldos de apertura" when they hold any, the net change and the closing
 * cash. With `gross` each figure that opens movements is followed by its inflows and outflows.
 */
export function buildRows(report: CashFlowResponse, gross: boolean): FlowRow[] {
  const rows: FlowRow[] = [];
  rows.push({ key: 'opening', kind: 'opening', cells: report.months.map((month) => month.opening), total: report.totals.opening });

  for (const activity of ACTIVITIES) {
    const figureOf = (month: CashFlowResponse['months'][number]) => month.activities.find((entry) => entry.activity === activity);
    const totalOf = report.totals.activities.find((entry) => entry.activity === activity);
    const bucket = activity;
    rows.push({ key: activity, kind: 'activity', activity, bucket, ...series(report, figureOf, totalOf, net) });
    const rubros = [...(totalOf?.rubros ?? [])].sort((one, other) => one.code.localeCompare(other.code));
    for (const rubro of rubros) {
      const rubroOf = (month: CashFlowResponse['months'][number]) =>
        figureOf(month)?.rubros.find((entry) => entry.rubroId === rubro.rubroId);
      const base = { label: rubro.name, code: rubro.code, activity, bucket, rubroId: rubro.rubroId };
      rows.push({ key: `${activity}:${rubro.rubroId}`, kind: 'rubro', ...base, ...series(report, rubroOf, rubro, net) });
      if (gross) rows.push(...directions(base, `${activity}:${rubro.rubroId}`, report, rubroOf, rubro));
    }
  }

  for (const [key, kind, bucket, of, total] of [
    [
      'unclassified',
      'unclassified',
      'SIN_CLASIFICAR',
      (month: CashFlowResponse['months'][number]) => month.unclassified,
      report.totals.unclassified
    ],
    [
      'openingEntries',
      'openingEntries',
      'SALDOS_APERTURA',
      (month: CashFlowResponse['months'][number]) => month.openingEntries,
      report.totals.openingEntries
    ]
  ] as const) {
    const figures = series(report, of, total, net);
    if (isZero(figures.cells, figures.total)) continue;
    rows.push({ key, kind, bucket, ...figures });
    if (gross) rows.push(...directions({ bucket }, key, report, of, total));
  }

  rows.push({ key: 'netChange', kind: 'netChange', cells: report.months.map((month) => month.netChange), total: report.totals.netChange });
  rows.push({ key: 'closing', kind: 'closing', cells: report.months.map((month) => month.closing), total: report.totals.closing });
  return rows;
}

/** The months whose books and journal lines disagree (`balanced` false): the check "Cuadra con Caja y bancos" fails for them. */
export function unbalancedMonths(report: CashFlowResponse): number[] {
  return report.months.filter((month) => !month.balanced).map((month) => month.month);
}

/** Whether any cash of the range has no rubro (BR-FIN-014), as a magnitude to warn with: inflow plus outflow. */
export function unclassifiedAmount(report: CashFlowResponse): number {
  return report.totals.unclassified.inflow + report.totals.unclassified.outflow;
}
