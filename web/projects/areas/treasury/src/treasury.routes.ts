import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { BankAccountPage } from './bank-accounts/bank-account-page';
import { BankAccountsPage } from './bank-accounts/bank-accounts-page';
import { RubrosPage } from './cash-flow/rubros-page';
import { DepositsPage } from './deposits/deposits-page';
import { MovementPage } from './movements/movement-page';
import { MovementsPage } from './movements/movements-page';
import { PettyCashFundPage } from './petty-cash/fund-page';
import { PettyCashFundsPage } from './petty-cash/funds-page';
import { ProjectionPage } from './planning/projection-page';
import { TrayPage } from './planning/tray-page';
import { ImportPage } from './reconciliation/import-page';
import { ReconciliationReportPage } from './reconciliation/report-page';
import { StatementPage } from './reconciliation/statement-page';
import { StatementsPage } from './reconciliation/statements-page';
import { SettlementPage } from './settlements/settlement-page';
import { SettlementsPage } from './settlements/settlements-page';

const canRead = [requirePermission('bank.read')];

export const TREASURY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'cuentas-bancarias' },
  { path: 'cuentas-bancarias', component: BankAccountsPage, canActivate: canRead },
  { path: 'cuentas-bancarias/:id', component: BankAccountPage, canActivate: canRead },
  { path: 'movimientos', component: MovementsPage, canActivate: canRead },
  { path: 'movimientos/:id', component: MovementPage, canActivate: canRead },
  // Increment 10a: the bank reconciliation (UC-TRE-009..014, UC-TRE-019..025) and the card settlements (UC-TRE-015..018).
  { path: 'conciliacion', component: StatementsPage, canActivate: canRead },
  { path: 'conciliacion/importar', component: ImportPage, canActivate: [requirePermission('bank.reconcile')] },
  { path: 'conciliacion/estado', component: ReconciliationReportPage, canActivate: canRead },
  { path: 'conciliacion/:id', component: StatementPage, canActivate: canRead },
  { path: 'liquidaciones', component: SettlementsPage, canActivate: canRead },
  { path: 'depositos-en-transito', component: DepositsPage, canActivate: [requireAnyPermission('bank.reconcile', 'cash.read')] },
  { path: 'liquidaciones/:id', component: SettlementPage, canActivate: canRead },
  // Slice 18e (UC-TRE-026..031): the cash-flow rubros and the map of accounts to them; read with `report.read`, as the statement.
  { path: 'rubros-de-flujo', component: RubrosPage, canActivate: [requirePermission('report.read')] },
  // Slice 14g: the treasury tray (UC-REP-025) and the cash-flow projection (UC-REP-027, UC-REP-028, UC-TRE-036..043). UX-22
  // (provisional): the screen is for the treasury and accounting profiles, so its gate is `payment.read` alone; the endpoint still
  // lists each kind to whoever reads it (BR-TRE-025), the screen's gate does not protect the data.
  { path: 'bandeja', component: TrayPage, canActivate: [requirePermission('payment.read')] },
  { path: 'flujo-de-caja', component: ProjectionPage, canActivate: [requirePermission('cash_flow_plan.read')] },
  // Slice 14c-3 (UC-TRE-032..035): the petty-cash funds, read with `petty_cash.read`.
  { path: 'cajas-chicas', component: PettyCashFundsPage, canActivate: [requirePermission('petty_cash.read')] },
  { path: 'cajas-chicas/:id', component: PettyCashFundPage, canActivate: [requirePermission('petty_cash.read')] }
];
