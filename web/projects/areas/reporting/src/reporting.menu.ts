import type { MenuGroup } from '@bba/core';

/** The reporting area's menu entries (data only, alias `@bba/reporting/menu`): the shell imports this file, never the area's code. */
export const REPORTING_MENU: MenuGroup = {
  id: 'reporting',
  namespace: 'areas/reporting',
  entries: [
    {
      id: 'trial-balance',
      label: 'reporting.menu.trialBalance',
      icon: 'balance',
      route: '/reportes/balanza',
      permission: 'report.read',
      keywords: 'web.menu.keywords.trialBalance'
    },
    {
      id: 'journal-book',
      label: 'reporting.menu.journalBook',
      icon: 'menu_book',
      route: '/reportes/libro-diario',
      permission: 'report.read',
      keywords: 'web.menu.keywords.journalBook'
    },
    {
      id: 'general-ledger',
      label: 'reporting.menu.generalLedger',
      icon: 'list_alt',
      route: '/reportes/libro-mayor',
      permission: 'report.read',
      keywords: 'web.menu.keywords.generalLedger'
    },
    {
      id: 'income-statement',
      label: 'reporting.menu.incomeStatement',
      icon: 'trending_up',
      route: '/reportes/estado-de-resultados',
      permission: 'report.read',
      keywords: 'web.menu.keywords.incomeStatement'
    },
    {
      id: 'balance-sheet',
      label: 'reporting.menu.balanceSheet',
      icon: 'data_table',
      route: '/reportes/balance-general',
      permission: 'report.read',
      keywords: 'web.menu.keywords.balanceSheet'
    },
    {
      id: 'equity-changes',
      label: 'reporting.menu.equityChanges',
      icon: 'savings',
      route: '/reportes/cambios-en-el-patrimonio',
      permission: 'report.read',
      keywords: 'web.menu.keywords.equityChanges'
    },
    {
      id: 'purchase-book',
      label: 'reporting.menu.purchaseBook',
      icon: 'description',
      route: '/reportes/libro-de-compras',
      permission: 'report.read',
      keywords: 'web.menu.keywords.purchaseBook'
    },
    // UC-REP-026 (slice 14f stage 4): in the rail's "Contabilidad" with the taxes (rail.ts).
    {
      id: 'vat-withheld',
      label: 'reporting.menu.vatWithheld',
      icon: 'receipt_long',
      route: '/reportes/retenciones-iva-recibidas',
      permission: 'report.read',
      keywords: 'web.menu.keywords.vatWithheld'
    },
    {
      id: 'sales-book',
      label: 'reporting.menu.salesBook',
      icon: 'library_books',
      route: '/reportes/libro-de-ventas',
      permission: 'report.read',
      keywords: 'web.menu.keywords.salesBook'
    },
    {
      id: 'result-by-region',
      label: 'reporting.menu.resultByRegion',
      icon: 'domain',
      route: '/reportes/resultado-por-dimension',
      query: { tipo: 'regions' },
      permission: 'report.read',
      keywords: 'web.menu.keywords.resultByRegion'
    },
    // "Resultado por línea de negocio" opens the business-line matrix (UC-REP-018, V231 L28991); UC-REP-002's page keeps the other
    // kinds, its kind selector still offering the business lines.
    {
      id: 'result-by-business-line',
      label: 'reporting.menu.resultByBusinessLine',
      icon: 'folder',
      route: '/tableros/lineas-de-negocio',
      permission: 'report.read',
      keywords: 'web.menu.keywords.resultByBusinessLine'
    },
    // Slice 18b: the boards of V231's dashboards group, replacing the rail's "Próximamente" of the same ids.
    {
      id: 'control-panel',
      label: 'reporting.menu.controlPanel',
      icon: 'monitor_heart',
      route: '/tableros/panel-de-control',
      permission: 'report.read'
    },
    {
      id: 'board',
      label: 'reporting.menu.board',
      icon: 'groups',
      route: '/tableros/junta-directiva',
      permission: 'report.read',
      keywords: 'web.menu.keywords.board'
    },
    { id: 'management', label: 'reporting.menu.management', icon: 'bar_chart', route: '/tableros/gerencia', permission: 'report.read' },
    {
      id: 'business-line-profitability',
      label: 'reporting.menu.businessLineProfitability',
      icon: 'trending_up',
      route: '/tableros/lineas-de-negocio',
      permission: 'report.read'
    },
    {
      id: 'control-centre',
      label: 'reporting.menu.controls',
      icon: 'monitor_heart',
      route: '/reportes/centro-de-control',
      permission: 'report.read',
      keywords: 'web.menu.keywords.controlCentre'
    },
    // UC-FIN-011 (slice 18e): V231 has no entry for the statement (its "Flujo de caja histórico y proyectado" opens Treasury's planning,
    // slice 14g), so it names its group and sits among the statements of Reportería.
    {
      id: 'cash-flow-statement',
      label: 'reporting.menu.cashFlowStatement',
      icon: 'swap_horiz',
      route: '/reportes/flujo-de-efectivo',
      permission: 'report.read',
      group: 'reports',
      keywords: 'web.menu.keywords.cashFlowStatement'
    },
    // UC-REP-010 (slice 18c): V231 has no entry for it, so it names its group and closes Reportería.
    {
      id: 'budgets',
      label: 'reporting.menu.budgets',
      icon: 'savings',
      route: '/reportes/presupuestos',
      permission: 'budget.read',
      group: 'budgets'
    },
    // UC-REP-029, UC-REP-030 (V270 T-BUD B1): "Control presupuestario", V270's slot in the rail's Presupuestos (T-UI.md §4).
    {
      id: 'budget-control',
      label: 'reporting.menu.budgetControl',
      icon: 'rule',
      route: '/reportes/control-presupuestario',
      permission: 'budget.read',
      group: 'budgets',
      keywords: 'web.menu.keywords.budgetControl'
    },
    // UC-REP-032..039, UC-REP-047 (V270 T-BUD B2): V270's "Aprobación", "Mantenimiento" and "Ampliaciones o disminuciones" slots of the
    // rail's Presupuestos (T-UI.md §4); each replaces the "Próximamente" entry of its id.
    {
      id: 'budget-approvals',
      label: 'reporting.menu.budgetApprovals',
      icon: 'task_alt',
      route: '/reportes/aprobacion-presupuestaria',
      permission: 'budget.read',
      group: 'budgets'
    },
    {
      id: 'budget-maintenance',
      label: 'reporting.menu.budgetMaintenance',
      icon: 'edit',
      route: '/reportes/mantenimiento-presupuestario',
      permission: 'budget.read',
      group: 'budgets'
    },
    {
      id: 'budget-revisions',
      label: 'reporting.menu.budgetRevisions',
      icon: 'swap_horiz',
      route: '/reportes/ampliaciones-presupuestarias',
      permission: 'budget_segment.prepare',
      group: 'budgets'
    },
    // UC-REP-041..043 (V270 T-BUD B3): V270's "Reservas y compromisos" slot of the rail's Presupuestos; it replaces the "Próximamente" entry.
    {
      id: 'budget-reservations',
      label: 'reporting.menu.budgetReservations',
      icon: 'lock',
      route: '/reportes/reservas-y-compromisos',
      permission: 'budget.read',
      group: 'budgets'
    },
    // UC-REP-044, UC-REP-045 (V270 T-BUD B4): V270's "Simulación" slot of the rail's Presupuestos; it replaces the "Próximamente" entry.
    // A preparer of versions or of segments opens it (a line manager holds `budget_segment.prepare` alone).
    {
      id: 'budget-simulation',
      label: 'reporting.menu.budgetSimulation',
      icon: 'trending_up',
      route: '/reportes/simulacion-presupuestaria',
      permission: 'budget.prepare',
      anyOf: ['budget_segment.prepare'],
      group: 'budgets'
    },
    // UC-REP-016 (slice 18d): after "Presupuestos"; the actual is the books', so it also needs report.read (decision 3).
    {
      id: 'budget-execution',
      label: 'reporting.menu.budgetExecution',
      icon: 'trending_up',
      route: '/reportes/ejecucion-y-alertas',
      permission: 'budget.read',
      alsoRequires: ['report.read'],
      group: 'budgets',
      keywords: 'web.menu.keywords.budgetExecution'
    },
    // UC-INV-038 (slice 17-rest): V231's "Historial de costos", the rail's "Próximamente" of the same id in Compras.
    {
      id: 'purchase-history',
      label: 'reporting.menu.purchaseHistory',
      icon: 'history',
      route: '/reportes/compras/historial',
      permission: 'supplier_invoice.read',
      alsoRequires: ['product.read'],
      keywords: 'web.menu.keywords.purchaseHistory'
    },
    // UC-INV-037, UC-INV-039 (slice 17-rest): V231's "Reabastecimiento" and "Reportes de compras", at the end of Compras.
    {
      id: 'replenishment',
      label: 'reporting.menu.replenishment',
      icon: 'inventory_2',
      route: '/reportes/compras/reabastecimiento',
      permission: 'stock.read',
      alsoRequires: ['purchase_order.read'],
      group: 'purchases'
    },
    {
      id: 'purchases-by-supplier',
      label: 'reporting.menu.purchasesBySupplier',
      icon: 'bar_chart',
      route: '/reportes/compras/por-proveedor',
      permission: 'supplier_invoice.read',
      group: 'purchases'
    }
  ]
};
