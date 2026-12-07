/** A range of whole months of one fiscal year, as the trial balance and the statements take it (UseCase-FIN.md). */
export interface MonthRange {
  readonly year: number;
  readonly from: number;
  readonly to: number;
}

const MINIMUM_YEAR = 2000;
const MAXIMUM_YEAR = 2999;
const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;

const whole = (text: string | undefined, low: number, high: number): number | null => {
  const value = Number(text);
  return text !== undefined && text !== '' && Number.isInteger(value) && value >= low && value <= high ? value : null;
};

/**
 * The range of the URL (`?anio=2026&de=1&a=11`), with what is missing or invalid replaced: the current year, January, and the
 * current month for this year or December for another. `from` never comes after `to`.
 */
export function monthRange(anio: string | undefined, de: string | undefined, a: string | undefined, today: string): MonthRange {
  const thisYear = Number(today.slice(0, 4));
  const thisMonth = Number(today.slice(5, 7));
  const year = whole(anio, MINIMUM_YEAR, MAXIMUM_YEAR) ?? thisYear;
  const to = whole(a, 1, 12) ?? (year === thisYear ? thisMonth : 12);
  const from = Math.min(whole(de, 1, 12) ?? 1, to);
  return { year, from, to };
}

/** `2026-03`, the form the API takes a month in. */
export function yearMonth(year: number, month: number): string {
  return `${year}-${String(month).padStart(2, '0')}`;
}

/** The years offered by a filter: next year down to eight back, plus the chosen one when it is outside. Newest first. */
export function yearChoices(thisYear: number, chosen: number): number[] {
  const years = Array.from({ length: 10 }, (_, index) => thisYear + 1 - index);
  if (!years.includes(chosen)) years.push(chosen);
  return years.sort((one, other) => other - one);
}

/** Whether the text is a real ISO date. */
export function isIsoDate(text: string | undefined): text is string {
  const match = text?.match(ISO);
  if (!match) return false;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

/** Days from one ISO date to another (negative when the second is earlier). */
export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);
}

export type RangeProblem = 'order' | 'tooLong' | 'twoYears';

/**
 * What the API would refuse in a range of dates, so the screen can say it instead of asking: `from` after `to`, more than 366 days,
 * or (for a book with a running balance) two fiscal years.
 */
export function rangeProblem(from: string, to: string, oneYear: boolean): RangeProblem | null {
  if (from > to) return 'order';
  if (oneYear && from.slice(0, 4) !== to.slice(0, 4)) return 'twoYears';
  if (daysBetween(from, to) >= 366) return 'tooLong';
  return null;
}

/** The first day of the month of an ISO date. */
export function firstOfMonth(iso: string): string {
  return `${iso.slice(0, 8)}01`;
}

/** The first day of the year of an ISO date. */
export function firstOfYear(iso: string): string {
  return `${iso.slice(0, 4)}-01-01`;
}

/** The last day of the month of an ISO date. */
export function lastOfMonth(iso: string): string {
  const year = Number(iso.slice(0, 4));
  const month = Number(iso.slice(5, 7));
  return `${iso.slice(0, 8)}${String(new Date(Date.UTC(year, month, 0)).getUTCDate()).padStart(2, '0')}`;
}

/** A range of dates, as the trial balance and the books take it. */
export interface DateRange {
  readonly from: string;
  readonly to: string;
}

/**
 * The dates of a link in the month form the trial balance took before slice 18a (`?anio=2026&de=3&a=4`), read as the days of those
 * months; null when the link has none of the three.
 */
export function monthLinkDates(anio: string | undefined, de: string | undefined, a: string | undefined, today: string): DateRange | null {
  if (anio === undefined && de === undefined && a === undefined) return null;
  const range = monthRange(anio, de, a, today);
  return { from: `${yearMonth(range.year, range.from)}-01`, to: lastOfMonth(`${yearMonth(range.year, range.to)}-01`) };
}

/** The quick choices of the trial balance's range: this month to today, the year to date, or a whole month (`m1`..`m12`). */
export const QUICK_CHOICES = [
  'thisMonth',
  'yearToDate',
  'm1',
  'm2',
  'm3',
  'm4',
  'm5',
  'm6',
  'm7',
  'm8',
  'm9',
  'm10',
  'm11',
  'm12'
] as const;
export type QuickChoice = (typeof QUICK_CHOICES)[number];

/** The dates of a quick choice; a month is of [year]. */
export function quickDates(choice: QuickChoice, today: string, year: number): DateRange {
  if (choice === 'thisMonth') return { from: firstOfMonth(today), to: today };
  if (choice === 'yearToDate') return { from: firstOfYear(today), to: today };
  const first = `${yearMonth(year, Number(choice.slice(1)))}-01`;
  return { from: first, to: lastOfMonth(first) };
}

/** Which quick choice a range is, or null for any other range. */
export function quickChoiceOf(range: DateRange, today: string): QuickChoice | null {
  const year = Number(range.from.slice(0, 4));
  return (
    QUICK_CHOICES.find((choice) => {
      const dates = quickDates(choice, today, year);
      return dates.from === range.from && dates.to === range.to;
    }) ?? null
  );
}
