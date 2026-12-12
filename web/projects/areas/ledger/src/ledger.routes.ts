import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ChartPage } from './chart/chart-page';
import { SystemAccountsPage } from './chart/system-accounts-page';
import { FxRatesPage } from './fx/fx-rates-page';
import { EntryDetailPage } from './journal/detail-page';
import { EntryPage } from './journal/entry-page';
import { RegisterPage } from './journal/register-page';
import { PeriodsPage } from './periods/periods-page';
import { YearClosePage } from './year-close/year-close-page';

export const LEDGER_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'plan-de-cuentas' },
  { path: 'plan-de-cuentas', component: ChartPage, canActivate: [requirePermission('account.read')] },
  { path: 'cuentas-del-sistema', component: SystemAccountsPage, canActivate: [requirePermission('account.read')] },
  { path: 'partidas', component: RegisterPage, canActivate: [requirePermission('journal.read')] },
  { path: 'nueva-partida', component: EntryPage, canActivate: [requirePermission('journal.post')] },
  { path: 'partidas/:id', component: EntryDetailPage, canActivate: [requirePermission('journal.read')] },
  { path: 'periodos', component: PeriodsPage, canActivate: [requirePermission('period.read')] },
  { path: 'cierre-del-ejercicio', component: YearClosePage, canActivate: [requirePermission('period.read')] },
  // UC-INT-009: any signed-in user reads the rates, so no permission guard (the rail's entry is the shell's `ALWAYS`, slice 16a).
  { path: 'tipos-de-cambio', component: FxRatesPage }
];
