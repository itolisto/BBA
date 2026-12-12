/**
 * The exchange rates' screen (UC-INT-009, UC-INT-010, BR-INT-003) as pure functions: a typed rate read, a stored one shown, the
 * list's query from the URL.
 */

/** Banguat's page of the day's reference rate (V231 `FX_PAGE`, L15305): "Abrir fuente oficial". */
/** UC-INT-018: the longest reason of a void. */
export const VOID_REASON_LENGTH = 500;

export const BANGUAT_PAGE = 'https://www.banguat.gob.gt/tipo_cambio';

/** The sources of a rate, in the order the dialog offers them. */
export const RATE_SOURCES = ['BANGUAT', 'MANUAL'] as const;
export type RateSource = (typeof RATE_SOURCES)[number];

/** BR-INT-003: a note of the source, required for `MANUAL`, at most this long. */
export const NOTE_LENGTH = 500;

/**
 * The rate typed, as the API takes it (a decimal string with a point), or null when it is not a number above 0 and below 1 000
 * with at most 6 decimal places. A comma is taken as the decimal separator too ("7,62635"); no thousands separator, no sign.
 */
export function rateOf(text: string): string | null {
  const typed = text.trim().replace(',', '.');
  const match = /^(\d{1,3})(?:\.(\d{1,6}))?$/.exec(typed);
  if (!match) return null;
  const whole = match[1].replace(/^0+(?=\d)/, '');
  const places = (match[2] ?? '').replace(/0+$/, '');
  if (Number(whole) === 0 && places === '') return null;
  return places ? `${whole}.${places}` : whole;
}

/** A stored rate ("7.626350") as the screen shows it: at least 5 decimal places, the sixth only when it is not 0 ("7.62635"). */
export function formatRate(rate: string): string {
  const [whole, places = ''] = rate.split('.');
  const shown = places.padEnd(6, '0');
  return `${whole}.${shown.endsWith('0') ? shown.slice(0, 5) : shown}`;
}

export const RATE_PAGE_SIZE = 50;
export const DEFAULT_RATE_SORT = '-rateDate';
const RATE_SORTS = new Set(['rateDate', '-rateDate']);
const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;

/** A real date written `YYYY-MM-DD`, or null. */
export function dateOf(text: string | undefined): string | null {
  const match = text?.match(ISO);
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? text! : null;
}

/** A source in the URL, or null when it is none of them. */
export function sourceOf(text: string | undefined): RateSource | null {
  return (RATE_SOURCES as readonly string[]).includes(text ?? '') ? (text as RateSource) : null;
}

/**
 * UC-INT-009's query from the page's URL (`?desde=&hasta=&fuente=&orden=&pagina=`): unknown or empty values are left out, and a
 * range whose start is after its end keeps only its start (the API refuses it).
 */
export function rateListQuery(url: { desde?: string; hasta?: string; fuente?: string; orden?: string; pagina?: string }): {
  from?: string;
  to?: string;
  source?: RateSource;
  sort: string;
  page: number;
  size: number;
} {
  const from = dateOf(url.desde);
  const to = dateOf(url.hasta);
  const source = sourceOf(url.fuente);
  const page = Number(url.pagina);
  return {
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(source ? { source } : {}),
    sort: url.orden && RATE_SORTS.has(url.orden) ? url.orden : DEFAULT_RATE_SORT,
    page: Number.isInteger(page) && page >= 1 ? page : 1,
    size: RATE_PAGE_SIZE
  };
}
