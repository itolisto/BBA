import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { DimensionsLayout } from './dimensions/dimensions-layout';
import { CompanyPage } from './company/company-page';
import { RegionsPage } from './dimensions/regions-page';
import { StructurePage } from './dimensions/structure-page';
import { ValuesPage } from './dimensions/values-page';
import { SeriesPage } from './series/series-page';

export const ORG_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'series' },
  { path: 'series', component: SeriesPage, canActivate: [requirePermission('numbering.read')] },
  { path: 'empresa', component: CompanyPage, canActivate: [requirePermission('company.update')] },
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
