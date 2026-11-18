/**
 * The one place numbers are formatted for the screen (design-system skill: no `toFixed`, no browser-locale pipes). es-GT always.
 * formatMoney (integer cents) and formatQuantity (integer thousandths, ADR-0005) arrive with the first screen that shows them.
 */
const COUNT = new Intl.NumberFormat('es-GT', { maximumFractionDigits: 0 });

/** A whole number of things, such as the accounts in a drawer: "1,250". */
export function formatCount(value: number): string {
  return COUNT.format(value);
}

const GROUPED = new Intl.NumberFormat('es-GT', { maximumFractionDigits: 0 });
const INSTANT = new Intl.DateTimeFormat('es-GT', { timeZone: 'America/Guatemala', dateStyle: 'short', timeStyle: 'short' });

/**
 * Integer cents as an amount: `1,234.56`, a minus sign as text for a negative one. Integer arithmetic only, no `toFixed` and no
 * float division of the cents: the whole part is exact up to the API's largest amount.
 */
export function formatMoney(cents: number): string {
  const sign = cents < 0 ? '-' : '';
  const absolute = Math.abs(cents);
  const whole = Math.floor(absolute / 100);
  const fraction = String(absolute % 100).padStart(2, '0');
  return `${sign}${GROUPED.format(whole)}.${fraction}`;
}

/** An ISO date `YYYY-MM-DD` as `DD/MM/YYYY`, by splitting the text: a date has no time zone to shift it. */
export function formatDate(iso: string): string {
  const [year, month, day] = iso.split('-');
  return `${day}/${month}/${year}`;
}

/** An instant (ISO with a zone, as the API sends it) as local time in Guatemala: `18/11/2026 10:54`. */
export function formatInstant(iso: string): string {
  return INSTANT.format(new Date(iso)).replace(',', '');
}

/** Today's date in Guatemala as ISO, whatever the browser's own zone is (UTC-6 all year, no daylight saving). */
export function todayInGuatemala(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}
