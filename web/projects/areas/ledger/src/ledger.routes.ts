import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ChartPage } from './chart/chart-page';

export const LEDGER_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'plan-de-cuentas' },
  { path: 'plan-de-cuentas', component: ChartPage, canActivate: [requirePermission('account.read')] }
];
