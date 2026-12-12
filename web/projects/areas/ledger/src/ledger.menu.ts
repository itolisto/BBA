import type { MenuGroup } from '@bba/core';

/** The ledger area's menu entries (data only, alias `@bba/ledger/menu`): the shell imports this file, never the area's code. */
export const LEDGER_MENU: MenuGroup = {
  id: 'ledger',
  namespace: 'areas/ledger',
  entries: [
    {
      id: 'chart-of-accounts',
      label: 'ledger.menu.chart',
      icon: 'account_tree',
      route: '/contabilidad/plan-de-cuentas',
      permission: 'account.read'
    },
    {
      id: 'journal-register',
      label: 'ledger.menu.register',
      icon: 'receipt_long',
      route: '/contabilidad/partidas',
      permission: 'journal.read'
    },
    {
      id: 'new-entry',
      label: 'ledger.menu.newEntry',
      icon: 'add',
      route: '/contabilidad/nueva-partida',
      permission: 'journal.post'
    },
    {
      id: 'periods',
      label: 'ledger.menu.periods',
      icon: 'event',
      route: '/contabilidad/periodos',
      permission: 'period.read'
    },
    {
      id: 'year-close',
      label: 'ledger.menu.yearClose',
      icon: 'event',
      route: '/contabilidad/cierre-del-ejercicio',
      permission: 'period.read'
    }
  ]
};
