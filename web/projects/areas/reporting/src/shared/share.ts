import { formatCount, formatMoney } from '@bba/ui';

/**
 * A row's share of the income (UC-REP-002) from the API's basis points, to one decimal of a percent: `6667` is "66.7 %". Integer
 * arithmetic only, rounded half away from zero as the server rounds; "—" when the API sends none (the total income is 0).
 */
export function shareText(basisPoints: number | null | undefined): string {
  if (basisPoints === null || basisPoints === undefined) return '—';
  const sign = basisPoints < 0 ? '-' : '';
  const tenths = Math.floor((Math.abs(basisPoints) + 5) / 10);
  return `${sign}${formatCount(Math.floor(tenths / 10))}.${tenths % 10} %`;
}

/** The share of the "Gran total" row: 100.0 % while there is income to share, else "—". */
export function totalShareText(totalIncome: number): string {
  return totalIncome === 0 ? '—' : shareText(10_000);
}

/** A part's share of a total in basis points, half away from zero as the server rounds; null when the total is 0 or below. */
export function partBp(part: number, total: number): number | null {
  return total > 0 ? Math.sign(part) * Math.round((Math.abs(part) * 10_000) / total) : null;
}

/** A figure of a comparative column (BR-FIN-010): the amount, or "—" when the compared period has no data. */
export function figureOrDash(cents: number | null | undefined): string {
  return cents === null || cents === undefined ? '—' : formatMoney(cents);
}

/**
 * A variation in percent from the API's basis points, with two decimals: `40000` is "400.00 %". Integer arithmetic only; "—" when
 * the API sends none (no data, or a comparative of zero, BR-FIN-010).
 */
export function variationText(basisPoints: number | null | undefined): string {
  if (basisPoints === null || basisPoints === undefined) return '—';
  const sign = basisPoints < 0 ? '-' : '';
  const absolute = Math.abs(basisPoints);
  return `${sign}${formatCount(Math.floor(absolute / 100))}.${String(absolute % 100).padStart(2, '0')} %`;
}
