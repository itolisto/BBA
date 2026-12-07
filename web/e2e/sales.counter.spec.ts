import { type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, openSession, sessionOf } from './support/cash';
import { money, saleOf, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

/**
 * The counter "Punto de venta" (UC-SAL-003 A11 over UC-POS-003) as the seeded cashier of the first demo company (`cajero@`). Each
 * test starts and ends by closing whatever session the cashier left open, balanced; the sales it issues are voided afterwards by the
 * finance manager, which gives the stock back (a sale is never deleted).
 */

const expectedCash = (page: Page) => page.getByTestId('counter-expected');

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

test.describe('UC-POS-003 Open a cash session', () => {
  test('TC-POS-003-01 open on screen', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      await openMenuEntry(page, 'counter');
      await expect(page.getByRole('heading', { name: 'Punto de venta', level: 1 })).toBeVisible();
      await page.getByTestId('counter-open-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Apertura de caja' })).toBeVisible();
      await dialog.getByRole('combobox', { name: 'Sucursal' }).click();
      await page.getByRole('option', { name: /^0101/ }).click();
      await dialog.getByTestId('open-float').locator('input').fill('500.00');
      await dialog.getByTestId('confirm-open').getByRole('button').click();

      await expect(
        page.getByText(/Caja CAJ-\d{4}-\d{6} abierta con un fondo de Q 500\.00\. Ya puede registrar ventas y cobros\./)
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('counter-session')).toContainText('0101');
      await expect(page.getByTestId('counter-session-link')).toHaveText(/^CAJ-\d{4}-\d{6}$/);
      await expect(expectedCash(page)).toHaveText('Q 500.00');
    } finally {
      // Closed with the count of Q500.00: no difference.
      await closeOpenSessions(page);
    }
  });

  test('TC-POS-003-10 a counter sale on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await expect(expectedCash(page)).toHaveText('Q 0.00');

      // The product twice: one line, quantity 2 (Q5.00 each).
      await addProduct(page, 'AB-002');
      await addProduct(page, 'AB-002');
      const lines = page.getByTestId('ticket-lines').locator('tbody tr');
      await expect(lines).toHaveCount(1);
      await expect(lines.first().getByTestId('ticket-quantity')).toHaveText('2');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 10.00');

      await page.getByTestId('counter-pay').getByRole('button').click();
      // "Transferencia" is not offered to the cashier (no bank.read, UC-SAL-003 E17).
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await expect(page.getByRole('option', { name: 'Transferencia' })).toHaveCount(0);
      await page.getByRole('option', { name: 'Efectivo' }).click();
      await page.getByTestId('counter-tendered').locator('input').fill('100.00');
      await expect(page.getByTestId('counter-change')).toHaveText('Q 90.00');
      const first = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const cash = (await (await first).json()) as { id: string; number: string };
      ids.push(cash.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${cash.number}: certificada. Vuelto: Q 90.00.`);
      await expect(page.getByTestId('ticket-empty')).toBeVisible();
      await expect(expectedCash(page)).toHaveText('Q 10.00');

      // A second ticket paid by card: counted apart, the expected cash does not move.
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Tarjeta' }).click();
      await expect(page.getByTestId('counter-tendered')).toHaveCount(0);
      const second = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const card = (await (await second).json()) as { id: string; number: string };
      ids.push(card.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${card.number}: certificada.`);
      await expect(expectedCash(page)).toHaveText('Q 10.00');

      const counted = await sessionOf(page, session.id);
      expect(counted.cashSales).toBe(1_000);
      expect(counted.cardSales).toBe(500);
      expect((await saleOf(page, cash.id)) as unknown as { cashTendered: number }).toMatchObject({ cashTendered: 10_000 });
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-POS-003-11 the counter refuses without a session and below the total', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      // No open session: "Abrir caja" and no ticket.
      await page.goto('/ventas/punto-de-venta');
      await expect(page.getByTestId('counter-no-session')).toBeVisible();
      await expect(page.getByTestId('counter-open-session')).toBeVisible();
      await expect(page.getByTestId('counter-product')).toHaveCount(0);

      // With one: a cash received below the total keeps "Emitir factura" disabled, with the message.
      await openSession(page);
      await page.reload();
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByTestId('counter-tendered').locator('input').fill('4.99');
      await expect(page.getByTestId('counter-short')).toHaveText('Ingrese el efectivo recibido; no puede ser menor que el total (Q 5.00).');
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeDisabled();
      await page.getByTestId('counter-tendered').locator('input').fill(money(500));
      await expect(page.getByTestId('counter-short')).toHaveCount(0);
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeEnabled();
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-POS-003-15 enter at the counter', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      const search = page.getByTestId('counter-product').getByRole('combobox');
      const lines = page.getByTestId('ticket-lines').locator('tbody tr');

      // A barcode reader types the exact code and Enter: that product, though other codes contain the text (P1 of the parity check).
      await search.fill('ab-002');
      await search.press('Enter');
      await expect(lines).toHaveCount(1);
      await expect(lines.first()).toHaveAttribute('data-product', 'AB-002');
      await expect(search).toHaveValue('');

      // A text several products match and no code equals: nothing is added and the list stays for the choice.
      await search.fill('AB-00');
      await search.press('Enter');
      await expect(page.getByTestId('counter-error')).toHaveText('Hay varios productos. Seleccione el correcto en la lista.');
      await expect(lines).toHaveCount(1);
      await expect(page.getByRole('option').first()).toBeVisible();
    } finally {
      await closeOpenSessions(page);
    }
  });
});
