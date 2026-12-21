import type { LogRowResponse } from '@bba/api';

/** The two views of "Junta Directiva": the report and the association's log (UC-ASO-085, 087), in `?vista=`. */
export type BoardView = 'resumen' | 'bitacora';
export const boardViewOf = (value: string | null | undefined): BoardView => (value === 'bitacora' ? 'bitacora' : 'resumen');

/** The kinds of subject the association's log names (UC-ASO-087); the filter offers these and sends the code as it is. */
export const LOG_SUBJECTS = [
  'ASSOCIATION_LOAN',
  'ASSOCIATION_LOT',
  'ASSOCIATION_MEMBER',
  'ASSOCIATION_MOVEMENT',
  'ASSOCIATION_PAYMENT',
  'ASSOCIATION_RATE',
  'ASSOCIATION_SAVING',
  'ASSOCIATION_SETTINGS'
] as const;
export const subjectOf = (value: string | null | undefined): string | null =>
  (LOG_SUBJECTS as readonly string[]).includes(value ?? '') ? value! : null;

/** The flag's filter: `si` only the flagged rows, `no` only the others, none both (UC-ASO-087). */
export type FlagFilter = 'si' | 'no' | null;
export const flagOf = (value: string | null | undefined): FlagFilter => (value === 'si' || value === 'no' ? value : null);
export const flagQuery = (flag: FlagFilter): boolean | undefined => (flag === 'si' ? true : flag === 'no' ? false : undefined);

/**
 * A log row's `detail` as short text for a table cell: its scalar entries as `key value` (codes, numbers and dates, never text
 * meant for a person, BR-ASO-032), in the order the server gave them, cut at [limit] characters.
 */
export function detailText(detail: LogRowResponse['detail'] | null | undefined, limit = 120): string {
  const parts = Object.entries(detail ?? {})
    .filter(([, value]) => ['string', 'number', 'boolean'].includes(typeof value))
    .map(([key, value]) => `${key} ${String(value)}`);
  const text = parts.join(' · ');
  return text.length > limit ? `${text.slice(0, limit - 1)}…` : text;
}

/** An id as its first segment, for a cell that has no name to show. */
export const shortId = (id: string | null | undefined): string => (id ? id.slice(0, 8) : '');
