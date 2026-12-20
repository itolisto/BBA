import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { AdvancePage } from './advances/advance-page';
import { AdvancesPage } from './advances/advances-page';
import { RefundPage } from './advances/refund-page';
import { ImportDocumentPage } from './imports/import-document-page';
import { ImportFormPage } from './imports/import-form-page';
import { ImportPage } from './imports/import-page';
import { ImportsPage } from './imports/imports-page';
import { InvoiceFormPage } from './invoices/invoice-form-page';
import { InvoicePage } from './invoices/invoice-page';
import { InvoicesPage } from './invoices/invoices-page';
import { IsrWithholdingsPage } from './isr/isr-withholdings-page';
import { OrderFormPage } from './orders/order-form-page';
import { OrderPage } from './orders/order-page';
import { OrdersPage } from './orders/orders-page';
import { PayablesPage } from './payables/payables-page';
import { SupplierStatementPage } from './payables/statement-page';
import { InvoiceAndPayPage } from './payments/invoice-and-pay-page';
import { PaymentFormPage } from './payments/payment-form-page';
import { PaymentPage } from './payments/payment-page';
import { PaymentsPage } from './payments/payments-page';
import { CreditNoteFormPage } from './credit-notes/credit-note-form-page';
import { CreditNotePage } from './credit-notes/credit-note-page';
import { CreditNotesPage } from './credit-notes/credit-notes-page';
import { EmployeeAdvancePage } from './employees/employee-advance-page';
import { EmployeeAdvancesPage } from './employees/employee-advances-page';
import { EmployeePaymentFormPage } from './employees/employee-payment-form-page';
import { EmployeePaymentPage } from './employees/employee-payment-page';
import { SalaryAdvanceFormPage } from './employees/salary-advance-form-page';
import { EmployeePaymentsPage } from './employees/employee-payments-page';
import { FundReportFormPage } from './petty-cash/fund-report-form-page';
import { FundRestoreFormPage } from './petty-cash/fund-restore-form-page';
import { PettyCashVoucherFormPage } from './petty-cash/voucher-form-page';
import { PettyCashVoucherPage } from './petty-cash/voucher-page';
import { PettyCashVouchersPage } from './petty-cash/vouchers-page';
import { ExpenseReportFormPage } from './employees/expense-report-form-page';
import { ExpenseReportPage } from './employees/expense-report-page';
import { ExpenseReportsPage } from './employees/expense-reports-page';
import { RegularisationPage } from './regularisations/regularisation-page';
import { RegularisationsPage } from './regularisations/regularisations-page';
import { SatPaymentFormPage } from './sat/sat-payment-form-page';
import { SatPaymentPage } from './sat/sat-payment-page';
import { SatPaymentsPage } from './sat/sat-payments-page';

const canRead = [requirePermission('purchase_order.read')];
const canCreate = [requirePermission('purchase_order.create')];
const canReadInvoices = [requirePermission('supplier_invoice.read')];
const canPostInvoices = [requirePermission('supplier_invoice.post')];
const canReadPayments = [requirePermission('payment.read')];
/** UC-PAY-030: a supplier's statement reads its invoices and its payments. */
const canReadStatement = [requirePermission('supplier_invoice.read'), requirePermission('payment.read')];

// `ordenes/nueva` before `ordenes/:id` (and `facturas/nueva`, `pagos/nuevo`, `pagos-sat/nuevo` likewise), so "nueva" is never read as an id;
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
  // UC-PAY-003 A6 (slice 14b stage 2): both codes, the record's and the payment's.
  {
    path: 'pagos/registrar-y-pagar',
    component: InvoiceAndPayPage,
    canActivate: [requirePermission('supplier_invoice.post'), requirePermission('payment.prepare')]
  },
  { path: 'pagos/:id', component: PaymentPage, canActivate: canReadPayments },
  // 14a: the ISR withheld at payment and its payment to SAT (UC-PAY-016..024).
  { path: 'retenciones-isr', component: IsrWithholdingsPage, canActivate: canReadPayments },
  { path: 'pagos-sat', component: SatPaymentsPage, canActivate: canReadPayments },
  { path: 'pagos-sat/nuevo', component: SatPaymentFormPage, canActivate: [requirePermission('payment.prepare')] },
  { path: 'pagos-sat/:id', component: SatPaymentPage, canActivate: canReadPayments },
  // Slice 14c-1 stage d: the advances (UC-PAY-027..029, UC-PAY-040) and their refunds (UC-PAY-031..034); `reintegros/:id` before `:id`.
  { path: 'anticipos', component: AdvancesPage, canActivate: [requirePermission('advance.read')] },
  { path: 'anticipos/reintegros/:id', component: RefundPage, canActivate: [requirePermission('advance.read')] },
  { path: 'anticipos/:id', component: AdvancePage, canActivate: [requirePermission('advance.read')] },
  // Slice 16c: the import files (UC-PUR-020..026, UC-PUR-030, UC-PUR-031) and the import document of a supplier from abroad (UC-PAY-003
  // as revised); `nuevo` and `documento` before `:id`, so neither is read as an id.
  { path: 'importaciones', component: ImportsPage, canActivate: [requirePermission('import_file.read')] },
  { path: 'importaciones/nuevo', component: ImportFormPage, canActivate: [requirePermission('import_file.create')] },
  { path: 'importaciones/documento', component: ImportDocumentPage, canActivate: [requirePermission('supplier_invoice.post')] },
  { path: 'importaciones/:id', component: ImportPage, canActivate: [requirePermission('import_file.read')] },
  { path: 'importaciones/:id/editar', component: ImportFormPage, canActivate: [requirePermission('import_file.create')] },
  // Slice 14d-2: the supplier's regularisation notes (UC-PAY-054..059).
  { path: 'regularizaciones', component: RegularisationsPage, canActivate: canReadInvoices },
  { path: 'regularizaciones/:id', component: RegularisationPage, canActivate: canReadInvoices },
  // Slice 14c-2: employee advances, their payments and the expense reports that settle them (UC-PAY-041..048, UC-PAY-060..064).
  { path: 'anticipos-empleados', component: EmployeeAdvancesPage, canActivate: [requirePermission('advance.read')] },
  { path: 'anticipos-empleados/:id', component: EmployeeAdvancePage, canActivate: [requirePermission('advance.read')] },
  { path: 'pagos-empleados', component: EmployeePaymentsPage, canActivate: [requirePermission('payment.read')] },
  { path: 'pagos-empleados/nuevo', component: EmployeePaymentFormPage, canActivate: [requirePermission('payment.prepare')] },
  { path: 'pagos-empleados/anticipo-sueldo', component: SalaryAdvanceFormPage, canActivate: [requirePermission('payment.prepare')] },
  // Slice 14c-3 (UC-PAY-060 with a `FONDO` line): the payment to a fund's custodian that restores it.
  { path: 'pagos-empleados/restituir', component: FundRestoreFormPage, canActivate: [requirePermission('payment.prepare')] },
  { path: 'pagos-empleados/:id', component: EmployeePaymentPage, canActivate: [requirePermission('payment.read')] },
  { path: 'liquidaciones', component: ExpenseReportsPage, canActivate: [requirePermission('advance.read')] },
  { path: 'liquidaciones/nueva', component: ExpenseReportFormPage, canActivate: [requirePermission('expense_report.create')] },
  // Slice 14c-3 (UC-PAY-043 of a fund): the report that replenishes a petty-cash fund from its open vouchers.
  { path: 'liquidaciones/caja-chica', component: FundReportFormPage, canActivate: [requirePermission('expense_report.create')] },
  { path: 'liquidaciones/:id', component: ExpenseReportPage, canActivate: [requirePermission('advance.read')] },
  // Slice 14c-3: the petty-cash vouchers (UC-PAY-049, UC-PAY-065..067).
  { path: 'comprobantes-caja-chica', component: PettyCashVouchersPage, canActivate: [requirePermission('petty_cash.read')] },
  { path: 'comprobantes-caja-chica/nuevo', component: PettyCashVoucherFormPage, canActivate: [requirePermission('petty_cash.operate')] },
  { path: 'comprobantes-caja-chica/:id', component: PettyCashVoucherPage, canActivate: [requirePermission('petty_cash.read')] },
  // Slice 14d-1: the suppliers' credit notes (UC-PAY-050..053).
  { path: 'notas-de-credito', component: CreditNotesPage, canActivate: canReadInvoices },
  { path: 'notas-de-credito/nueva', component: CreditNoteFormPage, canActivate: canPostInvoices },
  { path: 'notas-de-credito/:id', component: CreditNotePage, canActivate: canReadInvoices }
];
