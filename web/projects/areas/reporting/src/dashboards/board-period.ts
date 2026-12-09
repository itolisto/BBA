import { FIRST_YEAR } from './params';

/**
 * The boards' period (BR-REP-024): a fiscal year from 2026 up to the current one and, optionally, one of its months. It lives in the
 * URL as `?anio=` and `?mes=`, which every board reads and the frame's tabs carry along (UseCase-REP.md, "Web of slice 18b").
 */
export interface BoardPeriod {
  readonly year: number;
  /** 1 to 12, or null for the whole year. */
  readonly month: number | null;
}

/** The query of a board's request: `year`, and `month` only with a month chosen; the whole current year sends nothing for the month. */
export function periodQuery(period: BoardPeriod): { year: number; month?: number } {
  return period.month === null ? { year: period.year } : { year: period.year, month: period.month };
}

/** The same period as the URL's `?anio=` and `?mes=` (the month absent for the whole year). */
export function periodUrl(period: BoardPeriod): { anio: string; mes?: string } {
  return period.month === null ? { anio: String(period.year) } : { anio: String(period.year), mes: String(period.month) };
}

/** The months of [year] the API takes: those that start on or before [today] (`YYYY-MM-DD`). */
export function monthsOf(year: number, today: string): number[] {
  const current = Number(today.slice(0, 4));
  if (year > current) return [];
  const last = year < current ? 12 : Number(today.slice(5, 7));
  return Array.from({ length: last }, (_, index) => index + 1);
}

/**
 * The period of `?anio=` and `?mes=`: a year from 2026 to today's, else today's; a month from 1 to 12 that starts on or before
 * today, else the whole year. A value the API would refuse (UC-REP-008 E1) is never sent.
 */
export function periodOf(anio: string | undefined, mes: string | undefined, today: string): BoardPeriod {
  const current = Number(today.slice(0, 4));
  const parsedYear = /^\d{4}$/.test(anio ?? '') ? Number(anio) : current;
  const year = parsedYear >= FIRST_YEAR && parsedYear <= current ? parsedYear : current;
  const month = /^\d{1,2}$/.test(mes ?? '') ? Number(mes) : null;
  return { year, month: month !== null && monthsOf(year, today).includes(month) ? month : null };
}

/** The last day of a month, as `YYYY-MM-DD`. */
export function lastDayOf(year: number, month: number): string {
  return new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10);
}

/** The first and last day of a period, the last cut at [today]: what the API answers as `from` and `to`. */
export function periodDates(period: BoardPeriod, today: string): { from: string; to: string } {
  const from = period.month === null ? `${period.year}-01-01` : `${period.year}-${String(period.month).padStart(2, '0')}-01`;
  const end = period.month === null ? `${period.year}-12-31` : lastDayOf(period.year, period.month);
  return { from, to: end < today ? end : today };
}

/** The date UC-REP-007 reads the months up to: the period's end, or none at today so the server decides today. */
export function monthlyAsOfOf(period: BoardPeriod, today: string): string | null {
  const { to } = periodDates(period, today);
  return to === today ? null : to;
}
