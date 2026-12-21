import type { StatusTone } from '@bba/ui';
import type { DimensionOptions, LineDimension } from '@bba/widgets';

/**
 * The four-dimension readout of a run's entries (V338 V3-C11; UC-PRL-019, UC-PRL-093): pure helpers the view and its spec share. The
 * API sends one row per document (`NOM`, `PROV`) and branch x cost centre x business line x project tuple, with `balanced` when the
 * tuple's debit equals its credit. A tuple that does not net is flagged and nothing is refused (BR-PRL-041 stays per pair).
 */

export interface DimensionRow {
  readonly document: string;
  readonly branchId?: string | null;
  readonly costCenterId?: string | null;
  readonly businessLineId?: string | null;
  readonly projectId?: string | null;
  readonly debit: number;
  readonly credit: number;
  readonly net: number;
  readonly balanced: boolean;
}

/** A tuple's mark: it nets, or it does not (a warning: the readout informs, it never blocks the run). */
export type TupleMark = 'BALANCED' | 'UNBALANCED';

export const TUPLE_TONE: Readonly<Record<TupleMark, StatusTone>> = {
  BALANCED: 'success',
  UNBALANCED: 'warning'
};

export function tupleMark(row: Pick<DimensionRow, 'balanced'>): TupleMark {
  return row.balanced ? 'BALANCED' : 'UNBALANCED';
}

/** How many tuples do not net. */
export function unbalancedCount(rows: readonly Pick<DimensionRow, 'balanced'>[]): number {
  return rows.filter((row) => !row.balanced).length;
}

/** The readout's summary mark: every tuple nets, or some do not. */
export function readoutMark(rows: readonly Pick<DimensionRow, 'balanced'>[]): TupleMark {
  return unbalancedCount(rows) === 0 ? 'BALANCED' : 'UNBALANCED';
}

/** A dimension value as "code name" from the active values, or null when the id is absent or not among them (the caller shows a dash). */
export function dimensionName(options: DimensionOptions, kind: LineDimension, id: string | null | undefined): string | null {
  if (!id) return null;
  const found = options[kind].find((option) => option.value === id);
  return found ? `${found.code} ${found.label}` : null;
}
