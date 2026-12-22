import { expect, test } from '@playwright/test';
import { closeOpenSessions, openSession } from './support/cash';
import { branchId } from './support/inventory';
import { watchApi } from './support/lookups';
import { menuIds, openMenuEntry } from './support/menu';
import { SALE_BRANCH } from './support/sales';
import { USERS, signIn } from './support/session';
import { freeTerminal } from './support/terminals';

/**
 * The seeded cashier (`cajero@`, profile CAJERO) holds the lookup codes and neither `account.read` nor `dimension.read` since
 * 2026-12-21 (BR-AUTH-017): its menu has no "Plan de cuentas", "Dimensiones" nor the customer approvals tray, and the screens it
 * does reach fill their pickers from the lookups and never meet a 403.
 */

/**
 * The cashier's menu, derived from the seeds' CAJERO codes (`cash.operate`, `sale.create`, `sale.read`, `sale_note.create`,
 * `customer.read`, `product.read`, `stock.read`, `receipt.create`, `receipt.read`, `stock_adjustment.read`,
 * `stock_adjustment.create`, `account.lookup`, `dimension.lookup`) and the area menu files: an entry needs its `permission` (or any
 * of its `anyOf`) and all of its `alsoRequires`; the price screens need `stock_cost.read`, which the cashier lacks, and the treasury
 * tray `payment.read` since UX-22 (the treasury and accounting profiles only).
 */
const CASHIER_MENU = [
  'cash-desk',
  'catalogue',
  'counter',
  'credit-debit-notes',
  'customer-notes',
  'customers',
  'fel-queue',
  'products',
  'quotes',
  'receipts',
  'receivables',
  'sale-invoices',
  'segment-discounts',
  'stock',
  'stock-adjustments'
];

test.describe('UC-AUTH-004 The cashier of the lookups (BR-AUTH-017)', () => {
  test("TC-AUTH-004-11 the cashier's menu and the approvals queue", async ({ page }) => {
    await signIn(page, USERS.cashier);
    const ids = await menuIds(page);
    expect(ids).toEqual(CASHIER_MENU);
    // Neither the chart, the dimensions nor the customer approvals tray is offered.
    for (const absent of ['chart-of-accounts', 'dimensions', 'customer-approvals']) expect(ids).not.toContain(absent);
    // Both routes of the tray show the no-access page.
    for (const path of ['/socios/clientes/aprobaciones', '/socios/clientes/aprobaciones/lotes']) {
      await page.goto(path);
      await expect(page.getByTestId('no-access')).toBeVisible();
    }
  });

  test('TC-AUTH-004-12 the cashier meets no 403', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    await freeTerminal(page, await branchId(page, SALE_BRANCH));
    const api = watchApi(page);
    const refusals = (): string[] => [...api.forbidden];
    try {
      await openSession(page);

      // Every entry of the menu in turn: the page loads, no screen of the chart or the dimensions is asked for, no answer is a 403.
      for (const id of CASHIER_MENU) {
        await page.goto('/');
        await openMenuEntry(page, id);
        await expect(page.getByTestId('no-access')).toHaveCount(0);
        await expect(page.locator('h1').first(), id).toBeVisible();
        await page.waitForLoadState('networkidle');
        expect(refusals(), `after ${id}`).toEqual([]);
      }

      // The counter with a product in the ticket.
      await page.goto('/ventas/punto-de-venta');
      const search = page.getByTestId('counter-product').getByRole('combobox');
      await search.fill('AB-002');
      await page
        .getByRole('option', { name: /AB-002/ })
        .first()
        .click();
      await expect(page.getByTestId('ticket-lines').locator('tbody tr')).toHaveCount(1);
      await page.getByTestId('counter-pay').getByRole('button').click();
      await expect(page.getByTestId('counter-issue')).toBeVisible();
      expect(refusals(), 'the counter').toEqual([]);

      // The cash close dialog with a difference typed (a count over a float of zero: it is left unsent).
      await page.goto('/ventas/caja');
      await page.getByTestId('close-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('close-count').locator('input').fill('1.00');
      await expect(dialog.getByTestId('close-difference')).toContainText(/Faltante|Sobrante/);
      await expect(dialog.getByTestId('close-cost-center').getByRole('combobox')).toBeVisible();
      await page.waitForLoadState('networkidle');
      await page.keyboard.press('Escape');
      await expect(dialog).toHaveCount(0);
      expect(refusals(), 'the close dialog').toEqual([]);

      // "Nuevo ajuste" with the reason "Consumo interno": the consumption account picker is filled.
      await page.goto('/inventario/ajustes');
      await page.getByTestId('new-adjustment').click();
      await expect(page.getByRole('heading', { name: 'Nuevo ajuste', level: 1 })).toBeVisible();
      await page.getByTestId('adjustment-reason').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Consumo interno', exact: true }).click();
      await expect(page.getByTestId('adjustment-consumption-account')).toBeVisible();
      await page.waitForLoadState('networkidle');
      expect(refusals(), 'the adjustment form').toEqual([]);

      // The pickers came from the lookups, never from the chart's or the dimensions' own endpoints.
      expect(api.requests.some((line) => line.startsWith('GET /api/v1/account-lookup'))).toBe(true);
      expect(api.requests.some((line) => line.startsWith('GET /api/v1/dimension-lookup/'))).toBe(true);
      expect(api.screenReads()).toEqual([]);
      expect(api.forbidden).toEqual([]);
    } finally {
      await closeOpenSessions(page);
    }
  });
});
