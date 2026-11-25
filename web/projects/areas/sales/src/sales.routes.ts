import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { ReceiptFormPage } from './receipts/receipt-form-page';
import { ReceiptPage } from './receipts/receipt-page';
import { ReceiptsPage } from './receipts/receipts-page';
import { ReceivablesPage } from './receivables/receivables-page';
import { SaleFormPage } from './sales/sale-form-page';
import { SalePage } from './sales/sale-page';
import { SalesPage } from './sales/sales-page';

const canRead = [requirePermission('sale.read')];
const canReadReceipts = [requirePermission('receipt.read')];

// The fixed paths (`nueva`, `cuentas-por-cobrar`, `cobros`, `cobros/nuevo`) before `:id` and `cobros/:id`, so none is read as an id.
// The sales book (UC-SAL-005) is a book: it lives with the others in the reporting area (`/reportes/libro-de-ventas`).
export const SALES_ROUTES: Routes = [
  { path: '', component: SalesPage, canActivate: canRead },
  { path: 'nueva', component: SaleFormPage, canActivate: [requirePermission('sale.create')] },
  { path: 'cuentas-por-cobrar', component: ReceivablesPage, canActivate: canRead },
  { path: 'cobros', component: ReceiptsPage, canActivate: canReadReceipts },
  { path: 'cobros/nuevo', component: ReceiptFormPage, canActivate: [requirePermission('receipt.create')] },
  { path: 'cobros/:id', component: ReceiptPage, canActivate: canReadReceipts },
  { path: ':id', component: SalePage, canActivate: canRead }
];
