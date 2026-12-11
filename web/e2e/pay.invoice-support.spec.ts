import { type Page, expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { SUPPLIER, confirmDialog, pick } from './support/purchase-orders';
import { USERS } from './support/session';
import { EXPENSE_ACCOUNT, freshDte, voidAll } from './support/supplier-invoices';
import { PAYING_BANK, finishPayments, paymentOf } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 14b stage 2 (BR-PAY-041): a non-FEL document recorded and paid on "Registrar factura y pagar" by the first company's treasurer
// (tesoreria@, TESORERIA: supplier_invoice.post since this slice, payment.prepare), from the seeded supplier "Distribuidora La
// Económica", with a PDF support; its support then reviewed by the accountant (contador@). In `finally` the finance manager
// (finanzas@) rejects the payment and voids the invoice (nothing is ever deleted; the support stays frozen with the voided invoice).

/** A one-page PDF's first bytes: the store reads `%PDF-` back (ADR-0019 as amended). */
const PDF = Buffer.concat([Buffer.from('%PDF-1.7\n', 'ascii'), Buffer.alloc(200, 32)]);

/** "Registrar factura y pagar" with a non-FEL document [dte] and a cheque [cheque], up to the record's confirmation. */
async function recordNonFel(page: Page, dte: string, cheque: string): Promise<void> {
  await page.goto('/compras/pagos');
  await page.getByTestId('invoice-and-pay').click();
  await expect(page).toHaveURL(/\/compras\/pagos\/registrar-y-pagar$/);
  // The supplier's received DTEs are read (UC-INT-008, dte_import.read) and answered: the picker shows them or none, never an error.
  const dtes = page.waitForResponse((answer) => answer.url().includes('/api/v1/received-dtes?'));
  await pick(page, page.getByTestId('pay-supplier'), 'Proveedor', SUPPLIER);
  expect((await dtes).status()).toBe(200);
  await expect(page.locator('bba-error-state')).toHaveCount(0);
  // The bank's option reads its name and number.
  await page.getByTestId('pay-bank').locator('mat-form-field').click();
  await page.getByRole('option').filter({ hasText: PAYING_BANK }).first().click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
  await choose(page, page.getByTestId('pay-method'), 'Cheque');
  await page.getByTestId('pay-reference').getByRole('textbox').fill(cheque);

  // A FEL is picked from SAT's DTEs; only a non-FEL document is typed, with its support.
  await page.getByTestId('use-nofel').click();
  await expect(page.getByTestId('dte-type')).toContainText('Documento no FEL');
  await expect(page.getByTestId('dte-authorization')).toHaveCount(0);
  await page.getByTestId('dte-series').getByRole('textbox').fill('REC');
  await page.getByTestId('dte-number').getByRole('textbox').fill(dte);
  await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
  // The order picker is not offered here (an order's invoice is recorded in Compras); Compras' own form shows it (TC-PAY-003-02).
  await expect(page.getByTestId('invoice-order')).toHaveCount(0);
  const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
  await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
  await line.getByTestId('line-description').getByRole('textbox').fill('Reparación de cerradura');
  await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
  await line.getByTestId('line-price').getByRole('textbox').fill('350.00');
  // No IVA credit on a non-FEL document: the base is the whole amount.
  await expect(line.getByTestId('line-vat')).toHaveText('0.00');

  // Without its support the record is not sent (UC-PAY-003 E22).
  await page.getByTestId('post-invoice').click();
  await expect(page.getByTestId('support-error')).toContainText('Adjunte el soporte');
  await page
    .getByTestId('support-file')
    .locator('input[type=file]')
    .setInputFiles({ name: 'recibo.pdf', mimeType: 'application/pdf', buffer: PDF });
  await expect(page.getByTestId('support-name')).toHaveText('recibo.pdf');

  await page.getByTestId('post-invoice').click();
  await confirmDialog(page, 'Contabilizar');
}

/** [recordNonFel] up to the prepared payment; answers the invoice's and the payment's ids. */
async function recordAndPay(page: Page, dte: string, cheque: string): Promise<{ invoice: string; payment: string }> {
  await recordNonFel(page, dte, cheque);
  await expect(page).toHaveURL(/\/compras\/pagos\/[0-9a-f-]{36}$/);
  const payment = page.url().split('/').pop()!;
  const answer = await paymentOf(page, payment);
  const invoice = (answer as unknown as { lines: { invoice: { id: string } }[] }).lines[0].invoice.id;
  return { invoice, payment };
}

test.describe('Registrar factura y pagar (slice 14b stage 2)', () => {
  test('TC-PAY-003-58 a non-FEL document recorded and paid on one screen', async ({ browser }) => {
    const treasurer = await personPage(browser, USERS.treasury);
    const finance = await personPage(browser, USERS.finance);
    let ids: { invoice: string; payment: string } | null = null;
    let refusedInvoice: string | null = null;
    const cheque = String(Date.now()).slice(-9);
    try {
      ids = await recordAndPay(treasurer, freshDte(), cheque);
      const payment = await paymentOf(treasurer, ids.payment);
      expect(payment.status).toBe('PENDIENTE_APROBACION');
      expect(payment.total).toBe(35_000);
      await treasurer.goto(`/compras/facturas/${ids.invoice}`);
      await expect(treasurer.getByTestId('invoice-support')).toBeVisible();
      await expect(treasurer.getByTestId('support-pending')).toBeVisible();
      // The recorder cannot review its own invoice's support (UC-PAY-037 E5).
      await expect(treasurer.getByTestId('review-support').locator('button')).toBeDisabled();
      await expect(treasurer.getByTestId('review-barred')).toBeVisible();

      // The same cheque number again: the invoice is recorded, its payment refused (BR-TRE-018), and the page says so.
      await recordNonFel(treasurer, freshDte(), cheque);
      await expect(treasurer.getByTestId('payment-refused')).toBeVisible();
      const link = treasurer.getByTestId('recorded-invoice');
      refusedInvoice = (await link.getAttribute('href'))!.split('/').pop()!;
      await expect(treasurer.getByTestId('retry-payment')).toBeVisible();
      await link.click();
      await expect(treasurer).toHaveURL(new RegExp(`/compras/facturas/${refusedInvoice}$`));
      await expect(treasurer.getByTestId('invoice-support')).toBeVisible();
    } finally {
      await finishPayments(finance, [ids?.payment ?? null]);
      await voidAll(finance, [ids?.invoice ?? null, refusedInvoice]);
      await treasurer.close();
      await finance.close();
    }
  });

  test('TC-PAY-037-04 TC-PAY-002-05 the support opened and reviewed by another person', async ({ browser }) => {
    const treasurer = await personPage(browser, USERS.treasury);
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let ids: { invoice: string; payment: string } | null = null;
    try {
      const dte = freshDte();
      ids = await recordAndPay(treasurer, dte, String(Date.now()).slice(-9));
      await accountant.goto('/compras/facturas?soporte=por-revisar');
      await expect(accountant.getByTestId('invoices').locator('tbody tr').filter({ hasText: dte })).toHaveCount(1);
      await accountant.goto(`/compras/facturas/${ids.invoice}`);
      await expect(accountant.getByTestId('support-link')).toHaveAttribute('href', /response-content-disposition=attachment/);
      await accountant.getByTestId('review-support').click();
      await confirmDialog(accountant, 'Marcar revisado');
      await expect(accountant.getByTestId('support-reviewed')).toContainText('Revisado por');
      await accountant.goto('/compras/facturas?soporte=por-revisar');
      // The list answered (its table, or the empty state when nothing else waits) before its rows are counted.
      await expect(accountant.locator('[data-testid="invoices"], bba-empty-state').first()).toBeVisible();
      await expect(accountant.getByTestId('invoices').locator('tbody tr').filter({ hasText: dte })).toHaveCount(0);
    } finally {
      await finishPayments(finance, [ids?.payment ?? null]);
      await voidAll(finance, [ids?.invoice ?? null]);
      await treasurer.close();
      await accountant.close();
      await finance.close();
    }
  });
});
