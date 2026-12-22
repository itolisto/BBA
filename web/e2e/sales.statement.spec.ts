import { type Page, expect, test } from '@playwright/test';
import { type ReceiptJson, recordReceipt, voidReceipts } from './support/receipts';
import { CREDIT_CUSTOMER, SALE_SERVICE, type SaleJson, customerByName, issueSale, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 15a (UC-SAL-025) in the first demo company. The seller (ventas@) issues a fresh credit sale of the delivery service SV-001
// to the seeded credit customer through the API; the treasurer (tesoreria@: sale.read and receipt.read, so the statement's two
// permissions, and receipt.create) collects part of it and reads the statement; the finance manager (finanzas@) voids the receipt,
// then the sale, in `finally` (UC-SAL-004 E6). Earlier specs leave voided sales on that customer, so the figures are compared with
// the API's own answer, never with fixed amounts.

interface StatementJson {
  from: string;
  to: string;
  openingBalance: number;
  closingBalance: number;
  totals: { charges: number; credits: number };
  movements: { kind: string; number: string; charge: number; credit: number; balance: number }[];
  openDocuments: { number: string; balance: number; daysPastDue: number }[];
}

/** The statement as the API answers it to [page]'s user, with its default range (A1). */
async function statementOf(page: Page, customerId: string): Promise<StatementJson> {
  const answer = await page.request.get(`/api/v1/customers/${customerId}/account-statement`);
  expect(answer.ok()).toBe(true);
  return (await answer.json()) as StatementJson;
}

test.describe("UC-SAL-025 See a customer's statement of account", () => {
  test('TC-SAL-025-07 the statement on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 4 }] });
      expect(sale.felStatus).toBe('CERTIFICADO');
      const treasury = await personPage(browser, USERS.treasury);
      const collected = 4_000;
      receipt = await recordReceipt(treasury, { customerId: customer.id, applications: [{ saleId: sale.id, amount: collected }] });
      const expected = await statementOf(treasury, customer.id);

      // "Estado de cuenta" on the customer's row of the aging opens the statement with the customer chosen.
      await treasury.goto('/ventas/cuentas-por-cobrar');
      const row = treasury.getByTestId('receivables').locator(`tbody tr[data-customer="${customer.code}"]`);
      await row.getByTestId('row-menu').click();
      await treasury.getByTestId('statement-link').click();
      await expect(treasury).toHaveURL(new RegExp(`/ventas/estado-de-cuenta\\?cliente=${customer.id}`));
      await expect(treasury.getByRole('heading', { name: 'Estado de cuenta del cliente', level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('statement-party')).toContainText(CREDIT_CUSTOMER);

      // The tiles: opening + charges - credits = closing, as the API answers them.
      await expect(treasury.getByTestId('tile-opening')).toContainText(money(expected.openingBalance));
      await expect(treasury.getByTestId('tile-charges')).toContainText(money(expected.totals.charges));
      await expect(treasury.getByTestId('tile-credits')).toContainText(money(expected.totals.credits));
      await expect(treasury.getByTestId('tile-closing')).toContainText(money(expected.closingBalance));

      // The sale is a charge of its total, the receipt a credit of what it collected, each with its running balance.
      const movements = treasury.getByTestId('statement-movements');
      const saleRow = movements.locator(`tbody tr[data-number="${sale.number}"][data-kind="SALE"]`);
      await expect(saleRow.getByRole('cell').nth(1)).toHaveText('Factura');
      await expect(saleRow.getByTestId('charge')).toHaveText(money(sale.total));
      const receiptRow = movements.locator(`tbody tr[data-number="${receipt.number}"][data-kind="RECEIPT"]`);
      await expect(receiptRow.getByTestId('credit')).toHaveText(money(collected));
      const receiptMovement = expected.movements.find((movement) => movement.number === receipt!.number && movement.kind === 'RECEIPT')!;
      await expect(receiptRow.getByTestId('balance')).toHaveText(money(receiptMovement.balance));
      await expect(movements.getByTestId('closing-row')).toContainText(money(expected.closingBalance));

      // The sale is still open for what was not collected, not yet due.
      const open = treasury.getByTestId('statement-open').locator(`tbody tr[data-number="${sale.number}"]`);
      await expect(open.getByTestId('open-balance')).toHaveText(money(sale.total - collected));
      await expect(open.getByTestId('days-past-due')).toHaveText('0');

      // The document's number opens its page.
      await receiptRow.getByTestId('document-link').click();
      await expect(treasury).toHaveURL(new RegExp(`/ventas/cobros/${receipt.id}`));
      await treasury.goBack();

      // "Descargar CSV" (A2): the same statement as a file, named by the range the API answered.
      const download = treasury.waitForEvent('download');
      await treasury.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`estado-de-cuenta-cliente-${expected.from}-${expected.to}.csv`);
      await treasury.context().close();
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
});
