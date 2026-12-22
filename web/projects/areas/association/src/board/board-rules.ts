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

/** The record page a log row's subject opens, or null for a subject with no page of its own (a rate, the settings, a movement). */
export function subjectRoute(subjectType: string, subjectId: string | null | undefined): string[] | null {
  if (!subjectId) return null;
  switch (subjectType) {
    case 'ASSOCIATION_LOAN':
      return ['/asociacion/solicitudes', subjectId];
    case 'ASSOCIATION_LOT':
      return ['/asociacion/descuentos', subjectId];
    case 'ASSOCIATION_MEMBER':
      return ['/asociacion/socios', subjectId];
    default:
      return null;
  }
}

/** A log row's detail as short text for a cell: the formatter's rows as `Campo: valor`, in the order the server gave them, cut at [limit]. */
/** The first eight characters of an id, the fallback when a record has no number or a person no name (another company's user). */
export const shortId = (id: string | null | undefined): string => (id ? id.slice(0, 8) : '');

export function detailText(rows: readonly { readonly label: string; readonly value: string }[], limit = 160): string {
  const text = rows.map((row) => `${row.label}: ${row.value}`).join(' · ');
  return text.length > limit ? `${text.slice(0, limit - 1)}…` : text;
}
