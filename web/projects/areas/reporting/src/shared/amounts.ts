import { formatMoney } from '@bba/ui';

/** A column of a book or a balance where most cells are empty: zero shows as a dash, so the figures stand out. */
export function amountOrDash(cents: number): string {
  return cents === 0 ? '—' : formatMoney(cents);
}
