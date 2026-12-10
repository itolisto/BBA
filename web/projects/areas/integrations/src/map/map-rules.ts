import type { DteLineView } from '@bba/api';

/**
 * The item map's screens (UC-INT-011..014) as pure functions: the factor's check, a line's state, the equivalences' list query
 * from the URL.
 */

/** "Unidades base por unidad del DTE": a whole number from 1 to this (UC-INT-012 E2, BR-INT-010). */
export const MAX_FACTOR = 100_000;

/** The factor typed, or null when it is not a whole number from 1 to [MAX_FACTOR] (digits only, no sign, no decimals). */
export function factorOf(text: string): number | null {
  const trimmed = text.trim();
  if (!/^\d{1,6}$/.test(trimmed)) return null;
  const value = Number(trimmed);
  return value >= 1 && value <= MAX_FACTOR ? value : null;
}

/** A line's state on the panel: "Resuelta", or its issue's code (UC-INT-011). */
export type LineState = 'RESOLVED' | 'SERVICE_LINE' | 'NO_MAP' | 'PRODUCT_NOT_AVAILABLE' | 'QUANTITY_OUT_OF_RANGE' | 'PRICE_NOT_EXACT';

export function lineState(line: Pick<DteLineView, 'resolved' | 'issue'>): LineState | string {
  if (line.resolved) return 'RESOLVED';
  return line.issue?.code ?? 'NO_MAP';
}

/** Whether a line offers "Guardar equivalencia" (a goods line) and with which label (a saved one is "Actualizar"). */
export function mapAction(line: Pick<DteLineView, 'kind' | 'map'>): 'save' | 'update' | null {
  if (line.kind !== 'B') return null;
  return line.map ? 'update' : 'save';
}

export const MAP_PAGE_SIZE = 50;
export const DEFAULT_MAP_SORT = '-updatedAt';
const MAP_SORTS = new Set(['updatedAt', '-updatedAt', 'issuerNit', '-issuerNit']);

/** UC-INT-013's query from the page's URL (`?nit=&q=&orden=&pagina=`): unknown or empty values are left out. */
export function mapListQuery(url: { nit?: string; q?: string; orden?: string; pagina?: string }): {
  nit?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
} {
  const nit = url.nit?.trim();
  const q = url.q?.trim();
  const page = Number(url.pagina);
  return {
    ...(nit ? { nit } : {}),
    ...(q ? { q: q.slice(0, 100) } : {}),
    sort: url.orden && MAP_SORTS.has(url.orden) ? url.orden : DEFAULT_MAP_SORT,
    page: Number.isInteger(page) && page >= 1 ? page : 1,
    size: MAP_PAGE_SIZE
  };
}
