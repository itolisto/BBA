import type { Figure } from '@bba/api';
import { type StatusTone, formatCount, formatMoney } from '@bba/ui';
import { shareText } from '../shared/share';

export type FigureLevel = 'GOOD' | 'WARNING' | 'BAD';

/**
 * A ratio of the home page and the board (UC-REP-003 `currentRatio`, `quickRatio`) from the API's basis points, with two decimals:
 * `12000` is "1.20". Integer arithmetic only, half away from zero; "—" when the API sends no value (current liabilities at 0 or
 * below, BR-REP-006).
 */
export function ratioText(basisPoints: number | null | undefined): string {
  if (basisPoints === null || basisPoints === undefined) return '—';
  const sign = basisPoints < 0 ? '-' : '';
  const hundredths = Math.floor((Math.abs(basisPoints) + 50) / 100);
  return `${sign}${formatCount(Math.floor(hundredths / 100))}.${String(hundredths % 100).padStart(2, '0')}`;
}

/** A margin (UC-REP-003 `grossMarginBp`, `netMarginBp`) as a percent with one decimal: `2000` is "20.0 %"; "—" with no value. */
export function marginText(basisPoints: number | null | undefined): string {
  return shareText(basisPoints);
}

/** The tone of a figure's level (components.md, "Key figure"): Sano, Atención, Riesgo. No level, no tag. */
export function levelTone(level: FigureLevel | null | undefined): StatusTone | null {
  switch (level) {
    case 'GOOD':
      return 'success';
    case 'WARNING':
      return 'warning';
    case 'BAD':
      return 'danger';
    default:
      return null;
  }
}

/** A figure with no value carries no level, whatever the API sends (BR-REP-006: `level` is null when `value` is). */
export function levelOf(figure: Figure | null | undefined): FigureLevel | null {
  if (!figure || figure.value === null || figure.value === undefined) return null;
  return figure.level ?? null;
}

/** "Q 1,234.56" from integer cents, the way the other dashboards' tiles show money. */
export function moneyText(cents: number): string {
  return `Q ${formatMoney(cents)}`;
}

/** The last part of the key of a text that changes with a count (`<key>.one`, `<key>.other`): `one` for 1, `other` for any other. */
export function plural(count: number): 'one' | 'other' {
  return count === 1 ? 'one' : 'other';
}
