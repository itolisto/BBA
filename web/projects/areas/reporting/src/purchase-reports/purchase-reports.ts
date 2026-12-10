/**
 * What the three purchase reports (slice 17-rest: UC-INV-037, UC-INV-038, UC-INV-039) compute in the browser: their range of dates
 * (at most three years, as the API checks), the history's default start, the branch the replenishment opens on and the supplier
 * search of "Compras por proveedor", which looks in the rows on screen.
 */

/** The API refuses a range whose end is more than this many years after its start (`QUERY_PARAM_INVALID`). */
export const MAX_YEARS = 3;

/** The history's default range: the 90 days up to today. */
export const HISTORY_DAYS = 90;

export type PurchaseRangeProblem = 'order' | 'threeYears';

/** [iso] plus [years] years; 29 February goes to the 28th of a year that has no 29th (as `LocalDate.plusYears`). */
export function plusYears(iso: string, years: number): string {
  const year = Number(iso.slice(0, 4)) + years;
  const month = Number(iso.slice(5, 7));
  const day = Number(iso.slice(8, 10));
  const last = new Date(Date.UTC(year, month, 0)).getUTCDate();
  return `${String(year).padStart(4, '0')}-${iso.slice(5, 7)}-${String(Math.min(day, last)).padStart(2, '0')}`;
}

/** [iso] plus [days] days (negative for earlier). */
export function plusDays(iso: string, days: number): string {
  const date = new Date(`${iso}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

/** Why the API would refuse the range, or null: the start after the end, or the end past three years after the start. */
export function purchaseRangeProblem(from: string, to: string): PurchaseRangeProblem | null {
  if (from > to) return 'order';
  if (plusYears(from, MAX_YEARS) < to) return 'threeYears';
  return null;
}

/** The history's start when the URL gives none: today less 89 days, so the range holds 90 days. */
export function historyFrom(to: string): string {
  return plusDays(to, -(HISTORY_DAYS - 1));
}

/** Lower case without the accents of Spanish (ñ kept), as the API's search folds. */
export function fold(text: string): string {
  return text
    .toLowerCase()
    .replace(/[áàä]/g, 'a')
    .replace(/[éèë]/g, 'e')
    .replace(/[íìï]/g, 'i')
    .replace(/[óòö]/g, 'o')
    .replace(/[úùü]/g, 'u');
}

/** The rows whose supplier's name or NIT contains [query], ignoring case and accents; every row for a blank query. */
export function matchSuppliers<T extends { readonly supplier: { readonly name: string; readonly nit?: string | null } }>(
  rows: readonly T[],
  query: string
): T[] {
  const wanted = fold(query.trim());
  if (!wanted) return [...rows];
  return rows.filter((row) => fold(row.supplier.name).includes(wanted) || (row.supplier.nit ?? '').toLowerCase().includes(wanted));
}

/** The branch the replenishment shows: the URL's when it is one of [branches], else the first by code (UC-INV-037 step 1). */
export function chosenBranch<T extends { readonly id: string; readonly code: string }>(
  branches: readonly T[],
  fromUrl: string | undefined
): T | null {
  const sorted = [...branches].sort((one, other) => one.code.localeCompare(other.code) || one.id.localeCompare(other.id));
  return sorted.find((branch) => branch.id === fromUrl) ?? sorted[0] ?? null;
}
