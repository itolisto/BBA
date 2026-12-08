import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { BalanceSheetPage } from './balance-sheet/balance-sheet-page';
import { ControlsPage } from './controls/controls-page';
import { EquityChangesPage } from './equity-changes/equity-changes-page';
import { GeneralLedgerPage } from './general-ledger/general-ledger-page';
import { IncomeStatementPage } from './income-statement/income-statement-page';
import { JournalBookPage } from './journal-book/journal-book-page';
import { PurchaseBookPage } from './purchase-book/purchase-book-page';
import { ResultsByDimensionPage } from './results-by-dimension/results-by-dimension-page';
import { SalesBookPage } from './sales-book/sales-book-page';
import { TrialBalancePage } from './trial-balance/trial-balance-page';

const canRead = [requirePermission('report.read')];

export const REPORTING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'balanza' },
  { path: 'balanza', component: TrialBalancePage, canActivate: canRead },
  { path: 'libro-diario', component: JournalBookPage, canActivate: canRead },
  { path: 'libro-mayor', component: GeneralLedgerPage, canActivate: canRead },
  { path: 'estado-de-resultados', component: IncomeStatementPage, canActivate: canRead },
  { path: 'balance-general', component: BalanceSheetPage, canActivate: canRead },
  { path: 'cambios-en-el-patrimonio', component: EquityChangesPage, canActivate: canRead },
  { path: 'libro-de-compras', component: PurchaseBookPage, canActivate: canRead },
  { path: 'libro-de-ventas', component: SalesBookPage, canActivate: canRead },
  { path: 'resultado-por-dimension', component: ResultsByDimensionPage, canActivate: canRead },
  // The board moved into the boards' frame (ADR-0024, 1d); the old address keeps working, with its `?anio=`.
  { path: 'junta-directiva', redirectTo: '/tableros/junta-directiva' },
  { path: 'centro-de-control', component: ControlsPage, canActivate: canRead }
];
