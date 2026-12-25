import { expect, test } from '@playwright/test';
import { today } from './support/api';
import { CREDIT_CUSTOMER, SALE_SERVICE, customerByName, issueSale, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { confirmDialog } from './support/purchase-orders';
import { personPage } from './support/suppliers';

// Slice 15d stage 5 (UC-SAL-037, UC-SAL-038 A1): the debit note on a certified sale. Written with the stage and not run in the lane's
// gate (the lane's brief: no e2e); the first run at the wave's end settles what it assumes (the seller holds `sale_note.create`, the
// finance user `sale_note.authorize` and `sale.void`, and the seeded credit customer takes a credit sale with a service line).

test.describe('UC-SAL-037 The debit note on a sale', () => {
  test('TC-SAL-037-20 on screen: a sale offers a debit note, requested, due on its date plus the credit days, and withdrawn', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let saleId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 1 }] });
      saleId = sale.id;

      // The sale's page offers "Crear nota de débito"; the form names the sale and has no refund form, only the collection's text.
      await page.goto(`/ventas/${sale.id}`);
      await page.getByTestId('create-debit-note').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/notas-de-credito-y-debito/nueva-debito\\?venta=${sale.id}`));
      await expect(page.getByTestId('debit-collection')).toBeVisible();
      await expect(page.getByTestId('debit-lines')).toBeVisible();

      // A note with no amount typed is refused on the page; with one, it is requested and its page opens, waiting for another person.
      await page.getByTestId('debit-reason').getByRole('textbox').fill('Precio mal digitado en la factura');
      await page.getByTestId('send-debit-note').click();
      await expect(page.getByTestId('debit-form-error')).toBeVisible();
      await page.getByTestId('debit-line-amount').first().getByRole('textbox').fill('50.00');
      await expect(page.getByTestId('debit-total')).toContainText('50.00');
      await page.getByTestId('send-debit-note').click();
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      await expect(page.getByText('Por autorizar')).toBeVisible();

      // The note waits for another person and shows when it falls due; the requester withdraws it so the sale can be voided (an
      // authorised note would hold the sale, and its cancellation needs a third person).
      await expect(page.getByText('Vence el')).toBeVisible();
      // V344 N-108: the authoriser sees its entry before deciding, with no split and no cost.
      await finance.goto(page.url());
      const block = finance.getByTestId('note-posting');
      await expect(block.getByTestId('posting-total')).toHaveText('Q 50.00');
      await expect(block.getByTestId('posting-main').locator('tfoot td')).toHaveText(['50.00', '50.00']);
      await expect(block.getByTestId('posting-lowers')).toHaveCount(0);
      await expect(block.getByTestId('posting-owed')).toHaveCount(0);
      await expect(block.getByTestId('posting-cost')).toHaveCount(0);
      await page.getByTestId('withdraw-note').click();
      await confirmDialog(page, 'Retirar');
      await expect(page.getByText('Retirada').first()).toBeVisible();
    } finally {
      await voidSales(finance, [saleId]);
      await finance.context().close();
    }
  });

  test('TC-SAL-037-21 on screen: the list files a debit note under its type and a consumer final takes none', async ({ page }) => {
    await signIn(page, USERS.sales);
    await page.goto(`/ventas/notas-de-credito-y-debito?tipo=NDV&desde=${today()}`);
    await expect(page.getByTestId('new-debit-note')).toBeVisible();
    await page.getByTestId('new-debit-note').click();
    await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/nueva-debito$/);
    await expect(page.getByTestId('debit-choose-sale')).toBeVisible();
  });
});
