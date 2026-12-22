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
      permission: 'account.read',
      keywords: 'web.menu.keywords.chartOfAccounts'
    },
    {
      id: 'journal-register',
      label: 'ledger.menu.register',
      icon: 'receipt_long',
      route: '/contabilidad/partidas',
      permission: 'journal.read',
      keywords: 'web.menu.keywords.journalRegister'
    },
    {
      id: 'new-entry',
      label: 'ledger.menu.newEntry',
      icon: 'add',
      route: '/contabilidad/nueva-partida',
      permission: 'journal.post',
      keywords: 'web.menu.keywords.newEntry'
    },
    {
      id: 'periods',
      label: 'ledger.menu.periods',
      icon: 'event',
      route: '/contabilidad/periodos',
      permission: 'period.read',
      keywords: 'web.menu.keywords.periods'
    },
    {
      id: 'year-close',
      label: 'ledger.menu.yearClose',
      icon: 'event',
      route: '/contabilidad/cierre-del-ejercicio',
      permission: 'period.read',
      keywords: 'web.menu.keywords.yearClose'
    },
    {
      // UX-16: the accountant's mapping of each automatic operation to its account was reachable only from the chart's button; it is
      // a configuration screen, so it has its own entry under Configuración (the label is the page's own title).
      id: 'system-accounts',
      label: 'ledger.system.title',
      icon: 'rule_settings',
      route: '/contabilidad/cuentas-del-sistema',
      permission: 'account.read',
      group: 'settings',
      keywords: 'web.menu.keywords.systemAccounts'
    }
  ]
};
