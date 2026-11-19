import { TranslateService } from '@ngx-translate/core';
import { formatDate } from '@bba/ui';
import type { MonthRange } from './months';

/** "Enero a noviembre de 2026", or "Marzo de 2026" for one month. */
export function monthsText(translate: TranslateService, range: MonthRange): string {
  const month = (value: number): string => translate.instant(`reporting.month.${value}`) as string;
  return range.from === range.to
    ? (translate.instant('reporting.common.oneMonth', { month: month(range.to), year: range.year }) as string)
    : (translate.instant('reporting.common.months', {
        from: month(range.from),
        to: month(range.to).toLowerCase(),
        year: range.year
      }) as string);
}

/** "Al cierre de noviembre de 2026". */
export function asOfText(translate: TranslateService, range: MonthRange): string {
  const month = (translate.instant(`reporting.month.${range.to}`) as string).toLowerCase();
  return translate.instant('reporting.common.asOf', { month, year: range.year }) as string;
}

/** "Del 01/11/2026 al 30/11/2026". */
export function datesText(translate: TranslateService, from: string, to: string): string {
  return translate.instant('reporting.common.dates', { from: formatDate(from), to: formatDate(to) }) as string;
}
