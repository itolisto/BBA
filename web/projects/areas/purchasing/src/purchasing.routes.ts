import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { InvoiceFormPage } from './invoices/invoice-form-page';
import { InvoicePage } from './invoices/invoice-page';
import { InvoicesPage } from './invoices/invoices-page';
import { OrderFormPage } from './orders/order-form-page';
import { OrderPage } from './orders/order-page';
import { OrdersPage } from './orders/orders-page';
import { PayablesPage } from './payables/payables-page';
import { SupplierStatementPage } from './payables/statement-page';
import { PaymentFormPage } from './payments/payment-form-page';
import { PaymentPage } from './payments/payment-page';
import { PaymentsPage } from './payments/payments-page';

const canRead = [requirePermission('purchase_order.read')];
const canCreate = [requirePermission('purchase_order.create')];
const canReadInvoices = [requirePermission('supplier_invoice.read')];
const canPostInvoices = [requirePermission('supplier_invoice.post')];
const canReadPayments = [requirePermission('payment.read')];
/** UC-PAY-030: a supplier's statement reads its invoices and its payments. */
const canReadStatement = [requirePermission('supplier_invoice.read'), requirePermission('payment.read')];

// `ordenes/nueva` before `ordenes/:id` (and `facturas/nueva`, `pagos/nuevo` likewise), so "nueva" is never read as an id;
// `estado-de-cuenta` is a path of its own, with no `:id` beside it.
export const PURCHASING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'ordenes' },
  { path: 'ordenes', component: OrdersPage, canActivate: canRead },
  { path: 'ordenes/nueva', component: OrderFormPage, canActivate: canCreate },
  { path: 'ordenes/:id', component: OrderPage, canActivate: canRead },
  { path: 'ordenes/:id/editar', component: OrderFormPage, canActivate: canCreate },
  { path: 'facturas', component: InvoicesPage, canActivate: canReadInvoices },
  { path: 'facturas/nueva', component: InvoiceFormPage, canActivate: canPostInvoices },
  { path: 'facturas/:id', component: InvoicePage, canActivate: canReadInvoices },
  { path: 'cuentas-por-pagar', component: PayablesPage, canActivate: canReadPayments },
  { path: 'estado-de-cuenta', component: SupplierStatementPage, canActivate: canReadStatement },
  { path: 'pagos', component: PaymentsPage, canActivate: canReadPayments },
  { path: 'pagos/nuevo', component: PaymentFormPage, canActivate: [requirePermission('payment.prepare')] },
  { path: 'pagos/:id', component: PaymentPage, canActivate: canReadPayments }
];
