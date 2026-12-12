/**
 * The integrations centre and the FEL queue (UC-INT-015, UC-INT-016, BR-INT-011) as pure functions: the queue's states and sorts,
 * the list's query from the URL, a statement's month and a rate as the screen shows them.
 */

/** The three states of the FEL queue, in the order the filter offers them. */
export const FEL_STATES = ['PENDIENTE', 'ANULACION_PENDIENTE', 'RECHAZADO'] as const;
export type FelState = (typeof FEL_STATES)[number];

/** A state in the URL, or null when it is none of them. */
export function felStateOf(text: string | undefined): FelState | null {
  return (FEL_STATES as readonly string[]).includes(text ?? '') ? (text as FelState) : null;
}

export const FEL_PAGE_SIZE = 50;
export const DEFAULT_FEL_SORT = 'date';
const FEL_SORTS = new Set(['date', '-date', 'attempts', '-attempts']);

/** UC-INT-016's query from the page's URL (`?estado=&orden=&pagina=`): unknown or empty values are left out. */
export function felQueueQuery(url: { estado?: string; orden?: string; pagina?: string }): {
  state?: FelState;
  sort: string;
  page: number;
  size: number;
} {
  const state = felStateOf(url.estado);
  const page = Number(url.pagina);
  return {
    ...(state ? { state } : {}),
    sort: url.orden && FEL_SORTS.has(url.orden) ? url.orden : DEFAULT_FEL_SORT,
    page: Number.isInteger(page) && page >= 1 ? page : 1,
    size: FEL_PAGE_SIZE
  };
}

/** The tone of a queue state: a rejection is the one that needs a person. */
export function felTone(state: string): 'warning' | 'danger' | 'info' {
  return state === 'RECHAZADO' ? 'danger' : state === 'ANULACION_PENDIENTE' ? 'info' : 'warning';
}

/** A statement's month as `MM/YYYY`, or null when the account has no statement. */
export function statementMonth(year: number | null | undefined, month: number | null | undefined): string | null {
  return year && month ? `${String(month).padStart(2, '0')}/${year}` : null;
}

/** A stored rate ("7.626350") as the screen shows it: at least 5 decimal places, the sixth only when it is not 0. */
export function shownRate(rate: string): string {
  const [whole, places = ''] = rate.split('.');
  const shown = places.padEnd(6, '0');
  return `${whole}.${shown.endsWith('0') ? shown.slice(0, 5) : shown}`;
}
