import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { FilePage } from './files/file-page';
import { FilesPage } from './files/files-page';
import { RulesPage } from './rules/rules-page';

const canRead = [requirePermission('payroll.read')];

// Slice 20a: "Expedientes" (UC-PRL-003..009) and "Reglas Guatemala" (UC-PRL-001, UC-PRL-002, UC-PRL-041).
export const PAYROLL_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'expedientes' },
  { path: 'expedientes', component: FilesPage, canActivate: canRead },
  { path: 'expedientes/:id', component: FilePage, canActivate: canRead },
  { path: 'reglas', component: RulesPage, canActivate: canRead }
];
