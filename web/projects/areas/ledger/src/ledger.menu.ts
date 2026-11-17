import type { MenuGroup } from '@bba/core';

/** The ledger area's menu entries (data only, alias `@bba/ledger/menu`): the shell imports this file, never the area's code. */
export const LEDGER_MENU: MenuGroup = {
  id: 'ledger',
  namespace: 'areas/ledger',
  label: 'ledger.menu.group',
  entries: [
    {
      id: 'chart-of-accounts',
      label: 'ledger.menu.chart',
      icon: 'account_tree',
      route: '/contabilidad/plan-de-cuentas',
      permission: 'account.read'
    }
  ]
};
