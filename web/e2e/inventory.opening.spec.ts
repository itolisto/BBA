import { type Page, expect, test } from '@playwright/test';
import { OPENING_COUNTER, branchId, createProduct, freshCode, productByCode, recordOpening, voidOpeningIfLive } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 12f. Every load is made in the second company, at branch 0201, on goods each spec creates (fresh codes: no movement yet),
// recorded by its logistics manager and voided in `finally` by its administrator (BR-APR-007: never the recorder). Loads are never
// deleted; a voided one leaves its goods with no stock, as they were.

const BRANCH = '0201';

/** Two fresh goods of the second company, created by [page]'s user. */
async function freshGoods(page: Page): Promise<[string, string]> {
  const first = `${freshCode()}-A`;
  const second = `${freshCode()}-B`;
  await createProduct(page, { code: first, name: `Carga ${first}` });
  await createProduct(page, { code: second, name: `Carga ${second}` });
  return [first, second];
}

test.describe('UC-INV-019 List the opening loads', () => {
  test('TC-INV-019-03 the list on screen', async ({ page, browser }) => {
    const admin = await personPage(browser, USERS.admin2);
    let id: string | null = null;
    try {
      await signIn(page, USERS.logistics2);
      const [code] = await freshGoods(page);
      const load = await recordOpening(page, BRANCH, [{ code, units: 10, cents: 125_000 }]);
      id = load.id;

      await openMenuEntry(page, 'opening-loads');
      await expect(page.getByRole('heading', { name: 'Carga inicial de inventario', level: 1 })).toBeVisible();
      const row = page.locator(`[data-testid="opening-row"][data-number="${load.number}"]`);
      await expect(row).toContainText(BRANCH);
      await expect(row).toContainText(OPENING_COUNTER);
      await expect(row.getByTestId('opening-total')).toHaveText('1,250.00');
      await expect(row).toContainText('Contabilizada');

      // The status filter goes to the URL and narrows the list.
      await page.goto('/inventario/carga-inicial?estado=ANULADA');
      await expect(page.locator(`[data-testid="opening-row"][data-number="${load.number}"]`)).toHaveCount(0);
    } finally {
      if (id) await voidOpeningIfLive(admin, id);
    }
  });
});

test.describe('UC-INV-021 Record an opening load', () => {
  test('TC-INV-021-12 record a load on screen, typed and from a CSV', async ({ page, browser }) => {
    const admin = await personPage(browser, USERS.admin2);
    let id: string | null = null;
    try {
      await signIn(page, USERS.logistics2);
      const [first, second] = await freshGoods(page);
      const firstProduct = await productByCode(page, first);

      // A CSV with an unknown code: the row is marked before anything is sent, and "Registrar carga" stays disabled.
      await page.goto('/inventario/carga-inicial/nueva');
      await expect(page.getByRole('heading', { name: 'Nueva carga inicial', level: 1 })).toBeVisible();
      await page.locator('input[type=file]').setInputFiles({
        name: 'carga.csv',
        mimeType: 'text/csv',
        buffer: Buffer.from(`codigo,cantidad,valor\r\n${first},5,100.00\r\nNO-EXISTE-999,1,1.00\r\n`, 'utf-8')
      });
      const marked = page.locator('[data-testid="file-row"][data-marked="true"]');
      await expect(marked).toHaveCount(1);
      await expect(marked.getByTestId('row-issues')).toContainText('No hay un artículo con ese código.');
      await expect(page.getByTestId('opening-submit').getByRole('button')).toBeDisabled();
      await page.getByTestId('opening-clear-file').click();

      // Two lines typed.
      await pick(page, page, 'Sucursal', BRANCH);
      await pick(page, page, 'Cuenta de contrapartida', OPENING_COUNTER);
      const one = page.locator('[data-testid="opening-form-line"][data-line="1"]');
      await pick(page, one, 'Producto', firstProduct.name);
      await one.getByTestId('line-quantity').getByRole('textbox').fill('4');
      await one.getByTestId('line-value').getByRole('textbox').fill('100');
      await expect(one.getByTestId('line-unit-cost')).toHaveText('25.00');
      await page.getByTestId('add-line').click();
      const two = page.locator('[data-testid="opening-form-line"][data-line="2"]');
      await pick(page, two, 'Producto', `Carga ${second}`);
      await two.getByTestId('line-quantity').getByRole('textbox').fill('3');
      await two.getByTestId('line-value').getByRole('textbox').fill('60');
      await expect(page.getByTestId('preview-credit')).toHaveText('160.00');

      const created = page.waitForResponse(
        (response) => response.url().endsWith('/api/v1/stock-openings') && response.request().method() === 'POST'
      );
      await page.getByTestId('opening-submit').click();
      await confirmDialog(page, 'Registrar');
      const answer = await created;
      if (answer.status() === 201) id = ((await answer.json()) as { id: string }).id;
      expect(answer.status()).toBe(201);

      await expect(page).toHaveURL(new RegExp(`/inventario/carga-inicial/${id}$`));
      await expect(page.getByTestId('opening-status')).toHaveText('Contabilizada');
      await expect(page.getByTestId('opening-line')).toHaveCount(2);
      await expect(page.getByTestId('opening-total')).toHaveText('160.00');
      await expect(page.getByTestId('entry-number')).toHaveText(/AP-\d{4}-\d{6}/);
      // Its recorder cannot void it (BR-APR-007): the button is disabled and the reason said in words.
      await expect(page.getByTestId('void-opening').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('void-barred')).toBeVisible();
    } finally {
      if (id) await voidOpeningIfLive(admin, id);
    }
  });
});

test.describe('UC-INV-022 Void an opening load', () => {
  test('TC-INV-022-06 void a load on screen', async ({ page, browser }) => {
    const logistics = await personPage(browser, USERS.logistics2);
    const admin = await personPage(browser, USERS.admin2);
    let id: string | null = null;
    try {
      const [code] = await freshGoods(logistics);
      const load = await recordOpening(logistics, BRANCH, [{ code, units: 2, cents: 5_000 }]);
      id = load.id;

      await signIn(page, USERS.admin2);
      await page.goto(`/inventario/carga-inicial/${load.id}`);
      await expect(page.getByTestId('opening-status')).toHaveText('Contabilizada');
      await page.getByTestId('void-opening').click();
      await expect(page.getByRole('dialog')).toContainText(load.entry?.number ?? '');
      await confirmDialog(page, 'Anular carga', 'Cantidades del conteo equivocadas');
      await expect(page.getByText(`Carga ${load.number} anulada.`)).toBeVisible();
      await expect(page.getByTestId('opening-status')).toHaveText('Anulada');
      await expect(page.getByTestId('voided-note')).toContainText('Cantidades del conteo equivocadas');
      await expect(page.getByTestId('reversal-link')).toHaveText(/RV-\d{4}-\d{6}/);
      await expect(page.getByTestId('void-opening')).toHaveCount(0);

      // The kardex names the load on both movements and links to it.
      const product = await productByCode(page, code);
      await page.goto(`/inventario/articulos/${product.id}?sucursal=${await branchId(page, BRANCH)}`);
      await expect(page.getByTestId('kardex-opening-link').first()).toHaveText(load.number);
    } finally {
      if (id) await voidOpeningIfLive(admin, id);
    }
  });
});
