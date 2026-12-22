import { expect, test } from '@playwright/test';
import { act, personPage, requestSupplier } from './support/suppliers';
import { accountByCode, headers } from './support/api';
import { choose, createProduct, freshCode, productByCode } from './support/inventory';
import { png } from './support/images';
import { pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { STOCK_PRODUCT_CODE, freshDte, recordInvoice, voidInvoice } from './support/supplier-invoices';
import { branchId, supplierId, todayGT } from './support/purchase-orders';
import { openMenuEntry } from './support/menu';

// The first company's products (db/seeds/090_demo_inventory.sql) are only read. Products are never deleted (BR-INV-010), so the
// specs that create or change one do it in the second company, with a code of their own.

test.describe('UC-INV-001 and UC-INV-002 Products and their page', () => {
  test('TC-INV-001-01 list on screen', async ({ page }) => {
    await signIn(page, USERS.logistics);
    await openMenuEntry(page, 'products');
    await expect(page.getByRole('heading', { name: 'Artículos / Productos', level: 1 })).toBeVisible();
    const rows = page.getByTestId('products').locator('tbody tr');
    // Since slice 12g the first company also holds the client's catalogue (seed 140), whose codes sort first: the demo's own
    // products are found by their code.
    await page.getByLabel('Buscar producto').fill('V-001');
    await expect(rows.filter({ hasText: 'SV-001' })).toHaveCount(1);

    // The service: a "Servicio" tag and no stock.
    const service = page.locator('tr[data-code="SV-001"]');
    await expect(service.getByTestId('service-tag')).toHaveText('Servicio');
    await expect(service.getByTestId('product-stock')).toHaveText('—');
    // A product low at one branch says so on its total (BR-INV-004).
    await page.getByLabel('Buscar producto').fill('agua pura 600');
    await expect(rows).toHaveCount(1);
    await expect(page).toHaveURL(/q=agua/);
    await expect(page.locator('tr[data-code="AB-001"]').getByTestId('low-tag')).toHaveText('Bajo en 1 sucursal');
    await page.getByTestId('product-link').click();
    await expect(page.getByRole('heading', { name: 'Agua pura 600 ml', level: 1 })).toBeVisible();
  });

  test("TC-INV-002-01 product's page on screen", async ({ page }) => {
    await signIn(page, USERS.logistics);
    await page.goto('/inventario/articulos?q=AB-001');
    await page.getByTestId('product-link').click();
    await expect(page.getByRole('heading', { name: 'Agua pura 600 ml', level: 1 })).toBeVisible();
    await expect(page.getByTestId('product-status')).toHaveText('Activo');
    await expect(page.getByTestId('product-data')).toContainText('Bebidas');

    const tiers = page.getByTestId('price-tiers').locator('tbody tr');
    await expect(tiers).toHaveCount(2);
    await expect(tiers.nth(0)).toContainText('Desde 0');
    await expect(tiers.nth(0)).toContainText('4.50');
    await expect(tiers.nth(1)).toContainText('24 o más');
    await expect(tiers.nth(1)).toContainText('4.00');

    const stock = page.getByTestId('branch-stock');
    await expect(stock.locator('tbody tr')).toHaveCount(3);
    await expect(stock.locator('tr[data-branch="0301"]').getByTestId('low-tag')).toHaveText('Bajo');
    await expect(stock.locator('tr[data-branch="0101"]').getByTestId('low-tag')).toHaveCount(0);
    // The logistics manager sees the costs.
    await expect(stock.locator('thead')).toContainText('Costo promedio');

    // The kardex of the first branch of the stock table, with its opening.
    await expect(page.getByTestId('kardex-branch')).toContainText('0101');
    await expect(page.getByTestId('kardex').locator('tr[data-kind="APERTURA"]')).toHaveCount(1);
    await expect(page.getByTestId('kardex').locator('tr[data-kind="APERTURA"]')).toContainText('02/01/2026');

    await expect(page.getByTestId('edit')).toBeVisible();
  });
});

test.describe('UC-INV-004 and UC-INV-005 Create and change products', () => {
  test('TC-INV-004-01 create on screen', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    await page.goto('/inventario/articulos');
    await page.getByTestId('new-product').click();
    const dialog = page.locator('mat-dialog-container');
    const code = freshCode();
    // Typed in lower case, kept in upper case (BR-INV-010).
    await dialog.getByLabel('Código', { exact: true }).fill(code.toLowerCase());
    await expect(dialog.getByLabel('Código', { exact: true })).toHaveValue(code);
    await dialog.getByLabel('Nombre').fill(`Producto e2e ${code}`);
    await dialog.getByLabel('Categoría', { exact: true }).fill('Pruebas');
    await dialog.getByLabel('Existencia mínima').fill('5');
    // Slice 12d (UC-INV-004 as revised): the logistics manager names no prices; the product starts at 0 until a holder of
    // sale_price.update prices it (UC-INV-025).
    await expect(dialog.getByTestId('tiers')).toHaveCount(0);
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se creó el producto.')).toBeVisible();
    await expect(page.getByRole('heading', { name: `Producto e2e ${code}`, level: 1 })).toBeVisible();
    await expect(page.getByTestId('price-tiers').locator('tbody tr')).toHaveCount(1);

    await page.goto(`/inventario/articulos?q=${code}`);
    await expect(page.locator(`tr[data-code="${code}"]`)).toContainText(`Producto e2e ${code}`);
  });

  test('TC-INV-005-01 change on screen', async ({ page, browser }) => {
    const code = freshCode();
    await createProduct(await personPage(browser, USERS.logistics2), {
      code,
      name: `Por cambiar ${code}`
    });
    await signIn(page, USERS.logistics2);
    await page.goto(`/inventario/articulos?q=${code}`);
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    // The code is shown, not editable; the kind may still change, since the product has no history (BR-INV-010).
    await expect(dialog.getByTestId('fixed-code')).toHaveText(code);
    await expect(dialog.getByTestId('kind-fixed-note')).toHaveCount(0);
    await dialog.getByLabel('Nombre').fill(`Cambiado ${code}`);
    // Slice 12d (UC-INV-005 as revised): the prices change on "Fijación de precios" (UC-INV-025), not here.
    await expect(dialog.getByTestId('tiers')).toHaveCount(0);
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se guardó el producto.')).toBeVisible();
    await expect(page.getByRole('heading', { name: `Cambiado ${code}`, level: 1 })).toBeVisible();

    await page.goto(`/inventario/articulos?q=${code}`);
    await expect(page.locator(`tr[data-code="${code}"]`)).toContainText(`Cambiado ${code}`);
  });

  test('TC-INV-004-10 create with a class on screen and see its accounts', async ({ page }) => {
    // The administrator of the second company: the logistics manager picks a class too, but names no accounts.
    await signIn(page, USERS.admin2);
    await page.goto('/inventario/articulos');
    await page.getByTestId('new-product').click();
    const dialog = page.locator('mat-dialog-container');
    const code = freshCode();
    await dialog.getByLabel('Código', { exact: true }).fill(code);
    await dialog.getByLabel('Nombre').fill(`Con clase ${code}`);
    await pick(page, dialog, 'Clase', 'AB/BEB');
    // An empty account says what applies: the one AB/BEB inherits from its class (113010201, seeded provisionally).
    await expect(dialog.locator('[data-field="inventoryAccountId"]')).toContainText('Si la deja vacía: 113010201');
    await dialog.locator('[data-tier="0"]').getByLabel('Precio unitario').fill('10.00');
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se creó el producto.')).toBeVisible();
    await expect(page.getByTestId('product-data')).toContainText('AB/BEB Bebidas');
    const accounts = page.getByTestId('product-accounts');
    await expect(accounts).toContainText('Cuenta de inventario');
    await expect(accounts).toContainText('De la clase');
  });

  test('TC-INV-005-12 change the class on screen and see the accounts change', async ({ page }) => {
    await signIn(page, USERS.admin2);
    // A class of its own naming an inventory account (nodes are never deleted; its account is emptied again in finally).
    const inventory = await accountByCode(page, '113010101', 'ASSET');
    const classCode = `Y${Date.now().toString(36).toUpperCase().slice(-5)}`;
    const created = await page.request.post('/api/v1/item-classes', {
      data: { code: classCode, name: `Souvenirs ${classCode}`, inventoryAccountId: inventory.id },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    expect(created.status()).toBe(201);
    const node = (await created.json()) as { id: string; version: number };
    try {
      const code = freshCode();
      await createProduct(page, { code, name: `Reclasificar ${code}`, priceTiers: [{ fromQuantity: 0, unitPrice: 500 }] });
      await page.goto(`/inventario/articulos?q=${code}`);
      await page.getByTestId('product-link').click();
      const accounts = page.getByTestId('product-accounts');
      await expect(accounts).toContainText('Cuenta del sistema');
      await expect(accounts).not.toContainText('113010101');

      await page.getByTestId('edit').click();
      const dialog = page.locator('mat-dialog-container');
      await pick(page, dialog, 'Clase', classCode);
      await expect(dialog.locator('[data-field="inventoryAccountId"]')).toContainText('113010101');
      await dialog.getByTestId('save-product').click();

      await expect(page.getByText('Se guardó el producto.')).toBeVisible();
      await expect(page.getByTestId('product-data')).toContainText(`${classCode} Souvenirs ${classCode}`);
      await expect(accounts).toContainText('113010101');
      await expect(accounts).toContainText('De la clase');
    } finally {
      const fresh = (
        (await (await page.request.get('/api/v1/item-classes?size=200')).json()) as { items: { id: string; version: number }[] }
      ).items.find((n) => n.id === node.id);
      const emptied = await page.request.patch(`/api/v1/item-classes/${node.id}`, {
        data: { inventoryAccountId: null },
        headers: await headers(page, { 'If-Match': `"${fresh?.version ?? node.version}"` })
      });
      // Left named, 113010101 and its group would stay closed to the bank and invoice specs (BR-INV-015).
      if (!emptied.ok()) throw new Error(`emptying the class's account answered ${emptied.status()}`);
    }
  });

  test('TC-INV-005-17 the kind changes on screen while there is no history', async ({ page }) => {
    await signIn(page, USERS.admin2);
    // A good naming its own inventory account: as a service it must lose it, with the minimum, in the same request (A3).
    const inventory = await accountByCode(page, '113010101', 'ASSET');
    const code = freshCode();
    await createProduct(page, {
      code,
      name: `A servicio ${code}`,
      minimum: 5000,
      inventoryAccountId: inventory.id,
      priceTiers: [{ fromQuantity: 0, unitPrice: 2500 }]
    });
    await page.goto(`/inventario/articulos?q=${code}`);
    await page.getByTestId('product-link').click();
    await expect(page.getByTestId('product-accounts')).toContainText('113010101');

    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByTestId('kind-fixed-note')).toHaveCount(0);
    await choose(page, dialog.locator('bba-select').filter({ hasText: 'Tipo' }), 'Servicio');
    // A service has no minimum and no inventory or cost account (BR-INV-003, BR-INV-015).
    await expect(dialog.getByLabel('Existencia mínima')).toHaveCount(0);
    await expect(dialog.locator('[data-field="inventoryAccountId"]')).toHaveCount(0);
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se guardó el producto.')).toBeVisible();
    await expect(page.getByTestId('service-tag')).toHaveText('Servicio');
    await expect(page.getByTestId('product-accounts')).not.toContainText('Cuenta de inventario');

    // A product with stock keeps its kind: the dialog says why (BR-INV-010).
    await page.goto('/inventario/articulos?q=E2E-001');
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    await expect(dialog.getByTestId('kind-fixed-note')).toBeVisible();
    await expect(dialog.getByTestId('fixed-kind')).toHaveText('Producto');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });

  test('TC-INV-005-19 the fixed inventory account on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    // E2E-001 has stock, so its inventory account was fixed by its movements (BR-INV-015, slice 12b).
    await page.goto('/inventario/articulos?q=E2E-001');
    await page.getByTestId('product-link').click();
    const accounts = page.getByTestId('product-accounts');
    await expect(accounts).toContainText('113010201');
    await expect(accounts).toContainText('Fijada');

    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    const picker = dialog.locator('[data-field="inventoryAccountId"]');
    await expect(picker.locator('input')).toBeDisabled();
    await expect(picker).toContainText('Fijada por sus movimientos de inventario');
    // The other accounts still change.
    await expect(dialog.locator('[data-field="costAccountId"] input')).toBeEnabled();
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });
});

test.describe('Slice 12a-2 The item card', () => {
  test('TC-INV-004-14 the card on screen', async ({ page, browser }) => {
    // The second company has no active supplier of its own: one is requested, validated and approved by its three people.
    const supplier = `Proveedor principal ${Date.now()}`;
    const requested = await requestSupplier(await personPage(browser, USERS.purchasing2), supplier);
    await act(await personPage(browser, USERS.reviewer2), requested.id, 'validate');
    await act(await personPage(browser, USERS.logistics2), requested.id, 'approve');
    await signIn(page, USERS.admin2);
    await page.goto('/inventario/articulos');
    await page.getByTestId('new-product').click();
    const dialog = page.locator('mat-dialog-container');
    const name = `Tarjeta ${Date.now()}`;
    // On a family the code may be left blank: the server generates it (BR-INV-018).
    await pick(page, dialog, 'Clase', 'AB/BEB');
    await expect(dialog).toContainText('se generará al crear, AB-BEB-NNNNN');
    await dialog.getByLabel('Nombre').fill(name);
    await dialog.getByTestId('origin').getByRole('combobox').click();
    await page.getByRole('option', { name: 'Importado' }).click();
    await pick(page, dialog, 'Proveedor principal', supplier);
    await dialog.getByLabel('Cobertura deseada').fill('30');
    await dialog.getByTestId('purchasable').getByRole('switch').click();
    await dialog.locator('[data-tier="0"]').getByLabel('Precio unitario').fill('10.00');
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se creó el producto.')).toBeVisible();
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    const data = page.getByTestId('product-data');
    await expect(data).toContainText(/AB-BEB-\d{5}/);
    await expect(data).toContainText('Importado');
    await expect(data).toContainText(supplier);
    await expect(data).toContainText('30 días');
    await expect(data).toContainText('Ventas');
    await expect(data).not.toContainText('Compras');
  });

  test('TC-INV-005-23 a product not for sale is not offered', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const product = await productByCode(page, 'E2E-001');
    const setSellable = async (sellable: boolean) => {
      const current = await (await page.request.get(`/api/v1/products/${product.id}`)).json();
      const answer = await page.request.patch(`/api/v1/products/${product.id}`, {
        data: { sellable },
        headers: await headers(page, { 'If-Match': `"${current.version}"` })
      });
      if (!answer.ok()) throw new Error(`setting sellable answered ${answer.status()}`);
    };
    try {
      await page.goto('/inventario/articulos?q=E2E-001');
      await page.getByTestId('product-link').click();
      await page.getByTestId('edit').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByTestId('sellable').getByRole('switch').click();
      await dialog.getByTestId('save-product').click();
      await expect(page.getByText('Se guardó el producto.')).toBeVisible();
      await expect(page.getByTestId('product-data')).not.toContainText('Ventas');

      // The sale's picker offers only products for sale (BR-INV-017, UC-SAL-003 E20).
      await page.goto('/ventas/nueva');
      const row = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      const picker = row.getByRole('combobox', { name: 'Producto' });
      // A positive control first: the picker is open and loaded, and offers another product of the company.
      await picker.click();
      await picker.fill('E2E-002');
      await expect(page.getByRole('option', { name: /E2E-002/ })).toHaveCount(1);
      await picker.fill('E2E-001');
      await expect(page.getByRole('option', { name: /E2E-001/ })).toHaveCount(0);
    } finally {
      await setSellable(true);
    }
  });

  test("TC-INV-015-01 a product's purchases on screen", async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const product = await productByCode(accountant, STOCK_PRODUCT_CODE);
    const invoice = await recordInvoice(accountant, {
      supplierId: await supplierId(accountant),
      dteType: 'FACT',
      dteSeries: 'A',
      dteNumber: freshDte(),
      invoiceDate: todayGT(),
      branchId: await branchId(accountant),
      vatCredit: true,
      lines: [{ kind: 'INVENTARIO', productId: product.id, quantity: 2_000, unitPrice: 11_200 }]
    });
    try {
      await signIn(page, USERS.logistics);
      await page.goto(`/inventario/articulos/${product.id}`);
      const purchases = page.getByTestId('purchases');
      await expect(purchases.locator('tbody tr').first()).toContainText(invoice.number);
      await expect(purchases.locator('tbody tr').first()).toContainText('100.00');
      await purchases.getByTestId('purchase-invoice').first().click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/${invoice.id}`));
    } finally {
      await voidInvoice(await personPage(browser, USERS.finance), invoice.id);
    }
  });

  test('TC-INV-005-26 the flags follow the kind on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const goodCode = freshCode();
    await createProduct(page, { code: goodCode, name: `Ida y vuelta ${goodCode}`, purchasable: false, coverageDays: 30 });
    await page.goto(`/inventario/articulos?q=${goodCode}`);
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    const tipo = dialog.locator('bba-select').filter({ hasText: 'Tipo' });
    // To a service and back: what the switch turned off comes back as stored, so the save sends nothing it did not mean to.
    await choose(page, tipo, 'Servicio');
    await expect(dialog.getByTestId('purchasable')).toHaveCount(0);
    await choose(page, tipo, 'Producto');
    await expect(dialog.getByTestId('purchasable').getByRole('switch')).not.toBeChecked();
    await expect(dialog.getByLabel('Cobertura deseada')).toHaveValue('30');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();

    // A stored service becoming a good is for purchase by default (UC-INV-005 A5), and the save says so.
    const serviceCode = freshCode();
    await createProduct(page, { code: serviceCode, name: `A producto ${serviceCode}`, kind: 'SERVICIO' });
    await page.goto(`/inventario/articulos?q=${serviceCode}`);
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    await choose(page, dialog.locator('bba-select').filter({ hasText: 'Tipo' }), 'Producto');
    await expect(dialog.getByTestId('purchasable').getByRole('switch')).toBeChecked();
    await dialog.getByTestId('save-product').click();
    await expect(page.getByText('Se guardó el producto.')).toBeVisible();
    await expect(page.getByTestId('product-data')).toContainText('Compras, Ventas');
  });

  test('TC-INV-005-28 the purchase presentation on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = freshCode();
    await createProduct(page, { code, name: `En caja ${code}` });
    await page.goto(`/inventario/articulos?q=${code}`);
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    // Unidad holds 1: the units are asked only for another presentation (BR-INV-016).
    await expect(dialog.getByTestId('units-per-presentation')).toHaveCount(0);
    await choose(page, dialog.getByTestId('purchase-presentation'), 'Caja');
    await dialog.getByTestId('units-per-presentation').getByRole('textbox').fill('24');
    await dialog.getByTestId('save-product').click();
    await expect(page.getByText('Se guardó el producto.')).toBeVisible();
    await expect(page.getByTestId('product-data')).toContainText('Caja de 24 unidades');

    // A service is bought in no presentation: the field goes with the kind.
    await page.getByTestId('edit').click();
    await choose(page, dialog.locator('bba-select').filter({ hasText: 'Tipo' }), 'Servicio');
    await expect(dialog.getByTestId('purchase-presentation')).toHaveCount(0);
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });
});

test.describe('Slice 12a-3 The photo', () => {
  /** Removes [id]'s photo through the API, whatever its version (the specs' restore). */
  async function removePhoto(page: import('@playwright/test').Page, id: string): Promise<void> {
    const product = (await (await page.request.get(`/api/v1/products/${id}`)).json()) as { version: number; photo: unknown };
    if (!product.photo) return;
    const answer = await page.request.delete(`/api/v1/products/${id}/photo`, {
      headers: await headers(page, { 'If-Match': `"${product.version}"` })
    });
    expect(answer.status()).toBe(200);
  }

  test('TC-INV-017-01 a photo on screen', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    const code = freshCode();
    const product = await createProduct(page, { code, name: `Con foto ${code}` });
    try {
      await page.goto(`/inventario/articulos/${product.id}`);
      const card = page.getByTestId('product-photo');
      await expect(card).toContainText('Sin foto');
      await card.getByTestId('photo-change').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Agregar foto' })).toBeVisible();
      await dialog.locator('input[type="file"]').setInputFiles({ name: 'foto.png', mimeType: 'image/png', buffer: png(600, 400) });
      await expect(dialog.getByTestId('photo-preview').locator('img')).toBeVisible();
      await dialog.getByTestId('save-photo').click();
      await expect(page.getByText('Foto guardada.')).toBeVisible();

      // The page shows the thumbnail (240 px wide, drawn in the browser); a click opens the photo as it was picked.
      const thumbnail = card.getByTestId('photo-thumbnail').locator('img');
      await expect(thumbnail).toBeVisible();
      await expect.poll(() => thumbnail.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(240);
      await card.getByRole('button', { name: `Ver la fotografía de Con foto ${code}` }).click();
      const full = page.getByTestId('photo-full');
      await expect(full).toBeVisible();
      await expect.poll(() => full.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(600);
      await page.locator('mat-dialog-container').getByRole('button', { name: 'Cerrar' }).click();
      await expect(card.getByTestId('photo-change')).toHaveText(/Cambiar foto/);

      // The list shows the thumbnail beside the name.
      await page.goto(`/inventario/articulos?q=${code}`);
      const row = page.locator(`tr[data-code="${code}"]`);
      await expect(row.getByTestId('product-thumbnail').locator('img')).toBeVisible();
    } finally {
      await removePhoto(page, product.id);
    }
  });

  test('TC-INV-018-01 remove on screen', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    const code = freshCode();
    const product = await createProduct(page, { code, name: `Quitar foto ${code}` });
    try {
      // The photo given through the API, as the browser gives it: the links asked, both files sent, the upload confirmed.
      const photo = png(300, 300);
      const asked = await page.request.post(`/api/v1/products/${product.id}/photo/uploads`, {
        data: { photo: { contentType: 'image/png', size: photo.length }, thumbnail: { contentType: 'image/jpeg', size: JPEG.length } },
        headers: await headers(page)
      });
      expect(asked.status()).toBe(201);
      const upload = (await asked.json()) as { uploadId: string; photo: { url: string }; thumbnail: { url: string } };
      expect((await page.request.put(upload.photo.url, { data: photo, headers: { 'Content-Type': 'image/png' } })).status()).toBe(200);
      expect((await page.request.put(upload.thumbnail.url, { data: JPEG, headers: { 'Content-Type': 'image/jpeg' } })).status()).toBe(200);
      const set = await page.request.put(`/api/v1/products/${product.id}/photo`, {
        data: { uploadId: upload.uploadId },
        headers: await headers(page, { 'If-Match': `"${product.version}"` })
      });
      expect(set.status()).toBe(200);

      await page.goto(`/inventario/articulos/${product.id}`);
      const card = page.getByTestId('product-photo');
      await card.getByTestId('photo-remove').click();
      const confirm = page.locator('mat-dialog-container');
      await expect(confirm).toContainText(`¿Quitar la fotografía de ${code}`);
      await confirm.getByRole('button', { name: 'Quitar foto' }).click();
      await expect(page.getByText('Foto quitada.')).toBeVisible();
      await expect(card).toContainText('Sin foto');
      await expect(card.getByTestId('photo-remove')).toHaveCount(0);
      await page.goto(`/inventario/articulos?q=${code}`);
      await expect(page.locator(`tr[data-code="${code}"]`).getByTestId('product-thumbnail')).toHaveCount(0);
    } finally {
      await removePhoto(page, product.id);
    }
  });
});

/** The smallest JPEG the API's check reads as one (its first bytes): the thumbnail of TC-INV-018-01, which nothing draws. */
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(60)]);
