import { expect, test } from '@playwright/test';
import { personPage } from './support/suppliers';
import { createProduct, freshCode } from './support/inventory';
import { USERS, signIn } from './support/session';

// The first company's products (db/seeds/090_demo_inventory.sql) are only read. Products are never deleted (BR-INV-010), so the
// specs that create or change one do it in the second company, with a code of their own.

test.describe('UC-INV-001 and UC-INV-002 Products and their page', () => {
  test('TC-INV-001-01 list on screen', async ({ page }) => {
    await signIn(page, USERS.logistics);
    await page.locator('[data-menu="products"]').click();
    await expect(page.getByRole('heading', { name: 'Artículos / Productos', level: 1 })).toBeVisible();
    const rows = page.getByTestId('products').locator('tbody tr');
    await expect(rows.filter({ hasText: 'AB-001' })).toHaveCount(1);

    // The service: a "Servicio" tag and no stock.
    const service = page.locator('tr[data-code="SV-001"]');
    await expect(service.getByTestId('service-tag')).toHaveText('Servicio');
    await expect(service.getByTestId('product-stock')).toHaveText('—');
    // A product low at one branch says so on its total (BR-INV-004).
    await expect(page.locator('tr[data-code="AB-001"]').getByTestId('low-tag')).toHaveText('Bajo en 1 sucursal');

    await page.getByLabel('Buscar producto').fill('agua');
    await expect(rows).toHaveCount(1);
    await expect(page).toHaveURL(/q=agua/);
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
    await dialog.getByLabel('Categoría').fill('Pruebas');
    await dialog.getByLabel('Existencia mínima').fill('5');
    await dialog.locator('[data-tier="0"]').getByLabel('Precio unitario').fill('25.00');
    await dialog.getByTestId('add-tier').click();
    await dialog.locator('[data-tier="1"]').getByLabel('Desde').fill('12');
    await dialog.locator('[data-tier="1"]').getByLabel('Precio unitario').fill('22.50');
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se creó el producto.')).toBeVisible();
    await expect(page.getByRole('heading', { name: `Producto e2e ${code}`, level: 1 })).toBeVisible();
    const tiers = page.getByTestId('price-tiers').locator('tbody tr');
    await expect(tiers).toHaveCount(2);
    await expect(tiers.nth(0)).toContainText('25.00');
    await expect(tiers.nth(1)).toContainText('12 o más');
    await expect(tiers.nth(1)).toContainText('22.50');

    await page.goto(`/inventario/articulos?q=${code}`);
    await expect(page.locator(`tr[data-code="${code}"]`)).toContainText(`Producto e2e ${code}`);
  });

  test('TC-INV-005-01 change on screen', async ({ page, browser }) => {
    const code = freshCode();
    await createProduct(await personPage(browser, USERS.logistics2), {
      code,
      name: `Por cambiar ${code}`,
      priceTiers: [
        { fromQuantity: 0, unitPrice: 1000 },
        { fromQuantity: 10000, unitPrice: 900 }
      ]
    });
    await signIn(page, USERS.logistics2);
    await page.goto(`/inventario/articulos?q=${code}`);
    await page.getByTestId('product-link').click();
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    // The code and the kind are shown, not editable (BR-INV-010).
    await expect(dialog.getByTestId('fixed-code')).toHaveText(code);
    await dialog.getByLabel('Nombre').fill(`Cambiado ${code}`);
    await dialog.locator('[data-tier="1"]').getByLabel('Precio unitario').fill('8.75');
    await dialog.getByTestId('save-product').click();

    await expect(page.getByText('Se guardó el producto.')).toBeVisible();
    await expect(page.getByRole('heading', { name: `Cambiado ${code}`, level: 1 })).toBeVisible();
    await expect(page.getByTestId('price-tiers').locator('tbody tr').nth(1)).toContainText('8.75');

    await page.goto(`/inventario/articulos?q=${code}`);
    await expect(page.locator(`tr[data-code="${code}"]`)).toContainText(`Cambiado ${code}`);
  });
});
