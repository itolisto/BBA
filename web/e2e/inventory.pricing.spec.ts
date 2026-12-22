import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { branchId, createProduct, freshCode } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { SALE_PRODUCT, finalConsumerId, issueSale, voidSales } from './support/sales';
import { personPage } from './support/suppliers';

// "Fijación de precios" (slice 12d, UC-INV-023..028) in the second company, as its administrator (ADMIN holds `sale_price.update`
// and `stock_cost.read`). Products are never deleted (BR-INV-010) and the price history is append-only (BR-INV-025): each spec
// prices a product of its own, made with a fresh code, and puts back in `finally` what it changed that others read (a branch's
// price, the tiers, the company's segment rates). The history rows a spec writes stay: nothing may remove them.

const BRANCH = '0101';

interface SettingsJson {
  socioBp: number;
  empleadoBp: number;
  institucionalBp: number;
  version: number;
}

/** The store-segment price of a list price at a rate, as the API computes it: round half up (BR-INV-026, 4-L a). */
const storePrice = (cents: number, bp: number): number => Math.floor((cents * (10000 - bp) + 5000) / 10000);

/** Integer cents as the screen writes them (es-GT, no currency): 1150 → "11.50". */
const money = (cents: number): string => `${Math.floor(cents / 100).toLocaleString('en-US')}.${String(cents % 100).padStart(2, '0')}`;

async function settings(page: Page): Promise<SettingsJson> {
  return (await (await page.request.get('/api/v1/price-settings')).json()) as SettingsJson;
}

/** Sets one segment's rate through the API with the settings' current version as `If-Match` (the change goes to the history). */
async function setRate(page: Page, segment: 'SOCIO' | 'EMPLEADO' | 'INSTITUCIONAL', bp: number): Promise<void> {
  const current = await settings(page);
  const now = segment === 'SOCIO' ? current.socioBp : segment === 'EMPLEADO' ? current.empleadoBp : current.institucionalBp;
  if (now === bp) return;
  const answer = await page.request.patch('/api/v1/price-settings', {
    data: { segment, rateBp: bp, reason: 'e2e: tasa de prueba' },
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`restoring the ${segment} rate answered ${answer.status()}: ${await answer.text()}`);
}

/** The branch-price version of a product at a branch, from the price list (0 when the branch has none). */
async function branchPriceVersion(page: Page, branch: string, code: string): Promise<number> {
  const answer = await page.request.get(`/api/v1/sale-prices?branchId=${branch}&q=${encodeURIComponent(code)}&size=200`);
  const items = ((await answer.json()) as { items: { product: { code: string }; branchPriceVersion: number }[] }).items;
  return items.find((item) => item.product.code === code)?.branchPriceVersion ?? 0;
}

/** Sets (or, with null, removes) a product's price at a branch through the API with the row's version as `If-Match`. */
async function putBranchPrice(page: Page, productId: string, branch: string, code: string, unitPrice: number | null): Promise<void> {
  const version = await branchPriceVersion(page, branch, code);
  if (unitPrice === null && version === 0) return;
  const answer = await page.request.put(`/api/v1/products/${productId}/branch-prices/${branch}`, {
    data: { unitPrice, reason: 'e2e: precio de prueba', confirmBelowCost: true },
    headers: await headers(page, { 'If-Match': `"${version}"` })
  });
  if (!answer.ok()) throw new Error(`the branch price answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-INV-023 to UC-INV-028 Price setting', () => {
  test('TC-INV-023-05 the price list on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    // A priced good and one never priced: a product created without tiers starts at 0, "Sin precio" (UC-INV-004 as revised).
    const base = freshCode();
    await createProduct(page, { code: `${base}A`, name: `Con precio ${base}`, priceTiers: [{ fromQuantity: 0, unitPrice: 1120 }] });
    await createProduct(page, { code: `${base}B`, name: `Sin precio ${base}` });
    const current = await settings(page);
    const rate = Math.max(current.socioBp, current.empleadoBp);

    await openMenuEntry(page, 'price-lists');
    await expect(page.getByRole('heading', { name: 'Fijación de precios', level: 1 })).toBeVisible();
    await expect(page.getByTestId('price-branch')).toContainText(BRANCH);
    await page.getByLabel('Buscar por código, nombre o código de barras').fill(base);

    const priced = page.getByTestId('price-list').locator(`tr[data-code="${base}A"]`);
    await expect(priced.getByTestId('list-price')).toHaveText(money(1120));
    await expect(priced.getByTestId('price-source')).toContainText('Escala por volumen');
    await expect(priced.getByTestId('store-price')).toHaveText(money(storePrice(1120, rate)));
    const unpriced = page.getByTestId('price-list').locator(`tr[data-code="${base}B"]`);
    await expect(unpriced.getByTestId('list-price')).toHaveText('Sin precio');
    await expect(unpriced.getByTestId('store-price')).toHaveText('—');

    // The margins tab (for `stock_cost.read`): no stock at the branch, so no cost and no margin (UC-INV-023 A2).
    await page.getByTestId('tab-margins').click();
    await expect(page).toHaveURL(/vista=margenes/);
    const margins = page.getByTestId('price-margins').locator(`tr[data-code="${base}A"]`);
    await expect(margins.getByTestId('list-price')).toHaveText(money(1120));
    await expect(margins.getByTestId('average-cost')).toHaveText('—');
    await expect(margins.getByTestId('public-margin')).toHaveText('—');
    await expect(page.getByTestId('price-margins').locator('thead')).toContainText('Margen público');
  });

  test('TC-INV-024-05 set a price on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = freshCode();
    const product = await createProduct(page, {
      code,
      name: `Precio sucursal ${code}`,
      priceTiers: [{ fromQuantity: 0, unitPrice: 1000 }]
    });
    const branch = await branchId(page, BRANCH);
    try {
      await page.goto(`/inventario/precios?sucursal=${branch}&q=${code}`);
      const row = page.getByTestId('price-list').locator(`tr[data-code="${code}"]`);
      await expect(row.getByTestId('price-source')).toContainText('Escala por volumen');
      // The row's actions are one menu (INVENTORY-11): the item opens in an overlay, outside the row.
      await row.getByTestId('row-menu').click();
      await page.getByTestId('set-branch-price').click();

      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Nuevo precio (con IVA)').fill('11.50');
      await dialog.getByLabel('Motivo del cambio').fill('Precio de la zona e2e');
      await dialog.getByTestId('save-branch-price').click();

      await expect(page.getByText('Precio actualizado.')).toBeVisible();
      await expect(row.getByTestId('list-price')).toHaveText('11.50');
      await expect(row.getByTestId('price-source')).toContainText('Precio de la sucursal');
    } finally {
      // The branch returns to the list (the product's base price).
      await putBranchPrice(page, product.id, branch, code, null);
    }
  });

  test('TC-INV-025-05 change the tiers on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = freshCode();
    await createProduct(page, { code, name: `Por volumen ${code}`, priceTiers: [{ fromQuantity: 0, unitPrice: 1000 }] });
    await page.goto(`/inventario/precios?q=${code}`);
    await page.getByTestId('price-list').locator(`tr[data-code="${code}"]`).getByTestId('row-menu').click();
    await page.getByTestId('set-price-tiers').click();

    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.locator('[data-tier="0"]')).toBeVisible();
    await dialog.getByTestId('add-tier').click();
    await dialog.locator('[data-tier="1"]').getByLabel('Desde').fill('12');
    await dialog.locator('[data-tier="1"]').getByLabel('Precio unitario').fill('9.00');
    await dialog.getByLabel('Motivo del cambio').fill('Lista de volumen e2e');
    await dialog.getByTestId('save-tiers').click();
    await expect(page.getByText('Se guardaron los precios por volumen.')).toBeVisible();
    await expect(page.getByTestId('price-list').locator(`tr[data-code="${code}"]`)).toContainText('Con precios por volumen');

    // The product's page shows the tiers (UC-INV-002). The product is this spec's own: its tiers are left as set.
    await page.goto(`/inventario/articulos?q=${code}`);
    await page.getByTestId('product-link').click();
    const tiers = page.getByTestId('price-tiers').locator('tbody tr');
    await expect(tiers).toHaveCount(2);
    await expect(tiers.nth(0)).toContainText('Desde 0');
    await expect(tiers.nth(0)).toContainText('10.00');
    await expect(tiers.nth(1)).toContainText('12 o más');
    await expect(tiers.nth(1)).toContainText('9.00');
  });

  test('TC-INV-026-03 the history on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = freshCode();
    const product = await createProduct(page, { code, name: `Historial ${code}`, priceTiers: [{ fromQuantity: 0, unitPrice: 1000 }] });
    const branch = await branchId(page, BRANCH);
    try {
      await putBranchPrice(page, product.id, branch, code, 1150);

      // From the product's page to its history ("Historial de cambios", filtered by the product).
      await page.goto(`/inventario/articulos/${product.id}`);
      await page.getByTestId('price-history-link').click();
      await expect(page).toHaveURL(/vista=historial/);
      const history = page.getByTestId('price-history');
      for (const column of ['Anterior', 'Nuevo', 'Usuario', 'Motivo']) await expect(history.locator('thead')).toContainText(column);

      const row = history.locator(`tr[data-product="${code}"][data-branch="${BRANCH}"]`);
      // Before it, the branch had no price of its own: the list applied there.
      await expect(row.getByTestId('history-before')).toHaveText('Sin precio propio');
      await expect(row.getByTestId('history-after')).toContainText('11.50');
      await expect(row.getByTestId('history-reason')).toHaveText('e2e: precio de prueba');
      await expect(row.getByTestId('history-user')).not.toHaveText('—');
      // The creation's row: the base price, with no reason of its own.
      await expect(history.locator(`tr[data-product="${code}"][data-branch="BASE"]`).getByTestId('history-after')).toContainText('10.00');
    } finally {
      await putBranchPrice(page, product.id, branch, code, null);
    }
  });

  test('TC-INV-028-04 change a segment rate on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const original = (await settings(page)).socioBp;
    const code = freshCode();
    await createProduct(page, { code, name: `Tasa de tienda ${code}`, priceTiers: [{ fromQuantity: 0, unitPrice: 1000 }] });
    const typed = original === 750 ? '8' : '7.5';
    const bp = original === 750 ? 800 : 750;
    try {
      // The till reads this rate (UC-SAL-003 A12): it goes back to what it was in finally.
      await page.goto(`/inventario/precios?q=${code}`);
      await page.getByTestId('open-price-settings').click();
      await expect(page).toHaveURL(/inventario\/descuentos/);
      await expect(page.getByRole('heading', { name: 'Descuentos por segmento', level: 1 })).toBeVisible();
      await page.locator('tr[data-segment="SOCIO"]').getByTestId('change-segment-rate').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Tasa del segmento (%)').fill(typed);
      await dialog.getByLabel('Motivo del cambio').fill('Acuerdo de la gerencia');
      await dialog.getByTestId('save-settings').click();

      await expect(page.getByText('Se guardó la configuración de precios.')).toBeVisible();
      await expect(page.locator('tr[data-segment="SOCIO"]').getByTestId('segment-rate-value')).toContainText(
        original === 750 ? '8' : '7.5'
      );
      await expect(page.getByTestId('segment-history')).toContainText('Acuerdo de la gerencia');
      // The list shows the store-segment price at the higher of the SOCIO's and the EMPLEADO's rates.
      const higher = Math.max(bp, (await settings(page)).empleadoBp);
      await page.goto(`/inventario/precios?q=${code}`);
      await expect(page.getByTestId('price-list').locator(`tr[data-code="${code}"]`).getByTestId('store-price')).toHaveText(
        money(storePrice(1000, higher))
      );
    } finally {
      await setRate(page, 'SOCIO', original);
    }
  });
});

test.describe('UC-REP-020, UC-REP-021 The workbench reports', () => {
  test('TC-REP-021-04 the workbench reports on screen', async ({ page, browser }) => {
    // A sale of the first company's snack (AB/SNK) this month, voided in `finally`; the reports read live sales, so it shows
    // until then. The administrator holds `report.read` and `stock_cost.read`.
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const sale = await issueSale(page, {
        customerId: await finalConsumerId(page),
        condition: 'CONTADO',
        lines: [{ code: SALE_PRODUCT, units: 1 }]
      });
      id = sale.id;
      const admin = await personPage(browser, USERS.admin);
      await admin.goto('/inventario/precios?vista=familias');
      const family = admin.getByTestId('family-margins').locator('tbody tr[data-family$="SNK"]');
      await expect(family).toHaveCount(1);
      await expect(family.getByTestId('family-net')).not.toHaveText('—');
      // UC-REP-020/021 (user, 2026-12-09): a late sale or void can differ from the books, and the page says so.
      await expect(admin.getByTestId('date-note')).toContainText('fecha de su documento');
      await expect(admin.getByTestId('csv')).toBeVisible();
      await admin.goto('/inventario/precios?vista=abc');
      // By family (the default); the credit notes are netted since slice 15d stage 6 (BR-REP-026).
      await expect(admin.getByTestId('abc-no-notes')).toHaveCount(0);
      await expect(admin.getByTestId('abc-table').locator('tbody tr').first()).toBeVisible();
      await expect(admin.getByTestId('abc-total-net')).not.toHaveText('—');
      await admin.goto('/inventario/precios?vista=cedula');
      await expect(admin).toHaveURL(/vista=cedula/);
    } finally {
      await voidSales(finance, [id]);
    }
  });
});
