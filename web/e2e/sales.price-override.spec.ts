import { type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, openSession } from './support/cash';
import { branchId, productByCode } from './support/inventory';
import { confirmDialog, pick } from './support/purchase-orders';
import { menuIds, openMenuEntry } from './support/menu';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  customerByName,
  issueSale,
  saleOf,
  supervisorSigns,
  voidSales
} from './support/sales';
import { USERS, password, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { headers } from './support/api';

/**
 * Slice 12d: prices at sale (BR-SAL-023, BR-SAL-024, UC-SAL-013). The seeds give AB-010 (Carne adobada por libra, base Q39.50) its
 * own price at 0101, Q38.00, and make Lucía Morales Ejemplo an associate (segment SOCIO; db/seeds/README.md). The supervisor is the store
 * supervisor (`supervisor@`, SUPERVISOR_TIENDA, `price_override.approve` since slice 15b, D8); the password is the demo's, read from the environment.
 * Every sale is voided in `finally` by the finance manager, which gives the stock back; the proofs it used stay used (append-only).
 */

const BRANCH_PRICED = 'AB-010';
const ASSOCIATE = 'Lucía Morales Ejemplo';

/** Adds a product to the counter's ticket by its code, as a barcode reader would. */
async function addProduct(page: Page, code: string): Promise<void> {
  const search = page.getByTestId('counter-product').getByRole('combobox');
  await search.fill(code);
  await page
    .getByRole('option', { name: new RegExp(code) })
    .first()
    .click();
  await expect(search).toHaveValue('');
}

/**
 * The store supervisor authorises, for [page]'s user through the API, 1 unit of [code] at [unitPrice] to [customerId] at 0101;
 * the proof's id.
 */
async function coSignLine(page: Page, customerId: string, code: string, unitPrice: number): Promise<string> {
  const answer = await page.request.post('/api/v1/auth/co-signatures', {
    data: {
      purpose: 'PRICE_OVERRIDE',
      subject: {
        branchId: await branchId(page, SALE_BRANCH),
        customerId,
        productId: (await productByCode(page, code)).id,
        quantity: 1_000,
        unitPrice
      },
      reason: 'Precio de la prueba e2e de cambios',
      email: USERS.supervisor,
      password: password()
    },
    headers: await headers(page)
  });
  if (answer.status() !== 201) throw new Error(`co-signing a price answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { id: string }).id;
}

test.describe('UC-SAL-003 Issue a sale invoice (slice 12d)', () => {
  test('TC-SAL-003-40 a price off the list with the supervisor on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      await page.goto('/ventas/nueva');
      await expect(page.getByRole('heading', { name: 'Nueva factura', level: 1 })).toBeVisible();
      await pick(page, page, 'Cliente', CREDIT_CUSTOMER);
      await pick(page, page, 'Sucursal', SALE_BRANCH);
      await pick(page, page, 'Centro de costo', COST_CENTER.name);
      await pick(page, page, 'Línea de negocio', BUSINESS_LINE.name);
      const row = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await pick(page, row, 'Producto', BRANCH_PRICED);
      // BR-INV-024: the branch's own price, not the base price.
      await expect(row.getByTestId('line-price').locator('input')).toHaveValue('38.00');
      await expect(row.getByTestId('line-off-list')).toHaveCount(0);
      await row.getByTestId('line-price').locator('input').fill('36.00');
      await row.getByTestId('line-price').locator('input').blur();
      await expect(row.getByTestId('line-off-list')).toContainText('Q 38.00');

      const answer = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('issue-sale').getByRole('button').click();
      await expect(page.getByTestId('cosign-summary')).toContainText('Q 36.00');
      await supervisorSigns(page, 'Igualamos el precio de la competencia');
      await confirmDialog(page, 'Emitir factura');
      const created = await answer;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as Awaited<ReturnType<typeof saleOf>>;
      id = sale.id;
      await expect(page).toHaveURL(new RegExp(`/ventas/${sale.id}$`));
      await expect(page.getByTestId('list-price')).toContainText('38.00');
      await expect(page.getByTestId('price-authorization')).toContainText('Igualamos el precio de la competencia');
    } finally {
      await voidSales(finance, [id]);
    }
  });

  test('TC-SAL-003-41 the counter: the segment discount and a price with the supervisor', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await pick(page, page, 'Cliente', ASSOCIATE);
      await addProduct(page, BRANCH_PRICED);
      const line = page.getByTestId('ticket-lines').locator('tbody tr').first();
      await expect(line.getByTestId('ticket-price')).toContainText('38.00');
      // BR-SAL-024: 5 % of Q38.00, Q1.90, at the till.
      await expect(page.getByTestId('counter-associate')).toHaveText('− Q 1.90');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 36.10');

      // "Cambiar precio": the supervisor types the new price with their credentials.
      await line.getByTestId('ticket-change-price').getByRole('button').click();
      await supervisorSigns(page, 'Producto con empaque dañado', '35.00');
      await expect(line.getByTestId('ticket-price')).toContainText('35.00');
      await expect(line.getByTestId('ticket-authorized')).toBeVisible();

      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Tarjeta' }).click();
      await page.getByTestId('counter-reference').getByRole('textbox').fill('VOU-15B');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const created = await issued;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as Awaited<ReturnType<typeof saleOf>> & { discountKind: string };
      ids.push(sale.id);
      expect(sale.discountKind).toBe('SEGMENT');
      // 5 % of Q35.00.
      expect(sale.discount).toBe(175);
    } finally {
      await voidSales(finance, ids);
      await closeOpenSessions(page);
    }
  });
});

test.describe('UC-SAL-003 Issue a sale invoice (T-AR)', () => {
  test('TC-SAL-003-55 the counter: an associate buys on credit', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      // The consumer final, the default customer, is offered no credit.
      await addProduct(page, BRANCH_PRICED);
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await expect(page.getByRole('option', { name: 'Efectivo' })).toBeVisible();
      await expect(page.getByRole('option', { name: 'Crédito' })).toHaveCount(0);
      await page.keyboard.press('Escape');
      await expect(page.getByRole('listbox')).toHaveCount(0);

      // An associate with credit (seed 110): "Crédito", a credit sale counted in the cashier's session (T-PRICE stage 5), with the
      // SOCIO's discount: 5 % of Q38.00, Q1.90.
      await pick(page, page.getByTestId('counter-customer'), 'Cliente', ASSOCIATE);
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Crédito' }).click();
      await expect(page.getByTestId('counter-credit-note')).toBeVisible();
      await expect(page.getByTestId('counter-credit-note')).toHaveText(
        'Crédito del asociado, por descuento por planilla: los abarrotes se descuentan completos el mes siguiente; los souvenirs, ' +
          'en cuotas mensuales desde el mes siguiente, según la matriz vigente. Si la venta lleva otros productos, queda fuera del ' +
          'descuento y se cobra con recibo. No suma al efectivo ni a las tarjetas de su caja.'
      );
      await expect(page.getByTestId('counter-associate')).toHaveText('− Q 1.90');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 36.10');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const created = await issued;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as { id: string; condition: string; cashSession: unknown; discount: number; balance: number };
      ids.push(sale.id);
      expect(sale.condition).toBe('CREDITO');
      expect(sale.cashSession ?? null).not.toBeNull();
      expect(sale.discount).toBe(190);
      expect(sale.balance).toBe(3_610);
    } finally {
      await voidSales(finance, ids);
      await closeOpenSessions(page);
    }
  });
});

test.describe('UC-SAL-013 List the price changes at sale', () => {
  test('TC-SAL-013-02 "Cambios de precio" on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      // The seller has no `price_override.read`: no entry in the menu.
      expect(await menuIds(page)).not.toContain('price-changes');
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const proof = await coSignLine(page, customer.id, BRANCH_PRICED, 3_700);
      const sale = await issueSale(page, {
        customerId: customer.id,
        condition: 'CREDITO',
        lines: [{ code: BRANCH_PRICED, units: 1, unitPrice: 3_700, priceCosignatureId: proof }]
      });
      id = sale.id;

      await finance.goto('/');
      await openMenuEntry(finance, 'price-changes');
      await expect(finance.getByRole('heading', { name: 'Cambios de precio', level: 1 })).toBeVisible();
      const row = finance.getByTestId('price-changes').locator(`tr[data-sale="${sale.number}"]`);
      await expect(row.getByTestId('change-list')).toHaveText('Q 38.00');
      await expect(row.getByTestId('change-sold')).toHaveText('Q 37.00');
      // The store supervisor co-signs since slice 15b (D8).
      await expect(row.getByTestId('change-cosigner')).toContainText('Supervisora de Tienda');
      await expect(row.getByTestId('change-reason')).toHaveText('Precio de la prueba e2e de cambios');
      await expect(row.getByTestId('change-seller')).not.toHaveText('—');
    } finally {
      await voidSales(finance, [id]);
    }
  });
});
