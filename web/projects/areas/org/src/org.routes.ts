import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { DimensionsLayout } from './dimensions/dimensions-layout';
import { RegionsPage } from './dimensions/regions-page';
import { StructurePage } from './dimensions/structure-page';
import { ValuesPage } from './dimensions/values-page';
import { SeriesPage } from './series/series-page';

export const ORG_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'series' },
  { path: 'series', component: SeriesPage, canActivate: [requirePermission('numbering.read')] },
  {
    path: 'dimensiones',
    component: DimensionsLayout,
    canActivate: [requirePermission('dimension.read')],
    children: [
      { path: '', component: StructurePage },
      { path: 'sucursales', component: RegionsPage },
      { path: 'centros-de-costo', component: ValuesPage, data: { kind: 'cost-centers' } },
      { path: 'lineas-de-negocio', component: ValuesPage, data: { kind: 'business-lines' } },
      { path: 'proyectos', component: ValuesPage, data: { kind: 'projects' } }
    ]
  }
];
