import type { SelectOption } from '@bba/ui';
import type { TranslateService } from '@ngx-translate/core';

/** The presentation levels of the V41 chart (codes of 1, 2, 3, 5, 7 and 9 digits), as the trial balance and the balance sheet take them. */
export const LEVELS = [1, 2, 3, 4, 5, 6];

/** The level a report opens at: the prototype's "Nivel de presentación" default (L12070). */
export const DEFAULT_LEVEL = 4;

/** The `nivel` of the URL as a level, or the default when it is missing or not one. */
export function levelOf(nivel: string | undefined): number {
  const level = Number(nivel);
  return LEVELS.includes(level) ? level : DEFAULT_LEVEL;
}

/** The options of the level select, "Nivel 1" to "Nivel 6". */
export function levelOptions(translate: TranslateService): SelectOption[] {
  return LEVELS.map((level) => ({ value: String(level), label: translate.instant('reporting.common.levelN', { level }) as string }));
}
