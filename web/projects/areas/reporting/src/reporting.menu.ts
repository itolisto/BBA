import type { MenuGroup } from '@bba/core';

/** The reporting area's menu entries (data only, alias `@bba/reporting/menu`): the shell imports this file, never the area's code. */
export const REPORTING_MENU: MenuGroup = {
  id: 'reporting',
  namespace: 'areas/reporting',
  label: 'reporting.menu.group',
  entries: [
    { id: 'trial-balance', label: 'reporting.menu.trialBalance', icon: 'balance', route: '/reportes/balanza', permission: 'report.read' },
    {
      id: 'journal-book',
      label: 'reporting.menu.journalBook',
      icon: 'menu_book',
      route: '/reportes/libro-diario',
      permission: 'report.read'
    },
    {
      id: 'general-ledger',
      label: 'reporting.menu.generalLedger',
      icon: 'list_alt',
      route: '/reportes/libro-mayor',
      permission: 'report.read'
    },
    {
      id: 'income-statement',
      label: 'reporting.menu.incomeStatement',
      icon: 'trending_up',
      route: '/reportes/estado-de-resultados',
      permission: 'report.read'
    },
    {
      id: 'balance-sheet',
      label: 'reporting.menu.balanceSheet',
      icon: 'data_table',
      route: '/reportes/balance-general',
      permission: 'report.read'
    },
    {
      id: 'equity-changes',
      label: 'reporting.menu.equityChanges',
      icon: 'savings',
      route: '/reportes/cambios-en-el-patrimonio',
      permission: 'report.read'
    },
    {
      id: 'purchase-book',
      label: 'reporting.menu.purchaseBook',
      icon: 'description',
      route: '/reportes/libro-de-compras',
      permission: 'report.read'
    },
    {
      id: 'sales-book',
      label: 'reporting.menu.salesBook',
      icon: 'library_books',
      route: '/reportes/libro-de-ventas',
      permission: 'report.read'
    },
    {
      id: 'result-by-region',
      label: 'reporting.menu.resultByRegion',
      icon: 'domain',
      route: '/reportes/resultado-por-dimension',
      query: { tipo: 'regions' },
      permission: 'report.read'
    },
    {
      id: 'result-by-business-line',
      label: 'reporting.menu.resultByBusinessLine',
      icon: 'folder',
      route: '/reportes/resultado-por-dimension',
      query: { tipo: 'business-lines' },
      permission: 'report.read'
    },
    { id: 'board', label: 'reporting.menu.board', icon: 'groups', route: '/reportes/junta-directiva', permission: 'report.read' },
    {
      id: 'control-centre',
      label: 'reporting.menu.controls',
      icon: 'monitor_heart',
      route: '/reportes/centro-de-control',
      permission: 'report.read'
    }
  ]
};
