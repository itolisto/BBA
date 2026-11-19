import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { SeriesPage } from './series/series-page';

export const ORG_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'series' },
  { path: 'series', component: SeriesPage, canActivate: [requirePermission('numbering.read')] }
];
