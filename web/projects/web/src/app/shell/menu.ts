import type { MenuGroup } from '@bba/core';
import { ASSETS_MENU } from '@bba/assets/menu';
import { ASSOCIATION_MENU } from '@bba/association/menu';
import { AUDIT_MENU } from '@bba/audit/menu';
import { AUTH_MENU } from '@bba/auth/menu';
import { INTEGRATIONS_MENU } from '@bba/integrations/menu';
import { INVENTORY_MENU } from '@bba/inventory/menu';
import { LEDGER_MENU } from '@bba/ledger/menu';
import { ORG_MENU } from '@bba/org/menu';
import { PARTNERS_MENU } from '@bba/partners/menu';
import { PAYROLL_MENU } from '@bba/payroll/menu';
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
  ASSETS_MENU,
  PAYROLL_MENU,
  ORG_MENU,
  AUTH_MENU,
  AUDIT_MENU,
  ASSOCIATION_MENU
];
