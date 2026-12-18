import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { BalanceSheetPage } from './balance-sheet/balance-sheet-page';
import { BudgetControlPage } from './budgets/budget-control-page';
import { BudgetExecutionPage } from './budget-execution/budget-execution-page';
import { BudgetMaintenancePage } from './budgets/budget-maintenance-page';
import { BudgetReservationsPage } from './budgets/budget-reservations-page';
import { BudgetSegmentPage } from './budgets/budget-segment-page';
import { BudgetSegmentsPage } from './budgets/budget-segments-page';
import { BudgetSimulationPage } from './budgets/budget-simulation-page';
import { BudgetStatementPage } from './budgets/budget-statement-page';
import { BudgetVersionPage } from './budgets/budget-version-page';
import { BudgetsPage } from './budgets/budgets-page';
import { CashFlowPage } from './cash-flow/cash-flow-page';
import { ControlsPage } from './controls/controls-page';
import { EquityChangesPage } from './equity-changes/equity-changes-page';
import { GeneralLedgerPage } from './general-ledger/general-ledger-page';
import { IncomeStatementPage } from './income-statement/income-statement-page';
import { JournalBookPage } from './journal-book/journal-book-page';
import { PurchaseBookPage } from './purchase-book/purchase-book-page';
import { PurchaseHistoryPage } from './purchase-reports/purchase-history-page';
import { PurchasesBySupplierPage } from './purchase-reports/purchases-by-supplier-page';
import { ReplenishmentPage } from './purchase-reports/replenishment-page';
import { ResultsByDimensionPage } from './results-by-dimension/results-by-dimension-page';
import { SalesBookPage } from './sales-book/sales-book-page';
import { TrialBalancePage } from './trial-balance/trial-balance-page';
import { VatWithheldPage } from './vat-withheld/vat-withheld-page';

const canRead = [requirePermission('report.read')];
const canReadBudget = [requirePermission('budget.read')];
// V270 T-BUD B2: the segments are read by who reads the budget and by a line manager (who prepares segments), as the API's list says.
const canSeeSegments = [requireAnyPermission('budget.read', 'budget_segment.prepare')];

export const REPORTING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'balanza' },
  { path: 'balanza', component: TrialBalancePage, canActivate: canRead },
  { path: 'libro-diario', component: JournalBookPage, canActivate: canRead },
  { path: 'libro-mayor', component: GeneralLedgerPage, canActivate: canRead },
  { path: 'estado-de-resultados', component: IncomeStatementPage, canActivate: canRead },
  { path: 'balance-general', component: BalanceSheetPage, canActivate: canRead },
  { path: 'cambios-en-el-patrimonio', component: EquityChangesPage, canActivate: canRead },
  // UC-FIN-011, UC-FIN-012 (slice 18e): the cash-flow statement and the movements behind a figure (a side panel of this page).
  { path: 'flujo-de-efectivo', component: CashFlowPage, canActivate: canRead },
  { path: 'libro-de-compras', component: PurchaseBookPage, canActivate: canRead },
  { path: 'libro-de-ventas', component: SalesBookPage, canActivate: canRead },
  // UC-REP-026 (slice 14f stage 4): the IVA the company's customers and card processors withheld in a month.
  { path: 'retenciones-iva-recibidas', component: VatWithheldPage, canActivate: canRead },
  { path: 'resultado-por-dimension', component: ResultsByDimensionPage, canActivate: canRead },
  // The board moved into the boards' frame (ADR-0024, 1d); the old address keeps working, with its `?anio=`.
  { path: 'junta-directiva', redirectTo: '/tableros/junta-directiva' },
  { path: 'centro-de-control', component: ControlsPage, canActivate: canRead },
  // UC-REP-010, UC-REP-011 (slice 18c): a year's budget versions and one version.
  { path: 'presupuestos', component: BudgetsPage, canActivate: canReadBudget },
  { path: 'presupuestos/:id', component: BudgetVersionPage, canActivate: canReadBudget },
  // UC-REP-044, UC-REP-045 (V270 T-BUD B4): "Simulación", for who prepares a version or a segment.
  {
    path: 'simulacion-presupuestaria',
    component: BudgetSimulationPage,
    canActivate: [requireAnyPermission('budget.prepare', 'budget_segment.prepare')]
  },
  // UC-REP-046 (V270 T-BUD B4): the budget as an income statement, with the annual goal; the actual is the books', so both codes.
  { path: 'presupuesto-estado-de-resultados', component: BudgetStatementPage, canActivate: [...canReadBudget, ...canRead] },
  // UC-REP-029, UC-REP-030 (V270 T-BUD B1): the year's warning threshold and its history.
  { path: 'control-presupuestario', component: BudgetControlPage, canActivate: canReadBudget },
  // UC-REP-032..039, UC-REP-047 (V270 T-BUD B2): "Aprobación", "Mantenimiento", "Ampliaciones o disminuciones" and one segment.
  { path: 'aprobacion-presupuestaria', component: BudgetSegmentsPage, data: { mode: 'approval' }, canActivate: canSeeSegments },
  { path: 'mantenimiento-presupuestario', component: BudgetMaintenancePage, canActivate: canReadBudget },
  { path: 'ampliaciones-presupuestarias', component: BudgetSegmentsPage, data: { mode: 'revisions' }, canActivate: canSeeSegments },
  { path: 'segmentos-presupuestarios/:id', component: BudgetSegmentPage, canActivate: canSeeSegments },
  // UC-REP-041..043 (V270 T-BUD B3): "Reservas y compromisos", read by who reads the budget and by a creator of reservations (their own).
  {
    path: 'reservas-y-compromisos',
    component: BudgetReservationsPage,
    canActivate: [requireAnyPermission('budget.read', 'budget_reservation.create')]
  },
  // UC-REP-016 (slice 18d): the budget against the books, for whoever reads both (the actual is the books', decision 3).
  // V270 T-BUD B1: "Ejecución y alertas"; the 18d address keeps working, with its query.
  { path: 'ejecucion-y-alertas', component: BudgetExecutionPage, canActivate: [...canReadBudget, ...canRead] },
  { path: 'presupuesto-y-ejecucion', redirectTo: 'ejecucion-y-alertas' },
  // UC-INV-037..039 (slice 17-rest): the purchase reports, each behind both codes its endpoint checks (BR-APR-005).
  {
    path: 'compras/reabastecimiento',
    component: ReplenishmentPage,
    canActivate: [requirePermission('stock.read'), requirePermission('purchase_order.read')]
  },
  {
    path: 'compras/historial',
    component: PurchaseHistoryPage,
    canActivate: [requirePermission('supplier_invoice.read'), requirePermission('product.read')]
  },
  { path: 'compras/por-proveedor', component: PurchasesBySupplierPage, canActivate: [requirePermission('supplier_invoice.read')] }
];
