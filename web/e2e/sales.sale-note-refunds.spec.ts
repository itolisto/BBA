import { expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { CREDIT_CUSTOMER, SALE_SERVICE, customerByName, issueSale, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 15d stage 4 (UC-SAL-036 A1, A2): the refund forms of a credit note on a cash sale. Written with the stage and not run in the
// lane's gate (the lane's brief: no e2e); the first run at the wave's end settles the seller's permissions it assumes (the seller
// issues a cash sale, so holds `cash.operate`; the form offers a bank refund only to a holder of `bank.read`).

const SALE_NOTES = '/api/v1/sale-notes';

test.describe('UC-SAL-036 A1, A2 Refund forms of a note on a cash sale', () => {
  test('TC-SAL-036-18 on screen: a cash sale offers a note, refunded in cash or by the bank', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let saleId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const sale = await issueSale(page, { customerId: customer.id, condition: 'CONTADO', lines: [{ code: SALE_SERVICE, units: 1 }] });
      saleId = sale.id;
      // A cash sale offers "Crear nota de crédito"; the form chooses the refund instead of showing the balance's.
      await page.goto(`/ventas/${sale.id}`);
      await page.getByTestId('create-credit-note').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/notas-de-credito-y-debito/nueva\\?venta=${sale.id}`));
      await expect(page.getByTestId('note-refund-form')).toBeVisible();
      await expect(page.getByTestId('note-refund')).toHaveCount(0);

      // Without the supervisor the note is refused: a cash refund at the till needs its co-signature (CASH_NEEDS_COSIGN).
      const refused = await page.request.post(`${SALE_NOTES}/credit`, {
        data: {
          saleId: sale.id,
          reasonKind: 'DESCUENTO',
          reason: 'Descuento posterior pactado en la prueba e2e',
          noteDate: today(),
          refundForm: 'EFECTIVO',
          lines: [{ saleLineNo: 1, amount: 100 }]
        },
        headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(refused.status()).toBe(422);
    } finally {
      await voidSales(finance, [saleId]);
      await finance.context().close();
    }
  });
});
