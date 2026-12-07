import { type Page, expect, test } from '@playwright/test';
import { SUPPLIER, supplierId } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { recordExpenseInvoice, voidAll } from './support/supplier-invoices';
import { actOnPayment, finishPayments, preparePayment } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 15a (UC-PAY-030) in the first demo company. The accountant (contador@) records an expense invoice from the seeded supplier
// "Distribuidora La Económica" through the API; the treasurer (tesoreria@: supplier_invoice.read and payment.read, the statement's
// two permissions) prepares a partial payment, which the administrator approves (a payment shows only once posted, BR-PAY-040),
// and reads the statement. In `finally` the finance manager voids the payment and then the invoice (support/supplier-payments.ts,
// `finishPayments`; `voidAll`). Earlier specs leave voided invoices on that supplier, so the figures are compared with the API's
// own answer, never with fixed amounts.

interface StatementJson {
  from: string;
  to: string;
  openingBalance: number;
  closingBalance: number;
  totals: { charges: number; credits: number };
  movements: { kind: string; number: string; charge: number; credit: number; balance: number }[];
  openDocuments: { number: string; dte: string; balance: number; daysPastDue: number }[];
}

/** Cents as the screens write them (`1,120.00`). */
const money = (value: number): string =>
  `${value < 0 ? '-' : ''}${Math.floor(Math.abs(value) / 100).toLocaleString('en-US')}.${String(Math.abs(value) % 100).padStart(2, '0')}`;

/** The statement as the API answers it to [page]'s user, with its default range (A1). */
async function statementOf(page: Page, id: string): Promise<StatementJson> {
  const answer = await page.request.get(`/api/v1/suppliers/${id}/account-statement`);
  expect(answer.ok()).toBe(true);
  return (await answer.json()) as StatementJson;
}

test.describe("UC-PAY-030 See a supplier's statement of account", () => {
  test('TC-PAY-030-03 the statement on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const treasury = await personPage(browser, USERS.treasury);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const invoices: string[] = [];
    let paymentId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoices.push(invoice.id);
      const paid = 50_000;
      const payment = await preparePayment(treasury, [{ invoiceId: invoice.id, amount: paid }]);
      paymentId = payment.id;
      await actOnPayment(admin, payment.id, 'approve');
      const supplier = await supplierId(treasury);
      const expected = await statementOf(treasury, supplier);

      // "Estado de cuenta" on the supplier's row of the aging opens the statement with the supplier chosen.
      await treasury.goto('/compras/cuentas-por-pagar');
      const row = treasury.getByTestId('payables').locator('tbody tr').filter({ hasText: SUPPLIER });
      await row.getByTestId('statement-link').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/estado-de-cuenta\\?proveedor=${supplier}`));
      await expect(treasury.getByRole('heading', { name: 'Estado de cuenta del proveedor', level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('statement-party')).toContainText(SUPPLIER);

      // The tiles: opening + charges - credits = closing, as the API answers them.
      await expect(treasury.getByTestId('tile-opening')).toContainText(money(expected.openingBalance));
      await expect(treasury.getByTestId('tile-charges')).toContainText(money(expected.totals.charges));
      await expect(treasury.getByTestId('tile-credits')).toContainText(money(expected.totals.credits));
      await expect(treasury.getByTestId('tile-closing')).toContainText(money(expected.closingBalance));

      // The invoice is a charge of its total, the posted payment a credit of what it paid.
      const movements = treasury.getByTestId('statement-movements');
      const invoiceRow = movements.locator(`tbody tr[data-number="${invoice.number}"][data-kind="INVOICE"]`);
      await expect(invoiceRow.getByRole('cell').nth(1)).toHaveText('Factura');
      await expect(invoiceRow.getByTestId('charge')).toHaveText(money(invoice.total));
      const paymentRow = movements.locator(`tbody tr[data-number="${payment.number}"][data-kind="PAYMENT"]`);
      await expect(paymentRow.getByRole('cell').nth(1)).toHaveText('Pago');
      await expect(paymentRow.getByTestId('credit')).toHaveText(money(paid));
      await expect(movements.getByTestId('closing-row')).toContainText(money(expected.closingBalance));

      // The invoice is still open for what was not paid, with its DTE as the API names it.
      const openInvoice = expected.openDocuments.find((document) => document.number === invoice.number)!;
      const open = treasury.getByTestId('statement-open').locator(`tbody tr[data-number="${invoice.number}"]`);
      await expect(open.getByTestId('open-dte')).toHaveText(openInvoice.dte);
      await expect(open.getByTestId('open-balance')).toHaveText(money(invoice.total - paid));

      // "Descargar CSV" (A2): the same statement as a file, named by the range the API answered.
      const download = treasury.waitForEvent('download');
      await treasury.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`estado-de-cuenta-proveedor-${expected.from}-${expected.to}.csv`);
    } finally {
      await finishPayments(finance, [paymentId]);
      await voidAll(finance, invoices);
      await admin.context().close();
      await treasury.context().close();
    }
  });
});
