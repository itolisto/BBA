import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { OrderFormPage } from './orders/order-form-page';
import { OrderPage } from './orders/order-page';
import { OrdersPage } from './orders/orders-page';

const canRead = [requirePermission('purchase_order.read')];
const canCreate = [requirePermission('purchase_order.create')];

// `ordenes/nueva` before `ordenes/:id`, so "nueva" is never read as an order's id.
export const PURCHASING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'ordenes' },
  { path: 'ordenes', component: OrdersPage, canActivate: canRead },
  { path: 'ordenes/nueva', component: OrderFormPage, canActivate: canCreate },
  { path: 'ordenes/:id', component: OrderPage, canActivate: canRead },
  { path: 'ordenes/:id/editar', component: OrderFormPage, canActivate: canCreate }
];
