import { formatCount } from '@bba/ui';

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
