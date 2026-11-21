import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { BankAccountPage } from './bank-accounts/bank-account-page';
import { BankAccountsPage } from './bank-accounts/bank-accounts-page';

const canRead = [requirePermission('bank.read')];

export const TREASURY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'cuentas-bancarias' },
  { path: 'cuentas-bancarias', component: BankAccountsPage, canActivate: canRead },
  { path: 'cuentas-bancarias/:id', component: BankAccountPage, canActivate: canRead }
];
