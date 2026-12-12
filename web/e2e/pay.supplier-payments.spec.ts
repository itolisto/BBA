import { type Browser, type Page, expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { SUPPLIER, confirmDialog, supplierId } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { type InvoiceJson, invoiceOf, recordExpenseInvoice, voidAll } from './support/supplier-invoices';
import {
  PAYING_BANK,
  actOnPayment,
  finishPayments,
  freshReference,
  paymentByReference,
  paymentOf,
  payingBankId,
  preparePayment
} from './support/supplier-payments';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The payments are prepared in the first demo company by its treasurer (tesoreria@) for invoices its accountant (contador@) records
// from the seeded supplier "Distribuidora La Económica" (bank details verified, paid by transfer), from the seeded bank account
// "BI Monetaria principal", and decided by its finance manager (finanzas@), who prepared none (BR-APR-002). Payments are never
// deleted: in `finally` the finance manager rejects a pending one and voids a posted one (support/supplier-payments.ts,
// `finishPayments`), which frees its invoices; then the invoices are voided newest first (UC-PAY-004 E4, E12; `voidAll`).

/** Cents as the screens write them (`1,120.00`). */
const money = (value: number): string =>
  `${value < 0 ? '-' : ''}${Math.floor(Math.abs(value) / 100).toLocaleString('en-US')}.${String(Math.abs(value) % 100).padStart(2, '0')}`;

/** The figure of a screen (`1,234.56`, `-1,234.56`) in cents. */
const cents = (text: string): number => Math.round(Number(text.replace(/[^\d.-]/g, '')) * 100);

const status = (page: Page) => page.getByTestId('payment-status');

/** Two people of the payments' approval, each signed in on a page of their own, and the accountant who records the invoices. */
async function people(page: Page, browser: Browser) {
  await signIn(page, USERS.contador);
  return { treasury: await personPage(browser, USERS.treasury), finance: await personPage(browser, USERS.finance) };
}

test.describe('UC-PAY-006 List supplier payments', () => {
  test('TC-PAY-006-01 list on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const reference = freshReference();
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: 50_000 }], reference);
      paymentId = payment.id;

      // The finance manager approves payments, so the list opens on "Por aprobar" with the payment.
      await openMenuEntry(finance, 'supplier-payments');
      await expect(finance.getByRole('heading', { name: 'Pagos a proveedores', level: 1 })).toBeVisible();
      await expect(finance.getByTestId('status-chips').getByRole('button', { name: 'Por aprobar' })).toHaveAttribute(
        'aria-pressed',
        'true'
      );
      const table = finance.getByTestId('payments');
      await expect(table.locator(`tbody tr[data-number="${payment.number}"]`)).toHaveCount(1);

      await finance.getByTestId('payment-search').getByRole('searchbox').fill(reference);
      await expect(finance).toHaveURL(new RegExp(`q=${reference}`));
      const rows = table.locator('tbody tr');
      await expect(rows).toHaveCount(1);
      const row = rows.first();
      await expect(row).toHaveAttribute('data-number', payment.number);
      await expect(row).toContainText(SUPPLIER);
      await expect(row.getByTestId('payment-total')).toHaveText('500.00');
      await expect(row.getByTestId('payment-status')).toHaveText('Pendiente de aprobación');

      await row.getByTestId('payment-link').click();
      await expect(finance).toHaveURL(new RegExp(`/compras/pagos/${payment.id}$`));
      await expect(finance.getByRole('heading', { name: payment.number, level: 1 })).toBeVisible();

      // The auditor reads the payments (payment.read) but may not prepare one, and lands on every status.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/compras/pagos?q=${reference}`);
      await expect(auditor.getByRole('heading', { name: 'Pagos a proveedores', level: 1 })).toBeVisible();
      await expect(auditor.getByTestId('payments').locator(`tbody tr[data-number="${payment.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-payment')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
    }
  });
});

test.describe('UC-PAY-007 See a supplier payment', () => {
  test('TC-PAY-007-01 payment page on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const first = await recordExpenseInvoice(page);
      invoices.push(first.id);
      const second = await recordExpenseInvoice(page, 224_000);
      invoices.push(second.id);
      const payment = await preparePayment(treasury, [
        { invoiceId: first.id, amount: 112_000 },
        { invoiceId: second.id, amount: 100_000 }
      ]);
      paymentId = payment.id;

      await treasury.goto(`/compras/pagos/${payment.id}`);
      await expect(treasury.getByRole('heading', { name: payment.number, level: 1 })).toBeVisible();
      await expect(status(treasury)).toHaveText('Pendiente de aprobación');
      const data = treasury.getByTestId('payment-data');
      await expect(data).toContainText(SUPPLIER);
      await expect(data).toContainText(PAYING_BANK);
      await expect(data).toContainText('111020101');
      await expect(data).toContainText('Pago electrónico');
      await expect(data).toContainText(payment.reference!);
      await expect(treasury.getByTestId('payment-total')).toHaveText('Q 2,120.00');

      const lines = treasury.getByTestId('payment-lines');
      const one = lines.locator(`tr[data-invoice="${first.number}"]`);
      const two = lines.locator(`tr[data-invoice="${second.number}"]`);
      // Pending payments hold their amounts but lower no balance (BR-PAY-013).
      await expect(one.getByTestId('line-balance')).toHaveText('1,120.00');
      await expect(one.getByTestId('line-amount')).toHaveText('1,120.00');
      await expect(two.getByTestId('line-balance')).toHaveText('2,240.00');
      await expect(two.getByTestId('line-amount')).toHaveText('1,000.00');

      await expect(treasury.getByTestId('payee')).toContainText(SUPPLIER);
      await expect(treasury.getByTestId('payee-verified')).toHaveText('Datos bancarios verificados');
      await expect(treasury.getByTestId('timeline')).toContainText('Tesorería Demo');
      await expect(treasury.getByTestId('trail')).toContainText('Preparado por Tesorería Demo');
      await expect(treasury.getByTestId('no-entry')).toBeVisible();
      // The treasurer prepares payments but does not approve them.
      await expect(treasury.getByTestId('approve')).toHaveCount(0);
      await expect(treasury.getByTestId('reject')).toHaveCount(0);

      await finance.goto(`/compras/pagos/${payment.id}`);
      await expect(finance.getByTestId('approve').getByRole('button')).toBeEnabled();
      await expect(finance.getByTestId('reject').getByRole('button')).toBeEnabled();
      await expect(finance.getByTestId('payee-verified')).toHaveText('Datos bancarios verificados');
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
    }
  });
});

test.describe('UC-PAY-008 Prepare a supplier payment', () => {
  test("TC-PAY-008-01 prepare from the supplier's page on screen", async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    const reference = freshReference();
    let invoice: InvoiceJson | null = null;
    try {
      invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const supplier = await supplierId(treasury);

      // UC-SUP-002 A4: the supplier's section "Pagos" and "Registrar pago".
      await treasury.goto(`/socios/proveedores/${supplier}`);
      await expect(treasury.getByTestId('payments-section')).toBeVisible();
      await treasury.getByTestId('record-payment').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/pagos/nuevo\\?proveedor=${supplier}`));
      await expect(treasury.getByTestId('payment-supplier').getByRole('combobox')).toHaveValue(new RegExp(SUPPLIER.slice(0, 20)));
      await expect(treasury.getByTestId('supplier-bank-verified')).toHaveText('Datos bancarios verificados');

      const row = treasury.getByTestId('payment-invoices').locator(`tr[data-invoice="${invoice.number}"]`);
      await expect(row.getByTestId('line-available')).toHaveText('1,120.00');
      await row.getByTestId('pay-balance').click();
      await expect(treasury.getByTestId('form-total')).toHaveText('Q 1,120.00');
      await choose(treasury, treasury.getByTestId('payment-bank'), (await bankOption(treasury)) ?? PAYING_BANK);
      await treasury.getByTestId('payment-reference').getByRole('textbox').fill(reference);
      await treasury.getByTestId('send-payment').click();
      await confirmDialog(treasury, 'Enviar a aprobación');

      await expect(treasury.getByText(/Se envió a aprobación el pago PAG-\d{4}-\d{6}\./)).toBeVisible();
      await expect(treasury).toHaveURL(/\/compras\/pagos\/[0-9a-f-]{36}$/);
      await expect(status(treasury)).toHaveText('Pendiente de aprobación');
      const line = treasury.getByTestId('payment-lines').locator(`tr[data-invoice="${invoice.number}"]`);
      await expect(line.getByTestId('line-amount')).toHaveText('1,120.00');
      const number = (await treasury.getByRole('heading', { level: 1 }).textContent())!.trim();

      // Back on the supplier's page, its section "Pagos" lists the payment.
      await treasury.goto(`/socios/proveedores/${supplier}`);
      await expect(treasury.getByTestId('supplier-payments').locator(`tr[data-number="${number}"]`)).toHaveCount(1);

      // The invoice's page shows what the pending payment holds and the payment in "Pagos".
      await treasury.goto(`/compras/facturas/${invoice.id}`);
      await expect(treasury.getByTestId('invoice-pending')).toHaveText('Q 1,120.00');
      await expect(treasury.getByTestId('invoice-balance')).toHaveText('Q 1,120.00');
      await expect(treasury.getByTestId('invoice-payments').locator(`tr[data-number="${number}"]`)).toHaveCount(1);
    } finally {
      const prepared = await paymentByReference(finance, reference);
      await finishPayments(finance, [prepared?.id ?? null]);
      await voidAll(finance, invoices);
    }
  });

  test('TC-PAY-008-16 "Pagar" from "Cuentas por pagar" on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const supplier = await supplierId(treasury);

      await treasury.goto('/compras/cuentas-por-pagar');
      const row = treasury.getByTestId('payables').locator('tbody tr').filter({ hasText: SUPPLIER });
      await row.getByTestId('pay-supplier').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/pagos/nuevo\\?proveedor=${supplier}`));
      await expect(treasury.getByTestId('payment-supplier').getByRole('combobox')).toHaveValue(new RegExp(SUPPLIER.slice(0, 20)));
      await expect(treasury.getByTestId('payment-invoices').locator(`tr[data-invoice="${invoice.number}"]`)).toHaveCount(1);

      // The auditor reads the payables (payment.read) but does not prepare payments.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto('/compras/cuentas-por-pagar');
      await expect(auditor.getByTestId('payables')).toBeVisible();
      await expect(auditor.getByTestId('pay-supplier')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      await voidAll(finance, invoices);
    }
  });
});

/** The paying bank account's option as the select writes it ("BI Monetaria principal · Banco Industrial 000-123456-7"). */
async function bankOption(page: Page): Promise<string | null> {
  const answer = await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`);
  if (!answer.ok()) return null;
  const bank = (await answer.json()) as { name: string; bankName: string; accountNumber: string };
  return `${bank.name} · ${bank.bankName} ${bank.accountNumber}`;
}

test.describe('UC-PAY-009 Approve a supplier payment', () => {
  test('TC-PAY-009-01 approve on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: 50_000 }]);
      paymentId = payment.id;
      const bank = await payingBankId(finance);
      await finance.goto(`/tesoreria/cuentas-bancarias/${bank}`);
      const balance = finance.getByTestId('bank-balance').locator('.amount');
      await expect(balance).toHaveText(/\d/);
      const before = cents((await balance.textContent()) ?? '');

      await finance.goto('/compras/pagos');
      await finance.getByTestId('payments').locator(`tbody tr[data-number="${payment.number}"]`).getByTestId('payment-link').click();
      await expect(finance.getByRole('heading', { name: payment.number, level: 1 })).toBeVisible();
      await finance.getByTestId('approve').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(
        finance.getByText(new RegExp(`Se aprobó y contabilizó el pago ${payment.number} con la partida EG-\\d{4}-\\d{6}\\.`))
      ).toBeVisible();
      await expect(status(finance)).toHaveText('Contabilizado');
      await expect(finance.getByTestId('entry-link')).toHaveText(/EG-\d{4}-\d{6}/);
      await expect(finance.getByTestId('approve')).toHaveCount(0);

      // The invoice's balance is lower and the payment is under "Pagos".
      await finance.goto(`/compras/facturas/${invoice.id}`);
      await expect(finance.getByTestId('invoice-balance')).toHaveText('Q 620.00');
      const paid = finance.getByTestId('invoice-payments').locator(`tr[data-number="${payment.number}"]`);
      await expect(paid.getByTestId('payment-amount')).toHaveText('500.00');
      await expect(paid.getByTestId('payment-status')).toHaveText('Contabilizado');

      // The bank account's balance is lower by the payment (UC-TRE-002).
      await finance.goto(`/tesoreria/cuentas-bancarias/${bank}`);
      await expect(balance).toHaveText(money(before - 50_000));
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
    }
  });
});

test.describe('UC-PAY-010 Void a supplier payment', () => {
  test('TC-PAY-010-01 void on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const admin = await personPage(browser, USERS.admin);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: 112_000 }]);
      paymentId = payment.id;
      await actOnPayment(admin, payment.id, 'approve');

      // The treasurer reads the posted payment but may not void it.
      await treasury.goto(`/compras/pagos/${payment.id}`);
      await expect(status(treasury)).toHaveText('Contabilizado');
      await expect(treasury.getByTestId('void-payment')).toHaveCount(0);
      // The invoice paid in full reads "Pagada".
      await treasury.goto(`/compras/facturas/${invoice.id}`);
      await expect(treasury.getByTestId('invoice-paid')).toHaveText('Pagada');

      const reason = 'Se pagó desde la cuenta bancaria equivocada.';
      await finance.goto(`/compras/pagos/${payment.id}`);
      await finance.getByTestId('void-payment').click();
      await confirmDialog(finance, 'Anular pago', reason);
      await expect(finance.getByText('Se anuló el pago.')).toBeVisible();
      await expect(status(finance)).toHaveText('Anulado');
      const voided = await paymentOf(finance, payment.id);
      await expect(finance.getByTestId('voided-note')).toContainText(reason);
      await expect(finance.getByTestId('voided-note')).toContainText(voided.reversal!.number);

      // The invoice's balance is back to its total.
      await finance.goto(`/compras/facturas/${invoice.id}`);
      await expect(finance.getByTestId('invoice-balance')).toHaveText('Q 1,120.00');
      await expect(finance.getByTestId('invoice-paid')).toHaveCount(0);
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
      await admin.context().close();
    }
  });
});

test.describe("UC-PAY-025 Complete an electronic supplier payment's bank reference", () => {
  test('TC-PAY-025-01 complete on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      // An electronic payment prepared without its reference (UC-PAY-008 A6), approved by the finance manager. Not ACH: since slice 14b-5
      // (BR-PAY-042) an ACH payment needs a payee bank other than the paying account's, and the demo supplier banks at BI like the paying
      // account (an electronic payment needs the same bank).
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: 112_000 }], null, 'ELECTRONICO');
      paymentId = payment.id;
      expect(payment.reference).toBeNull();
      await actOnPayment(finance, payment.id, 'approve');

      // The finance manager reads it but holds no payment_reference.update.
      await finance.goto(`/compras/pagos/${payment.id}`);
      await expect(status(finance)).toHaveText('Contabilizado');
      await expect(finance.getByTestId('no-reference')).toBeVisible();
      await expect(finance.getByTestId('complete-reference')).toHaveCount(0);

      // The treasurer, who prepared it, completes the reference and the lot (BR-PAY-029: not a decision on the payment).
      const reference = freshReference().replace('TRF', 'ACH');
      await treasury.goto(`/compras/pagos/${payment.id}`);
      await expect(treasury.getByTestId('no-reference')).toBeVisible();
      await treasury.getByTestId('complete-reference').click();
      const dialog = treasury.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Completar referencia bancaria' })).toBeVisible();
      await dialog.getByTestId('bank-reference-reference').getByRole('textbox').fill(reference);
      await dialog.getByTestId('bank-reference-lot').getByRole('textbox').fill('L-118');
      await dialog.getByTestId('confirm-bank-reference').click();
      await expect(treasury.getByText(`Referencia ${reference} guardada en el pago.`)).toBeVisible();
      await expect(treasury.getByTestId('no-reference')).toHaveCount(0);
      const data = treasury.getByTestId('payment-data');
      await expect(data).toContainText(reference);
      await expect(data).toContainText('L-118');
      await expect(data).toContainText('Referencia completada');
      // The dialog then offers "Cambiar referencia".
      await expect(treasury.getByTestId('complete-reference')).toHaveText(/Cambiar referencia/);
      const stored = await paymentOf(treasury, payment.id);
      expect(stored.reference).toBe(reference);
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
    }
  });
});

test.describe('UC-PAY-011 Reject a supplier payment', () => {
  test('TC-PAY-011-01 reject on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: 112_000 }]);
      paymentId = payment.id;

      const reason = 'El cheque se emitirá desde la cuenta de proveedores.';
      await finance.goto(`/compras/pagos/${payment.id}`);
      await finance.getByTestId('reject').click();
      await confirmDialog(finance, 'Rechazar', reason);
      await expect(finance.getByText('Se rechazó el pago.')).toBeVisible();
      await expect(status(finance)).toHaveText('Rechazado');
      await expect(finance.getByTestId('rejection')).toContainText(reason);
      await expect(finance.getByTestId('payment-actions')).toHaveCount(0);

      await treasury.goto(`/compras/pagos/${payment.id}`);
      await expect(treasury.getByTestId('rejection')).toContainText(reason);

      // The invoice is open again, with nothing pending.
      const open = await invoiceOf(finance, invoice.id);
      expect(open.balance).toBe(112_000);
      await treasury.goto(`/compras/facturas/${invoice.id}`);
      await expect(treasury.getByTestId('invoice-balance')).toHaveText('Q 1,120.00');
      await expect(treasury.getByTestId('invoice-pending')).toHaveCount(0);
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
    }
  });
});
