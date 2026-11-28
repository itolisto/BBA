import type { MenuGroup } from '@bba/core';
import { AUDIT_MENU } from '@bba/audit/menu';
import { AUTH_MENU } from '@bba/auth/menu';
import { INTEGRATIONS_MENU } from '@bba/integrations/menu';
import { INVENTORY_MENU } from '@bba/inventory/menu';
import { LEDGER_MENU } from '@bba/ledger/menu';
import { ORG_MENU } from '@bba/org/menu';
import { PARTNERS_MENU } from '@bba/partners/menu';
import { PURCHASING_MENU } from '@bba/purchasing/menu';
import { REPORTING_MENU } from '@bba/reporting/menu';
import { SALES_MENU } from '@bba/sales/menu';
import { TREASURY_MENU } from '@bba/treasury/menu';

// One import per area, in menu order. An area adds its screens to its own <area>.menu.ts, never here.
export const MENU: readonly MenuGroup[] = [
  LEDGER_MENU,
  REPORTING_MENU,
  PARTNERS_MENU,
  PURCHASING_MENU,
  SALES_MENU,
  TREASURY_MENU,
  INTEGRATIONS_MENU,
  INVENTORY_MENU,
  ORG_MENU,
  AUTH_MENU,
  AUDIT_MENU
];

/** The groups and entries the user may open (an entry needs its permission and every one of `alsoRequires`); a group with none left is not shown (UC-AUTH-004 step 5). */
export function visibleMenu(menu: readonly MenuGroup[], can: (permission: string) => boolean): MenuGroup[] {
  return menu
    .map((group) => ({ ...group, entries: group.entries.filter((entry) => [entry.permission, ...(entry.alsoRequires ?? [])].every(can)) }))
    .filter((group) => group.entries.length > 0);
}
