import { type Page, expect, test } from '@playwright/test';
import { branchId } from './support/inventory';
import { confirmDialog, pick } from './support/purchase-orders';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  SALE_SERVICE,
  type SaleJson,
  ensureCashSession,
  money,
  voidSales
} from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 14f stage 4 (UC-SAL-003 A18, A19; UC-SAL-002; BR-SAL-033, BR-SAL-034): a customer's advance issued on "Nueva factura" with
// its own invoice, then a credit sale of the same customer applying it. The accountant (contador@) issues both, the advance in
// "Caja" through their open cash session at 0101 (opened through the API, as in sales.invoices.spec.ts); in `finally` the finance
// manager voids the applying sale first, then the advance (an advance a live sale applies cannot be voided, UC-SAL-004 E19), which
// gives the customer, the stock and the entries back. The e2e stack's simulated certifier certifies at once, so the advance applies.

/** Waits for the issue's answer after "Emitir factura" and its confirmation; the sale it created. */
async function issue(page: Page): Promise<SaleJson> {
  const answer = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
  await page.getByTestId('issue-sale').getByRole('button').click();
  await confirmDialog(page, 'Emitir factura');
  const created = await answer;
  expect(created.status()).toBe(201);
  return (await created.json()) as SaleJson;
}

/** The branch and the dimensions the sales account requires (support/sales.ts). */
async function branchAndDimensions(page: Page): Promise<void> {
  await pick(page, page, 'Sucursal', SALE_BRANCH);
  await pick(page, page, 'Centro de costo', COST_CENTER.name);
  await pick(page, page, 'Línea de negocio', BUSINESS_LINE.name);
}

test.describe('UC-SAL-003 Issue a sale invoice', () => {
  test('TC-SAL-003-83 an advance issued and applied on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    await ensureCashSession(page, await branchId(page, SALE_BRANCH));
    const finance = await personPage(browser, USERS.finance);
    let advance: SaleJson | null = null;
    let sale: SaleJson | null = null;
    try {
      // A18: "Anticipo" holds "Contado", hides the lines and the discount, and takes a description and an amount with IVA.
      await page.goto('/ventas/nueva');
      await expect(page.getByRole('heading', { name: 'Nueva factura', level: 1 })).toBeVisible();
      await page
        .getByTestId('sale-kind')
        .getByRole('radio', { name: /^Anticipo/ })
        .check();
      // The consumer final, the default customer, cannot give an advance.
      await expect(page.getByTestId('advance-final-consumer')).toBeVisible();
      await pick(page, page, 'Cliente', CREDIT_CUSTOMER);
      await expect(page.getByTestId('advance-final-consumer')).toHaveCount(0);
      await expect(page.getByTestId('sale-condition')).toContainText('Contado');
      await expect(page.getByTestId('form-lines')).toHaveCount(0);
      await expect(page.getByTestId('sale-discount')).toHaveCount(0);
      await expect(page.getByTestId('sale-received-in')).toContainText('Caja');
      await branchAndDimensions(page);
      await page.getByTestId('advance-description').getByRole('textbox').fill('Anticipo de evento e2e');
      await page.getByTestId('advance-amount').locator('input').fill('112.00');
      await page.getByTestId('advance-amount').locator('input').blur();
      await expect(page.getByTestId('form-total')).toHaveText('Q 112.00');
      await expect(page.getByTestId('form-base')).toHaveText('Q 100.00');
      // The base is credited to "Anticipos de clientes" (CUSTOMER_ADVANCES), the IVA to the IVA debit.
      await expect(page.getByTestId('entry-preview').locator('tr[data-preview="2"]')).toContainText('100.00');
      await expect(page.getByTestId('entry-preview').locator('tr[data-preview="3"]')).toContainText('12.00');
      advance = await issue(page);
      await expect(page).toHaveURL(new RegExp(`/ventas/${advance.id}$`));
      await expect(page.getByTestId('sale-kind')).toHaveText('Anticipo');
      await expect(page.getByTestId('advance-balance')).toHaveText('Q 112.00');
      await expect(page.getByTestId('no-advance-applications')).toBeVisible();

      // A19: a credit sale of Q250.00 of the same customer offers the advance; picking it proposes its whole balance.
      await page.goto('/ventas/nueva');
      await pick(page, page, 'Cliente', CREDIT_CUSTOMER);
      await expect(page.getByTestId('sale-condition')).toContainText('Crédito');
      await branchAndDimensions(page);
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await pick(page, line, 'Producto', SALE_SERVICE);
      await line.getByTestId('line-quantity').locator('input').fill('10');
      await expect(page.getByTestId('form-total')).toHaveText('Q 250.00');
      const offered = page.getByTestId('sale-advances').locator(`tr[data-advance="${advance.number}"]`);
      await expect(offered.getByTestId('advance-balance')).toHaveText('112.00');
      await offered.getByRole('checkbox').check();
      await expect(offered.getByTestId('advance-apply').locator('input')).toHaveValue('112.00');
      await expect(page.getByTestId('form-advance-applied')).toHaveText('− Q 112.00');
      await expect(page.getByTestId('form-total')).toHaveText('Q 138.00');
      sale = await issue(page);
      expect(sale.total).toBe(13_800);

      // The sale's page: "Anticipos aplicados" with the advance, the line's share, and the total as the balance invoiced.
      await expect(page).toHaveURL(new RegExp(`/ventas/${sale.id}$`));
      await expect(page.getByTestId('total-advance-applied')).toHaveText('− Q 112.00');
      await expect(page.getByTestId('total-total')).toHaveText('Q 138.00');
      await expect(page.getByTestId('sale-lines').locator('tr[data-line="1"]').getByTestId('line-advance-share')).toHaveText('112.00');
      const applied = page.getByTestId('sale-advance-applications').locator(`tr[data-number="${advance.number}"]`);
      await expect(applied.getByTestId('application-amount')).toHaveText('112.00');

      // The advance's page: its balance used up, and the sale that applies it.
      await page.goto(`/ventas/${advance.id}`);
      await expect(page.getByTestId('advance-balance')).toHaveText(`Q ${money(0)}`);
      await expect(page.getByTestId('sale-advance-applications').locator(`tr[data-number="${sale.number}"]`)).toHaveCount(1);
    } finally {
      // voidSales voids in reverse order: the applying sale, then the advance.
      await voidSales(finance, [advance?.id ?? null, sale?.id ?? null]);
      await finance.context().close();
    }
  });
});
