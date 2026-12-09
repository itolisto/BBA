/** The first fiscal year the boards take (BR-REP-024: no data before 2026). */
export const FIRST_YEAR = 2026;

/** The years the boards' picker offers: the current one down to 2026, newest first. */
export function boardYears(currentYear: number): number[] {
  const years: number[] = [];
  for (let year = currentYear; year >= FIRST_YEAR; year--) years.push(year);
  return years;
}

/** The day before an ISO date, by UTC arithmetic so no time zone moves it. */
export function dayBefore(iso: string): string {
  const [year, month, day] = iso.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day - 1)).toISOString().slice(0, 10);
}
