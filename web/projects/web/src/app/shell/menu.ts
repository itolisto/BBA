import type { MenuGroup } from '@bba/core';
import { LEDGER_MENU } from '@bba/ledger/menu';
import { ORG_MENU } from '@bba/org/menu';
import { REPORTING_MENU } from '@bba/reporting/menu';

// One import per area, in menu order. An area adds its screens to its own <area>.menu.ts, never here.
export const MENU: readonly MenuGroup[] = [LEDGER_MENU, REPORTING_MENU, ORG_MENU];

/** The groups and entries the user may open; a group with none left is not shown (UC-AUTH-004 step 5). */
export function visibleMenu(menu: readonly MenuGroup[], can: (permission: string) => boolean): MenuGroup[] {
  return menu
    .map((group) => ({ ...group, entries: group.entries.filter((entry) => can(entry.permission)) }))
    .filter((group) => group.entries.length > 0);
}
