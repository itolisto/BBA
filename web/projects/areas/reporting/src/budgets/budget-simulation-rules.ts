import type { BudgetBaseItem, BudgetSimulationRequest } from '@bba/api';
import { cellKey } from './budget-rules';

/** The families the base may name (UC-REP-044): 1 to 6, the result families 4 to 6 by default. */
export const FAMILIES: readonly string[] = ['1', '2', '3', '4', '5', '6'];
export const DEFAULT_FAMILIES: readonly string[] = ['4', '5', '6'];

/** A percentage in basis points from -100 % to 1 000 % (BR-REP-035). */
export const RATE_MIN = -10_000;
export const RATE_MAX = 100_000;

/** A money amount of a month or a fixed adjustment, within ±Q300,000,000.00 (BR-REP-035). */
export const MAX_AMOUNT = 30_000_000_000;

/** The caps of UC-REP-045: 20 groups, 2 000 exceptions and a stored record of 64 KB (BR-REP-035). */
export const MAX_GROUPS = 20;
export const MAX_EXCEPTIONS = 2000;
export const MAX_RECORD_BYTES = 60_000;

export const ALL_MONTHS: readonly number[] = Array.from({ length: 12 }, (_, index) => index + 1);

/** A cell as the API names it (BR-REP-014): the account and its two optional dimensions, null being "Sin asignar". */
export interface CellRef {
  readonly accountId: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
}

export type AdjustmentKind = 'PERCENT' | 'FIXED';
export type ExceptionKind = 'PERCENT' | 'FIXED' | 'PRICE';
export type Spread = 'MONTHLY' | 'EVEN';

export const ADJUSTMENT_KINDS: readonly AdjustmentKind[] = ['PERCENT', 'FIXED'];
export const EXCEPTION_KINDS: readonly ExceptionKind[] = ['PERCENT', 'FIXED', 'PRICE'];

export interface Adjustment {
  readonly kind: AdjustmentKind;
  /** Basis points for `PERCENT`, cents for `FIXED`. */
  readonly value: number;
  readonly months: readonly number[];
}

export interface GroupParameter {
  readonly cells: readonly CellRef[];
  /** Basis points. */
  readonly rate: number;
}

export interface ExceptionParameter {
  readonly accountId: string;
  /** The cells of the account the exception names; null is every row of the account. */
  readonly cells: readonly Pick<CellRef, 'costCenterId' | 'businessLineId'>[] | null;
  readonly kind: ExceptionKind;
  /** Basis points for `PERCENT`, cents for `FIXED`. */
  readonly value: number | null;
  /** `PRICE`: cents per unit and units in thousandths. */
  readonly price: number | null;
  readonly units: number | null;
  readonly months: readonly number[];
}

export interface OverrideParameter {
  readonly cell: CellRef;
  readonly month: number;
  readonly amount: number;
}

/** What the person chose to compute a result with (UC-REP-045), everything but the rows. */
export interface SimParameters {
  readonly adjustment: Adjustment;
  readonly spread: Spread;
  readonly groups: readonly GroupParameter[];
  readonly exceptions: readonly ExceptionParameter[];
  readonly overrides: readonly OverrideParameter[];
}

/** The parameters that change nothing: +0 % over the whole year. */
export const NEUTRAL: SimParameters = {
  adjustment: { kind: 'PERCENT', value: 0, months: ALL_MONTHS },
  spread: 'MONTHLY',
  groups: [],
  exceptions: [],
  overrides: []
};

/**
 * A percentage typed as text ("5", "-2.5", "7,25") as basis points, at most two decimals, by the digits and never by
 * floating-point multiplication. Null when it is not a number of that shape or is outside -100 % to 1 000 % (BR-REP-035).
 */
export function percentToBp(text: string): number | null {
  const found = /^([+-])?(\d{1,4})(?:[.,](\d{1,2}))?$/.exec(text.trim());
  if (!found) return null;
  const magnitude = Number(found[2]) * 100 + Number((found[3] ?? '').padEnd(2, '0') || '0');
  const bp = found[1] === '-' ? -magnitude : magnitude;
  return bp >= RATE_MIN && bp <= RATE_MAX ? bp : null;
}

/** Basis points as the text of a percentage ("5", "-2.5", "7.25"), with no unit. */
export function bpToPercent(bp: number): string {
  const sign = bp < 0 ? '-' : '';
  const magnitude = Math.abs(bp);
  const whole = Math.trunc(magnitude / 100);
  const fraction = String(magnitude % 100)
    .padStart(2, '0')
    .replace(/0+$/, '');
  return `${sign}${whole}${fraction ? `.${fraction}` : ''}`;
}

/** Units in thousandths typed as text ("1.5", "2", "0,250") by the digits, at most three decimals; null when it is not that shape. */
export function unitsToThousandths(text: string): number | null {
  const found = /^(\d{1,9})(?:[.,](\d{1,3}))?$/.exec(text.trim());
  if (!found) return null;
  return Number(found[1]) * 1000 + Number((found[2] ?? '').padEnd(3, '0') || '0');
}

/** The months a person picked as a sorted list of numbers, from the values of a toggle group. */
export function monthsOf(selected: readonly string[]): number[] {
  return selected
    .map(Number)
    .filter((month) => Number.isInteger(month) && month >= 1 && month <= 12)
    .sort((a, b) => a - b);
}

/** Whether the months are the whole year, the only case the even spread allows (EVEN_NEEDS_YEAR). */
export const wholeYear = (months: readonly number[]): boolean => ALL_MONTHS.every((month) => months.includes(month));

/** The key of a cell. */
export const keyOf = (cell: CellRef): string => cellKey(cell.accountId, cell.costCenterId, cell.businessLineId);

/** A base row as a cell. */
export const cellOf = (item: Pick<BudgetBaseItem, 'accountId' | 'costCenterId' | 'businessLineId'>): CellRef => ({
  accountId: item.accountId,
  costCenterId: item.costCenterId ?? null,
  businessLineId: item.businessLineId ?? null
});

/** The rows of the base a person may name in a group, an exception or an override, without repeating a cell. */
export function distinctCells(items: readonly Pick<BudgetBaseItem, 'accountId' | 'costCenterId' | 'businessLineId'>[]): CellRef[] {
  const seen = new Map<string, CellRef>();
  for (const item of items) {
    const cell = cellOf(item);
    seen.set(keyOf(cell), cell);
  }
  return [...seen.values()];
}

/** The twelve months at most once each: the request's `months` of an adjustment or an exception. */
const monthList = (months: readonly number[]): number[] => [...new Set(months)].sort((a, b) => a - b);

/**
 * UC-REP-045's request (the API's `BudgetSimulationRequest`): the rows are the base's cells with their twelve months and the
 * parameters as chosen. An exception's `cells` carry only the two dimensions (the account is the exception's), which the generated
 * type does not say.
 */
export function simulationRequest(
  year: number,
  rows: readonly Pick<BudgetBaseItem, 'accountId' | 'costCenterId' | 'businessLineId' | 'months'>[],
  parameters: SimParameters,
  scope?: { costCenterId?: string | null; businessLineId?: string | null }
): BudgetSimulationRequest {
  const dimensions = (cell: Pick<CellRef, 'costCenterId' | 'businessLineId'>) => ({
    costCenterId: cell.costCenterId,
    businessLineId: cell.businessLineId
  });
  return {
    year,
    rows: rows.map((row) => ({
      accountId: row.accountId,
      costCenterId: row.costCenterId ?? null,
      businessLineId: row.businessLineId ?? null,
      months: [...row.months]
    })),
    adjustment: {
      kind: parameters.adjustment.kind,
      value: parameters.adjustment.value,
      months: monthList(parameters.adjustment.months)
    },
    spread: parameters.spread,
    groups: parameters.groups.map((group) => ({ cells: group.cells.map((cell) => ({ ...cell })), rate: group.rate })),
    exceptions: parameters.exceptions.map((exception) => ({
      accountId: exception.accountId,
      ...(exception.cells ? { cells: exception.cells.map(dimensions) } : {}),
      kind: exception.kind,
      ...(exception.kind === 'PRICE' ? { price: exception.price, units: exception.units } : { value: exception.value }),
      months: monthList(exception.months)
    })) as unknown as BudgetSimulationRequest['exceptions'],
    overrides: parameters.overrides.map((override) => ({
      cell: { ...override.cell },
      month: override.month,
      amount: override.amount
    })),
    // BR-REP-038: the result before tax is read for the dimensions the base was loaded with; none is the whole company.
    ...(scope && (scope.costCenterId || scope.businessLineId)
      ? { scope: { costCenterId: scope.costCenterId ?? null, businessLineId: scope.businessLineId ?? null } }
      : {})
  };
}

/** The months a period reads: 0 is the whole year, 1 to 12 one month (`?mes=`, anything else is the year). */
export function periodMonth(text: string | undefined): number {
  const month = /^\d{1,2}$/.test(text ?? '') ? Number(text) : 0;
  return month >= 1 && month <= 12 ? month : 0;
}

/** BR-REP-038: the result before tax of a period, base and projected, the variation and its direction in words. */
export function resultEffect(
  result: { readonly base: readonly number[]; readonly projected: readonly number[] },
  month: number
): { base: number; projected: number; variation: number; direction: 'increase' | 'decrease' | 'none' } {
  const pick = (values: readonly number[]) => (month === 0 ? values.reduce((sum, value) => sum + value, 0) : (values[month - 1] ?? 0));
  const base = pick(result.base);
  const projected = pick(result.projected);
  const variation = projected - base;
  return { base, projected, variation, direction: variation > 0 ? 'increase' : variation < 0 ? 'decrease' : 'none' };
}

/** What the base was read with, kept in the record with the parameters. */
export interface BaseChoice {
  readonly baseYear: number;
  readonly decemberBasis: string;
  readonly families: readonly number[];
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
}

/**
 * The record saved with the lines (UC-REP-013, UC-REP-035: `simulation`, a JSON object of at most 64 KB kept for the record and never
 * recomputed): the parameters without the rows and what the base was read with. Over the cap the groups and exceptions keep their
 * counts and rates but not their cell lists, so the record always fits.
 */
export function simulationRecord(year: number, base: BaseChoice, parameters: SimParameters): Record<string, unknown> {
  const full: Record<string, unknown> = {
    year,
    base,
    adjustment: { ...parameters.adjustment, months: monthList(parameters.adjustment.months) },
    spread: parameters.spread,
    groups: parameters.groups,
    exceptions: parameters.exceptions,
    overrides: parameters.overrides
  };
  if (JSON.stringify(full).length <= MAX_RECORD_BYTES) return full;
  const light: Record<string, unknown> = {
    ...full,
    groups: parameters.groups.map((group) => ({ cells: group.cells.length, rate: group.rate })),
    exceptions: parameters.exceptions.map(({ cells, ...rest }) => ({ ...rest, cells: cells?.length ?? null })),
    overrides: parameters.overrides.length
  };
  return light;
}

/** The reasons of REP_BUDGET_SIMULATION_INVALID (UC-REP-045 E4). */
export const SIMULATION_REASONS: readonly string[] = [
  'EMPTY',
  'EVEN_NEEDS_YEAR',
  'RATE_RANGE',
  'AMOUNT_RANGE',
  'GROUP_OVERLAP',
  'EXCEPTION_OVERLAP',
  'OVERRIDE_DUPLICATE'
];

/** Where an answer's change is shown: positive, negative or none, by sign (the tone is not colour alone, the text carries the sign). */
export const changeSign = (change: number): 'up' | 'down' | 'none' => (change > 0 ? 'up' : change < 0 ? 'down' : 'none');
