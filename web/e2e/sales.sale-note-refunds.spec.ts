import { expect, test } from '@playwright/test';
import { closeOpenSessions, counterSale, openSession } from './support/cash';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { headers, today } from './support/api';
import { CREDIT_CUSTOMER, SALE_SERVICE, type SaleJson, customerByName, issueSale, saleOf, voidSales } from './support/sales';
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

// T-TILL stage 3: the way from the counter to the form (as the seeded cashier), and the consumer final's sale, which takes no note.
const CONSUMER_PAGE_CUSTOMER = 'Panadería La Espiga';
const NO_NOTE = 'Consumidor Final: no admite notas de crédito ni de débito';
/** An ISO date as the screens write it. */
const shown = (iso: string): string => iso.split('-').reverse().join('/');

test.describe('UC-SAL-036 A credit note from the counter', () => {
  test("TC-SAL-036-50 from the counter to the form, with a customer's cash sale", async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const sale = await issueSale(page, {
        customerId: (await customerByName(page, CONSUMER_PAGE_CUSTOMER)).id,
        condition: 'CONTADO',
        lines: [{ code: 'AB-002', units: 2 }]
      });
      ids.push(sale.id);

      await openMenuEntry(page, 'counter');
      const search = page.getByTestId('counter-product').getByRole('combobox');
      await search.fill('AB-002');
      await page
        .getByRole('option', { name: /AB-002/ })
        .first()
        .click();
      await expect(page.getByTestId('ticket-lines').locator('tbody tr')).toHaveCount(1);
      // With an open ticket the link asks first (UC-SAL-003 A11 step 6).
      await page.getByTestId('counter-notes-link').click();
      await confirmDialog(page, 'Descartar y salir');
      await expect(page.getByRole('heading', { name: 'Nueva nota de crédito', level: 1 })).toBeVisible();

      // The consumer final is not offered as a customer.
      const customer = page.getByTestId('note-customer').getByRole('combobox');
      await customer.fill('Consumidor');
      await expect(page.getByRole('option', { name: /Consumidor Final/ })).toHaveCount(0);
      await customer.fill('');
      await page.keyboard.press('Escape');

      await pick(page, page.getByTestId('note-customer'), 'Cliente', CONSUMER_PAGE_CUSTOMER);
      const found = page.getByTestId('note-sale').locator(`tr[data-number="${sale.number}"]`);
      await expect(found).toContainText('10.00');
      await expect(found).toContainText('Contado');
      await found.getByTestId('pick-sale').click();
      // The cash sale's refund: the cashier holds no `bank.read`, so the till's cash is the one form offered.
      await expect(page.getByTestId('note-refund')).toHaveCount(0);
      await expect(page.getByTestId('note-refund-form')).toContainText('En efectivo');
      await expect(page.getByTestId('note-cash-refund')).toBeVisible();
      await page.getByTestId('note-refund-form').getByRole('combobox').click();
      await expect(page.getByRole('option')).toHaveText(['En efectivo']);
      await page.keyboard.press('Escape');

      await page.getByRole('link', { name: 'Volver a Punto de venta' }).click();
      await expect(page.getByRole('heading', { name: 'Punto de venta', level: 1 })).toBeVisible();
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-SAL-036-51 the form opened on a sale to the consumer final shows why and no form', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const sale = await counterSale(page, 1);
      ids.push(sale.id);

      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await expect(page.getByTestId('note-final-consumer')).toContainText(
        `${NO_NOTE}; solo se puede anular, hasta el ${shown(((await saleOf(page, sale.id)) as SaleJson & { voidableUntil: string }).voidableUntil)}.`
      );
      await expect(page.getByTestId('note-reason-kind')).toHaveCount(0);
      await expect(page.getByTestId('send-note')).toHaveCount(0);
      await page.getByRole('link', { name: 'Volver a la factura' }).click();
      await expect(page.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});
