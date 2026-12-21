import { todayInGuatemala } from '@bba/ui';

/** The first date the API takes for a statement (UC-ASO-083). */
export const STATEMENT_FIRST_DATE = '2000-01-01';

/** The date a query value names, when it is one the API takes (from 2000-01-01 to today); else null: today is meant. */
export function statementDate(value: string | null | undefined, today: string = todayInGuatemala()): string | null {
  const found = /^(\d{4})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/.exec(value ?? '');
  if (!found) return null;
  const parsed = new Date(`${found[0]}T00:00:00Z`);
  if (Number.isNaN(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== found[0]) return null;
  return found[0] >= STATEMENT_FIRST_DATE && found[0] <= today ? found[0] : null;
}

/** The name of the file the copy is saved as when the server names none (UC-ASO-084). */
export const copyFallbackName = (number: string, date: string): string => `estado-de-cuenta-${number}-${date}.html`;

/** The path of the statement's self-contained copy: a generated operation's own path (`FileDownload`, web/CLAUDE.md). */
export const copyPath = (memberId: string): string => `/api/v1/association/members/${memberId}/statement/copy`;
