import { isIsoDate } from '../shared/months';

/** The first date the home page takes (UC-REP-003 E1: the agings start on 2026-01-01). */
export const FIRST_DATE = '2026-01-01';

/** The first fiscal year the board compares (UC-REP-005: no data before 2026). */
export const FIRST_YEAR = 2026;

/**
 * The home page's date from `?fecha=`: a real ISO date from 2026-01-01 up to today, else today. A value the API would refuse
 * (UC-REP-003 E1) is never sent: the page falls back to today instead.
 */
export function asOfOf(fecha: string | undefined, today: string): string {
  return isIsoDate(fecha) && fecha >= FIRST_DATE && fecha <= today ? fecha : today;
}

/**
 * The query of `GET /reports/dashboard` for the page's date: none at today, so the server decides today by its own clock and a
 * browser clock ahead of it near midnight never sends a date the API refuses (UC-REP-003 step 2); an earlier date as `asOf`.
 */
export function dashboardQuery(asOf: string, today: string): { asOf?: string } {
  return asOf === today ? {} : { asOf };
}

/**
 * Whether the home page says some figures are shown at today only: the answer is at an earlier date and the API says a tile the
 * session reads at today is hidden at it (`todayOnly`: the payables without `payment.read`, the stock's value without `report.read`).
 */
export function showTodayOnly(answer: { asOf: string; todayOnly: boolean } | null | undefined, asOf: string, today: string): boolean {
  return !!answer && asOf !== today && answer.asOf === asOf && answer.todayOnly;
}

/** The board's year from `?anio=`: a whole number from 2026 up to the current year, else the current year (UC-REP-005 E1). */
export function boardYearOf(anio: string | undefined, currentYear: number): number {
  if (!/^\d{4}$/.test(anio ?? '')) return currentYear;
  const year = Number(anio);
  return year >= FIRST_YEAR && year <= currentYear ? year : currentYear;
}

/** The years the board's picker offers: the current one down to 2026, newest first. */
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
