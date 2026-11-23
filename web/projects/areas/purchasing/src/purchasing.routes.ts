import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { InvoiceFormPage } from './invoices/invoice-form-page';
import { InvoicePage } from './invoices/invoice-page';
import { InvoicesPage } from './invoices/invoices-page';
import { OrderFormPage } from './orders/order-form-page';
import { OrderPage } from './orders/order-page';
import { OrdersPage } from './orders/orders-page';
import { PayablesPage } from './payables/payables-page';

const canRead = [requirePermission('purchase_order.read')];
const canCreate = [requirePermission('purchase_order.create')];
const canReadInvoices = [requirePermission('supplier_invoice.read')];
const canPostInvoices = [requirePermission('supplier_invoice.post')];

// `ordenes/nueva` before `ordenes/:id` (and `facturas/nueva` before `facturas/:id`), so "nueva" is never read as an id.
export const PURCHASING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'ordenes' },
  { path: 'ordenes', component: OrdersPage, canActivate: canRead },
  { path: 'ordenes/nueva', component: OrderFormPage, canActivate: canCreate },
  { path: 'ordenes/:id', component: OrderPage, canActivate: canRead },
  { path: 'ordenes/:id/editar', component: OrderFormPage, canActivate: canCreate },
  { path: 'facturas', component: InvoicesPage, canActivate: canReadInvoices },
  { path: 'facturas/nueva', component: InvoiceFormPage, canActivate: canPostInvoices },
  { path: 'facturas/:id', component: InvoicePage, canActivate: canReadInvoices },
  { path: 'cuentas-por-pagar', component: PayablesPage, canActivate: [requirePermission('payment.read')] }
];
