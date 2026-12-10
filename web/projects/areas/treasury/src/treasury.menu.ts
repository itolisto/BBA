import type { MenuGroup } from '@bba/core';

/** The treasury area's menu entries (data only, alias `@bba/treasury/menu`): the shell imports this file, never the area's code. */
export const TREASURY_MENU: MenuGroup = {
  id: 'treasury',
  namespace: 'areas/treasury',
  entries: [
    {
      id: 'bank-accounts',
      label: 'treasury.menu.bankAccounts',
      icon: 'account_balance',
      route: '/tesoreria/cuentas-bancarias',
      permission: 'bank.read'
    },
    {
      id: 'bank-movements',
      label: 'treasury.menu.bankMovements',
      icon: 'payments',
      route: '/tesoreria/movimientos',
      permission: 'bank.read'
    },
    {
      id: 'bank-reconciliation',
      label: 'treasury.menu.reconciliation',
      icon: 'rule',
      route: '/tesoreria/conciliacion',
      permission: 'bank.read'
    },
    {
      id: 'card-settlements',
      label: 'treasury.menu.cardSettlements',
      icon: 'credit_card',
      route: '/tesoreria/liquidaciones',
      permission: 'bank.read'
    },
    // Slice 18e (UC-TRE-026, UC-TRE-027): V231 has no entry for the rubros and their map, so it names its group and closes Tesorería.
    {
      id: 'cash-flow-rubros',
      label: 'treasury.menu.cashFlowRubros',
      icon: 'account_tree',
      route: '/tesoreria/rubros-de-flujo',
      permission: 'report.read',
      group: 'treasury'
    }
  ]
};
