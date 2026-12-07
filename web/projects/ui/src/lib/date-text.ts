/**
 * `DD/MM/YYYY` typed text to an ISO `YYYY-MM-DD` date, or null when it is not a real calendar date. Parsed by hand: `Date.parse`
 * reads `03/04/2026` as March in some engines and shifts a date by the browser's zone, and the books use the calendar of Guatemala.
 */
export function parseDisplayDate(text: string): string | null {
  const match = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(text.trim());
  if (!match) return null;
  const [day, month, year] = [Number(match[1]), Number(match[2]), Number(match[3])];
  return isRealDate(year, month, day) ? toIso(year, month, day) : null;
}

export function isRealDate(year: number, month: number, day: number): boolean {
  if (month < 1 || month > 12 || day < 1) return false;
  const lengths = [31, isLeap(year) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  return day <= lengths[month - 1]!;
}

const isLeap = (year: number): boolean => (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;

/** The last day of a `YYYY-MM` month, as an ISO date: the trial balance's `to` for "up to this month" (UC-FIN-001 takes dates). */
export function monthEnd(yearMonth: string): string {
  const [year, month] = [Number(yearMonth.slice(0, 4)), Number(yearMonth.slice(5, 7))];
  let day = 31;
  while (!isRealDate(year, month, day)) day--;
  return toIso(year, month, day);
}

export function toIso(year: number, month: number, day: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}
