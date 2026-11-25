/** The month of the sales book (UC-SAL-005): one month, never before January 2026 nor after the current month (E1). */
export interface BookMonth {
  readonly year: number;
  readonly month: number;
}

/** The first month the book can be read for: no sale is dated before it (BR-SAL-008). */
export const FIRST_BOOK_YEAR = 2026;

const whole = (text: string | undefined): number | null => {
  const value = Number(text);
  return text !== undefined && text !== '' && Number.isInteger(value) ? value : null;
};

/** The month of the URL (`?anio=2026&mes=11`); what is missing, invalid or out of range becomes the current month. */
export function bookMonth(anio: string | undefined, mes: string | undefined, today: string): BookMonth {
  const current = { year: Number(today.slice(0, 4)), month: Number(today.slice(5, 7)) };
  const year = whole(anio);
  const month = whole(mes);
  if (year === null || month === null || month < 1 || month > 12 || year < FIRST_BOOK_YEAR) return current;
  if (year > current.year || (year === current.year && month > current.month)) return current;
  return { year, month };
}

/** The years offered, newest first: this year down to 2026. */
export function bookYears(today: string): number[] {
  const years: number[] = [];
  for (let year = Number(today.slice(0, 4)); year >= FIRST_BOOK_YEAR; year--) years.push(year);
  return years;
}

/** The months offered for a year: every month, or up to the current one for this year. */
export function bookMonths(year: number, today: string): number[] {
  const last = year === Number(today.slice(0, 4)) ? Number(today.slice(5, 7)) : 12;
  return Array.from({ length: last }, (_, index) => index + 1);
}
