import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { productByCode } from './support/inventory';
import { USERS, signIn } from './support/session';

// UC-INV-035, UC-INV-036 (slice 12g): the item import on screen, in the second company, where the specs that change data run. A
// product or a node is never deleted (BR-INV-014, BR-INV-033), so the new row and its subfamily take codes of their own from the
// clock, and the product is deactivated in `finally` (the new subfamily stays, empty of active items). The rows are synthetic: the
// file's shape, never the client's items.

/** A code no other product or node has: capitals and digits, from the clock. */
const fresh = (): string => Date.now().toString(36).toUpperCase().slice(-5);

test.describe('UC-INV-035..036 The item import', () => {
  test('TC-INV-036-07 import a file on screen, then clear the review note', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    const stamp = fresh();
    const code = `IMP${stamp}`;
    const sub = `S${stamp}`;
    try {
      await page.goto('/inventario/articulos');
      await page.getByTestId('import-products').click();
      await expect(page.getByRole('heading', { name: 'Importar artículos', level: 1 })).toBeVisible();

      const header =
        'Código,Código de barras,Nombre,Unidad,Tipo,Estado de carga,Nota de revisión,Clase,Familia código,Familia,Subfamilia código,Subfamilia,Precio';
      const rows = [
        // Blocked by its load status: shown, never sent.
        `BLQ${stamp},,Artículo bloqueado,unidad,PRODUCTO,NO ACTIVAR,,AB,BEB,Bebidas,${sub},Prueba ${stamp},10.00`,
        // A code the company already has (090's E2E-001): reported as existing and left as it is.
        `E2E-001,,Otro nombre,unidad,PRODUCTO,APTO PROPUESTO,,AB,BEB,Bebidas,${sub},Prueba ${stamp},10.00`,
        // New, on a new subfamily of an existing family, with the review note of a "REVISAR" row.
        `${code},,Artículo importado ${stamp},,PRODUCTO,REVISAR,Unidad por confirmar,AB,BEB,Bebidas,${sub},Prueba ${stamp},10.00`
      ];
      await page.locator('input[type=file]').setInputFiles({
        name: 'maestro.csv',
        mimeType: 'text/csv',
        buffer: Buffer.from([header, ...rows].join('\r\n'), 'utf-8')
      });

      const tiles = page.getByTestId('import-tiles');
      await expect(tiles.locator('[data-tile="rows"]')).toContainText('3');
      await expect(tiles.locator('[data-tile="blocked"]')).toContainText('1');
      await expect(tiles.locator('[data-tile="sendable"]')).toContainText('2');
      await expect(page.getByTestId('status-counts')).toContainText('NO ACTIVAR');
      const blocked = page.locator('[data-testid="import-row"][data-kind="blocked"]');
      await expect(blocked).toHaveCount(1);
      await expect(blocked).toContainText(`BLQ${stamp}`);
      await expect(page.getByTestId('import-send').getByRole('button')).toBeDisabled();

      await page.getByTestId('import-check').click();
      const outcome = page.getByTestId('check-tiles');
      await expect(outcome.locator('[data-tile="new"]')).toContainText('1');
      await expect(outcome.locator('[data-tile="exists"]')).toContainText('1');
      await expect(outcome.locator('[data-tile="refused"]')).toContainText('0');
      await expect(outcome.locator('[data-tile="nodes"]')).toContainText('1');

      await page.getByTestId('import-send').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: '¿Importar los artículos?' })).toBeVisible();
      await dialog.getByRole('button', { name: 'Importar' }).click();
      await expect(page.getByTestId('import-done')).toContainText('Artículos creados: 1; ya existían: 1');

      // The new product in the list, a good for purchase on its subfamily, with its review note on its page.
      await page.getByTestId('import-to-products').click();
      await page.getByLabel('Buscar producto').fill(code);
      // The new code sorts after the company's own, so its row shows before the search narrows the list: open it by its row.
      await page.locator(`tr[data-code="${code}"]`).getByTestId('product-link').click();
      await expect(page.getByRole('heading', { name: `Artículo importado ${stamp}`, level: 1 })).toBeVisible();
      await expect(page.getByTestId('review-note')).toContainText('Unidad por confirmar');

      // UC-INV-005 A6: "Marcar como revisado" clears the note.
      await page.getByTestId('review-note-clear').click();
      await expect(page.getByText('Se quitó la nota de revisión.')).toBeVisible();
      await expect(page.getByTestId('review-note')).toHaveCount(0);

      // The existing product kept its name.
      await page.goto('/inventario/articulos?q=E2E-001');
      await expect(page.locator('tr[data-code="E2E-001"]')).not.toContainText('Otro nombre');
    } finally {
      const product = await productByCode(page, code).catch(() => null);
      if (product) {
        const answer = await page.request.patch(`/api/v1/products/${product.id}`, {
          data: { active: false },
          headers: await headers(page, { 'If-Match': `"${product.version}"` })
        });
        if (!answer.ok()) throw new Error(`deactivating ${code} answered ${answer.status()}`);
      }
    }
  });
});
