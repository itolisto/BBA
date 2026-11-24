import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { CustomerApprovalsPage } from './customers/approvals-page';
import { CustomerPage } from './customers/customer-page';
import { CustomersPage } from './customers/customers-page';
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
  { path: 'proveedores/:id', component: SupplierPage, canActivate: [requirePermission('supplier.read')] },
  { path: 'clientes', component: CustomersPage, canActivate: [requirePermission('customer.read')] },
  { path: 'clientes/aprobaciones', pathMatch: 'full', redirectTo: 'clientes/aprobaciones/por-revisar' },
  {
    path: 'clientes/aprobaciones/por-revisar',
    component: CustomerApprovalsPage,
    canActivate: [requirePermission('customer.read')],
    data: { stage: 'PENDIENTE_VALIDACION' }
  },
  {
    path: 'clientes/aprobaciones/por-aprobar',
    component: CustomerApprovalsPage,
    canActivate: [requirePermission('customer.read')],
    data: { stage: 'PENDIENTE_APROBACION' }
  },
  { path: 'clientes/:id', component: CustomerPage, canActivate: [requirePermission('customer.read')] }
];
