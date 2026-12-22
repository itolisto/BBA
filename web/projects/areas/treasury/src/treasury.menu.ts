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
      permission: 'bank.read',
      keywords: 'web.menu.keywords.bankAccounts'
    },
    {
      id: 'bank-movements',
      label: 'treasury.menu.bankMovements',
      icon: 'payments',
      route: '/tesoreria/movimientos',
      permission: 'bank.read',
      keywords: 'web.menu.keywords.bankMovements'
    },
    {
      id: 'bank-reconciliation',
      label: 'treasury.menu.reconciliation',
      icon: 'rule',
      route: '/tesoreria/conciliacion',
      permission: 'bank.read',
      keywords: 'web.menu.keywords.bankReconciliation'
    },
    // Slice 14e (UC-POS-023): the cash deposits waiting for treasury's confirmation with the bank's line.
    {
      id: 'deposits-in-transit',
      label: 'treasury.menu.depositsInTransit',
      icon: 'local_shipping',
      route: '/tesoreria/depositos-en-transito',
      permission: 'bank.reconcile',
      anyOf: ['cash.read']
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
    },
    // Slice 14g: V231's "Flujo de caja histórico y proyectado" (its rail slot `cash-flow`), and the tray, which V231 has no
    // slot for, in its group.
    {
      id: 'cash-flow',
      label: 'treasury.menu.cashFlow',
      icon: 'trending_up',
      route: '/tesoreria/flujo-de-caja',
      permission: 'cash_flow_plan.read',
      keywords: 'web.menu.keywords.cashFlow'
    },
    {
      id: 'treasury-tray',
      label: 'treasury.menu.tray',
      icon: 'inbox',
      route: '/tesoreria/bandeja',
      // UX-22: offered to the treasury and accounting profiles only (`payment.read`: TESORERIA, CONTADOR, FIN_GER, AUDITOR, ADMIN),
      // no longer to whoever reads one kind of document (a cashier's `receipt.read`, a buyer's `advance.read`). The route and the
      // endpoint keep their wider gate (UC-REP-025, BR-TRE-025): the menu is the only thing narrowed here.
      permission: 'payment.read',
      group: 'treasury',
      keywords: 'web.menu.keywords.treasuryTray'
    },
    // Slice 14c-3 (UC-TRE-032): V231 has no slot for the petty-cash funds, so the entry names its group.
    {
      id: 'petty-cash-funds',
      label: 'treasury.menu.pettyCashFunds',
      icon: 'savings',
      route: '/tesoreria/cajas-chicas',
      permission: 'petty_cash.read',
      group: 'treasury',
      keywords: 'web.menu.keywords.pettyCashFunds'
    }
  ]
};
