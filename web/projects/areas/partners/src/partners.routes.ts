import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { CustomerApprovalsPage } from './customers/approvals-page';
import { CustomerBatchPage } from './customers/batch-page';
import { CustomerBatchesPage } from './customers/batches-page';
import { CustomerCleanupPage } from './customers/cleanup-page';
import { CustomerPage } from './customers/customer-page';
import { CustomersPage } from './customers/customers-page';
import { RosterLoadPage } from './customers/roster-load-page';
import { EmployeePage } from './employees/employee-page';
import { EmployeesPage } from './employees/employees-page';
import { ApprovalsPage } from './suppliers/approvals-page';
import { SupplierPage } from './suppliers/supplier-page';
import { SuppliersPage } from './suppliers/suppliers-page';

/** UC-CLI-001 A5: the customer approvals tray and its three tabs open for who reviews, approves or loads rosters; the batch's page keeps `customer.read`. */
const canWorkTray = [requireAnyPermission('customer.review', 'customer.approve', 'customer.create')];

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
    canActivate: canWorkTray,
    data: { stage: 'PENDIENTE_VALIDACION' }
  },
  {
    path: 'clientes/aprobaciones/por-aprobar',
    component: CustomerApprovalsPage,
    canActivate: canWorkTray,
    data: { stage: 'PENDIENTE_APROBACION' }
  },
  // T-AR stage 3 (UC-CLI-010..012): the roster batches, a tab of the tray, a batch and the roster's load.
  { path: 'clientes/aprobaciones/lotes', component: CustomerBatchesPage, canActivate: canWorkTray },
  { path: 'clientes/lotes/nuevo', component: RosterLoadPage, canActivate: [requirePermission('customer.create')] },
  { path: 'clientes/lotes/:id', component: CustomerBatchPage, canActivate: [requirePermission('customer.read')] },
  // T-AR stage 4 (UC-CLI-013, UC-CLI-014): "Depuración de clientes".
  { path: 'clientes/depuracion', component: CustomerCleanupPage, canActivate: [requirePermission('customer.block')] },
  { path: 'clientes/:id', component: CustomerPage, canActivate: [requirePermission('customer.read')] },
  // Slice 14b stage 4 (UC-SUP-010..015): the employees as payees, in the rail's group "Nómina".
  { path: 'empleados', component: EmployeesPage, canActivate: [requirePermission('employee.read')] },
  { path: 'empleados/:id', component: EmployeePage, canActivate: [requirePermission('employee.read')] }
];
