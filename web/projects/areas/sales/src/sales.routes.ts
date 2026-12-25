import { Routes } from '@angular/router';
import { requireAnyPermission, requirePermission } from '@bba/core';
import { leaveGuard } from '@bba/ui/leave-guard';
import { BatchBillingPage } from './billing/batch-billing-page';
import { BillPage } from './billing/bill-page';
import { CashDeskPage } from './cash/cash-desk-page';
import { CashSessionPage } from './cash/cash-session-page';
import { CashSessionsPage } from './cash/cash-sessions-page';
import { ShortagesPage } from './cash/shortages-page';
import { TerminalsPage } from './cash/terminals-page';
import { CounterPage } from './counter/counter-page';
import { CustomerNoteFormPage } from './notes/customer-note-form-page';
import { CustomerNotePage } from './notes/customer-note-page';
import { CustomerNotesPage } from './notes/customer-notes-page';
import { SaleDebitNoteFormPage } from './notes/sale-debit-note-form-page';
import { SaleNoteFormPage } from './notes/sale-note-form-page';
import { SaleNotePage } from './notes/sale-note-page';
import { SaleNotesPage } from './notes/sale-notes-page';
import { PriceChangesPage } from './price-changes/price-changes-page';
import { QuoteFormPage } from './quotes/quote-form-page';
import { QuotePage } from './quotes/quote-page';
import { QuotesPage } from './quotes/quotes-page';
import { ReceiptFormPage } from './receipts/receipt-form-page';
import { ReceiptPage } from './receipts/receipt-page';
import { ReceiptsPage } from './receipts/receipts-page';
import { RefundFormPage } from './refunds/refund-form-page';
import { RefundPage } from './refunds/refund-page';
import { RefundsPage } from './refunds/refunds-page';
import { PayrollDeductionsPage } from './store-credit/payroll-deductions-page';
import { ReceivablesPage } from './receivables/receivables-page';
import { CustomerStatementPage } from './receivables/statement-page';
import { AssetSalePage } from './sales/asset-sale-page';
import { SaleFormPage } from './sales/sale-form-page';
import { SalePage } from './sales/sale-page';
import { SalesPage } from './sales/sales-page';

const canRead = [requirePermission('sale.read')];
const canReadReceipts = [requirePermission('receipt.read')];
/** UC-SAL-025: a customer's statement reads its sales and its receipts. */
const canReadStatement = [requirePermission('sale.read'), requirePermission('receipt.read')];
/** UC-POS-001, UC-POS-002: every session with `cash.read`, one's own with `cash.operate` (the API decides which). */
const canReadSessions = [requireAnyPermission('cash.read', 'cash.operate')];

// The fixed paths (`nueva`, `activos-fijos`, `cotizaciones`, `cotizaciones/nueva`, `cuentas-por-cobrar`, `estado-de-cuenta`, `cobros`, `cobros/nuevo`,
// `reembolsos`, `reembolsos/nuevo`, `caja`, `caja/sesiones`, `caja/terminales`, `caja/faltantes`, `punto-de-venta`, `cambios-de-precio`, `facturacion-masiva`, `descuentos-por-planilla`, `notas-de-cargo-y-abono`, `notas-de-cargo-y-abono/nueva`, `notas-de-credito-y-debito`, `notas-de-credito-y-debito/nueva`, `notas-de-credito-y-debito/nueva-debito`) before `:id`, `cotizaciones/:id`, `cobros/:id`, `reembolsos/:id`, `caja/:id`, `notas-de-cargo-y-abono/:id` and `notas-de-credito-y-debito/:id`, so none
// is read as an id.
// The sales book (UC-SAL-005) is a book: it lives with the others in the reporting area (`/reportes/libro-de-ventas`).
export const SALES_ROUTES: Routes = [
  { path: '', component: SalesPage, canActivate: canRead },
  { path: 'nueva', component: SaleFormPage, canActivate: [requirePermission('sale.create')] },
  // UC-SAL-003 A14 (slice 19c): the back-office invoice of fixed assets; it lists the authorised assets, so it needs `fixed_asset.read`.
  {
    path: 'activos-fijos',
    component: AssetSalePage,
    canActivate: [requirePermission('sale.create'), requirePermission('fixed_asset.read')]
  },
  { path: 'cotizaciones', component: QuotesPage, canActivate: canRead },
  { path: 'cotizaciones/nueva', component: QuoteFormPage, canActivate: [requirePermission('sale.create')] },
  { path: 'cotizaciones/:id/editar', component: QuoteFormPage, canActivate: [requirePermission('sale.create')] },
  { path: 'cotizaciones/:id', component: QuotePage, canActivate: canRead },
  { path: 'cuentas-por-cobrar', component: ReceivablesPage, canActivate: canRead },
  { path: 'estado-de-cuenta', component: CustomerStatementPage, canActivate: canReadStatement },
  { path: 'cobros', component: ReceiptsPage, canActivate: canReadReceipts },
  { path: 'cobros/nuevo', component: ReceiptFormPage, canActivate: [requirePermission('receipt.create')] },
  { path: 'cobros/:id', component: ReceiptPage, canActivate: canReadReceipts },
  // T-REF 5b (UC-SAL-060..067): the refunds to customers, with "Por reembolsar" in `?vista=`, the preparation and a refund's page.
  { path: 'reembolsos', component: RefundsPage, canActivate: [requirePermission('customer_refund.read')] },
  {
    path: 'reembolsos/nuevo',
    component: RefundFormPage,
    canActivate: [requirePermission('customer_refund.read'), requirePermission('customer_refund.prepare')]
  },
  { path: 'reembolsos/:id', component: RefundPage, canActivate: [requirePermission('customer_refund.read')] },
  { path: 'caja', component: CashDeskPage, canActivate: [requirePermission('cash.operate')] },
  { path: 'caja/sesiones', component: CashSessionsPage, canActivate: canReadSessions },
  // Slice 15b (D8, UC-POS-012..014): the cash terminals, for the administrator.
  { path: 'caja/terminales', component: TerminalsPage, canActivate: [requirePermission('cash.configure')] },
  // Slice 15b stage 5 (D5, UC-POS-017..020): what the cashiers owe for the shortages put on them, and their repayments.
  { path: 'caja/faltantes', component: ShortagesPage, canActivate: canReadSessions },
  { path: 'caja/:id', component: CashSessionPage, canActivate: canReadSessions },
  { path: 'cambios-de-precio', component: PriceChangesPage, canActivate: [requirePermission('price_override.read')] },
  // Slice 21a (UC-BIL-002, -005, -006, -012, -013): "Facturación masiva" with its tabs (`?vista=`) and a pre-invoice's page.
  { path: 'facturacion-masiva', component: BatchBillingPage, canActivate: [requirePermission('billing.read')] },
  { path: 'facturacion-masiva/:id', component: BillPage, canActivate: [requirePermission('billing.read')] },
  // V270 build, slice A1 (UC-SAL-049, UC-CLI-026..033): "Descuentos por planilla" with its tabs (`?vista=`); slice A2 adds the others.
  { path: 'descuentos-por-planilla', component: PayrollDeductionsPage, canActivate: [requirePermission('store_credit.read')] },
  // Slice 15c (UC-SAL-027..033): the customers' debit and credit notes; the receivables' reading permission lists them.
  { path: 'notas-de-cargo-y-abono', component: CustomerNotesPage, canActivate: canReadReceipts },
  { path: 'notas-de-cargo-y-abono/nueva', component: CustomerNoteFormPage, canActivate: [requirePermission('customer_note.create')] },
  { path: 'notas-de-cargo-y-abono/:id', component: CustomerNotePage, canActivate: canReadReceipts },
  // Slice 15d (UC-SAL-034..041): the sale notes (credit now; the debit note's form is not built).
  { path: 'notas-de-credito-y-debito', component: SaleNotesPage, canActivate: canRead },
  { path: 'notas-de-credito-y-debito/nueva', component: SaleNoteFormPage, canActivate: [requirePermission('sale_note.create')] },
  {
    path: 'notas-de-credito-y-debito/nueva-debito',
    component: SaleDebitNoteFormPage,
    canActivate: [requirePermission('sale_note.create')]
  },
  { path: 'notas-de-credito-y-debito/:id', component: SaleNotePage, canActivate: canRead },
  // UC-SAL-003 A11: leaving with lines in the ticket asks first.
  {
    path: 'punto-de-venta',
    component: CounterPage,
    canActivate: [requirePermission('sale.create'), requirePermission('cash.operate')],
    canDeactivate: [leaveGuard]
  },
  { path: ':id', component: SalePage, canActivate: canRead }
];
