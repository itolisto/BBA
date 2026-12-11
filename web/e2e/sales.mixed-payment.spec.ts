import { type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, openSession, sessionOf } from './support/cash';
import { saleOf, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

/**
 * Slice 15b stage 3 (BR-POS-012, UC-SAL-003 A15): "Mixto" at the counter, part in Caja and part by card, as the seeded cashier of the
 * first demo company. The session is closed balanced afterwards and the sale voided by the finance manager.
 */

/** Adds a product to the ticket by its code, as a barcode reader would: the code, then its option. */
async function addProduct(page: Page, code: string): Promise<void> {
  const search = page.getByTestId('counter-product').getByRole('combobox');
  await search.fill(code);
  await page
    .getByRole('option', { name: new RegExp(code) })
    .first()
    .click();
  await expect(search).toHaveValue('');
}

test.describe('UC-SAL-003 A15 Mixed payment', () => {
  test('TC-SAL-003-75 a mixed sale at the counter', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      // Twice Q5.00: Q10.00.
      await addProduct(page, 'AB-002');
      await addProduct(page, 'AB-002');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 10.00');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Mixto' }).click();
      await expect(page.getByTestId('counter-tendered')).toHaveCount(0);

      // No cash typed: refused on the page, nothing sent.
      await page.getByTestId('counter-reference').getByRole('textbox').fill('VOU-75');
      await page.getByTestId('counter-issue').getByRole('button').click();
      await expect(
        page.getByText('Escriba un monto en efectivo mayor que cero y menor que el total; la tarjeta cubre el resto.')
      ).toBeVisible();

      // Q6.00 in cash: the card covers Q4.00.
      await page.getByTestId('counter-mixed-cash').locator('input').fill('6.00');
      await expect(page.getByTestId('counter-mixed-card')).toHaveText('Q 4.00');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const created = await issued;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as { id: string; number: string };
      ids.push(sale.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${sale.number}`);
      await expect(page.getByTestId('counter-expected')).toHaveText('Q 6.00');

      const read = (await saleOf(page, sale.id)) as unknown as {
        receivedIn: { kind: string; cashAmount: number; cardAmount: number };
        paymentReference: string;
      };
      expect(read.receivedIn).toMatchObject({ kind: 'MIXED', cashAmount: 600, cardAmount: 400 });
      expect(read.paymentReference).toBe('VOU-75');
      const counted = await sessionOf(page, session.id);
      expect(counted.cashSales).toBe(600);
      expect(counted.cardSales).toBe(400);

      // The sale's page shows both parts.
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByText('Parte en efectivo')).toBeVisible();
      await expect(page.getByText('Q 4.00').first()).toBeVisible();
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});
