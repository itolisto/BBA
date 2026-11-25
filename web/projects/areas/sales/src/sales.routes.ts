import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { SaleFormPage } from './sales/sale-form-page';
import { SalePage } from './sales/sale-page';
import { SalesPage } from './sales/sales-page';

const canRead = [requirePermission('sale.read')];

// `nueva` before `:id`, so "nueva" is never read as an id. The sales book (UC-SAL-005) is a book: it lives with the others in the
// reporting area (`/reportes/libro-de-ventas`).
export const SALES_ROUTES: Routes = [
  { path: '', component: SalesPage, canActivate: canRead },
  { path: 'nueva', component: SaleFormPage, canActivate: [requirePermission('sale.create')] },
  { path: ':id', component: SalePage, canActivate: canRead }
];
