import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ApprovalsPage } from './suppliers/approvals-page';
import { SupplierPage } from './suppliers/supplier-page';
import { SuppliersPage } from './suppliers/suppliers-page';

export const PARTNERS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'proveedores' },
  { path: 'proveedores', component: SuppliersPage, canActivate: [requirePermission('supplier.read')] },
  { path: 'proveedores/aprobaciones', pathMatch: 'full', redirectTo: 'proveedores/aprobaciones/por-revisar' },
  {
    path: 'proveedores/aprobaciones/por-revisar',
    component: ApprovalsPage,
    canActivate: [requirePermission('supplier.read')],
    data: { stage: 'PENDIENTE_VALIDACION' }
  },
  {
    path: 'proveedores/aprobaciones/por-aprobar',
    component: ApprovalsPage,
    canActivate: [requirePermission('supplier.read')],
    data: { stage: 'PENDIENTE_APROBACION' }
  },
  { path: 'proveedores/:id', component: SupplierPage, canActivate: [requirePermission('supplier.read')] }
];
