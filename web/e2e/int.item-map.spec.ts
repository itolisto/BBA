import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { STUDENT, cleanBatches, felXml } from './support/dtes';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// Slice 17-rest stage 4, the supplier's item equivalences (UC-INT-011..014) and the record form's prefill from the XML (UC-INT-004
// revision 17-rest), as the first company's accountant (contador@: dte_import.read and .create, product.read, supplier_invoice.post).
// Each test imports its own FEL XML for the student supplier, and in `finally` removes the equivalences it saved and discards the
// rows it imported; nothing is recorded, so nothing posts.

interface Product {
  readonly id: string;
  readonly code: string;
  readonly name: string;
}

interface MapJson {
  readonly id: string;
  readonly version: number;
  readonly issuerNit: string;
}

/** An active good for purchase of the demo catalogue. */
async function aGood(page: Page): Promise<Product> {
  const answer = await page.request.get('/api/v1/products?kind=PRODUCTO&active=true&purchasable=true&sort=code&size=1');
  const items = ((await answer.json()) as { items: Product[] }).items;
  if (items.length === 0) throw new Error('the demo has no good for purchase');
  return items[0];
}

/** Imports one FEL XML of the student supplier on screen and answers the batch's id. */
async function importXml(page: Page, lines: Parameters<typeof felXml>[0]['lines'], number: string): Promise<string> {
  const company = (await (await page.request.get('/api/v1/company')).json()) as { nit: string };
  const xml = felXml({ issuer: STUDENT, receiverNit: company.nit, number, lines });
  await page.goto('/integraciones/dte-recibidos/importar');
  await page.locator('input[type=file]').setInputFiles([{ name: xml.name, mimeType: 'application/xml', buffer: xml.buffer }]);
  await page.getByTestId('do-import').click();
  await expect(page.getByText('Se importaron 1 DTE.')).toBeVisible();
  await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}$/);
  return new URL(page.url()).pathname.split('/').pop()!;
}

/** Saves an equivalence through the API, as the page's own save would (UC-INT-012). */
async function saveMap(page: Page, description: string, unit: string, product: Product, factor: number): Promise<MapJson> {
  const answer = await page.request.put('/api/v1/dte-item-map', {
    headers: await headers(page, { 'If-Match': '"0"' }),
    data: { issuerNit: STUDENT.nit, description, unit, kind: 'B', productId: product.id, factor }
  });
  if (!answer.ok()) throw new Error(`saving the equivalence answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as MapJson;
}

/** Removes every equivalence of the student supplier whose description key is one of [keys] (the test's own). */
async function removeMaps(page: Page, keys: readonly string[]): Promise<void> {
  const answer = await page.request.get(`/api/v1/dte-item-map?nit=${encodeURIComponent(STUDENT.nit)}&size=200`);
  const items = ((await answer.json()) as { items: (MapJson & { descriptionKey: string })[] }).items;
  for (const map of items.filter((item) => keys.includes(item.descriptionKey))) {
    const removed = await page.request.delete(`/api/v1/dte-item-map/${map.id}`, {
      headers: await headers(page, { 'If-Match': `"${map.version}"` })
    });
    if (!removed.ok()) throw new Error(`removing the equivalence ${map.descriptionKey} answered ${removed.status()}`);
  }
}

test.describe("UC-INT-012 Save a line's equivalence", () => {
  test('TC-INT-012-06 save from a row and see it resolve on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const run = Date.now().toString(36).toUpperCase();
    const description = `Papel bond ${run}`;
    const key = `PAPEL BOND ${run}`;
    const ids: string[] = [];
    try {
      const good = await aGood(page);
      ids.push(await importXml(page, [{ kind: 'B', quantity: '2', unit: 'CAJ', description, total: '480.00', vat: '51.43' }], `301${run}`));
      const dteRow = page.getByTestId('dte-row').filter({ hasText: `301${run}` });
      await dteRow.getByTestId('row-lines-open').click();
      const line = page.getByTestId('dte-lines').getByTestId('dte-line').first();
      await expect(line.getByTestId('line-state')).toHaveText('Sin equivalencia');
      await line.getByTestId('line-map').click();
      const editor = page.getByRole('dialog').filter({ has: page.getByTestId('map-key') });
      await expect(editor.getByTestId('map-key')).toContainText(description);
      await pick(page, editor, 'Artículo interno', good.name);
      await editor.getByTestId('map-factor').getByRole('textbox').fill('12');
      await editor.getByTestId('map-save').click();
      // The confirmation opens over the lines and the editor, each with a button of that name: the confirmation is the one with
      // its question (the overlay's order in the page is not the stacking order, so .last() may name the editor under the backdrop).
      await page
        .getByRole('dialog')
        .filter({ hasText: '¿Guardar equivalencia para este NIT' })
        .getByRole('button', { name: 'Guardar equivalencia', exact: true })
        .click();
      await expect(page.getByText('Equivalencia guardada.')).toBeVisible();
      await expect(editor).toHaveCount(0);
      // 2 boxes of 12 = 24 units at Q 20.00 each: the line resolves to the item.
      await expect(line.getByTestId('line-state')).toHaveText('Resuelta');
      await expect(line.getByTestId('line-item')).toContainText(good.code);
    } finally {
      try {
        await removeMaps(page, [key]);
        await cleanBatches(page, finance, ids);
      } finally {
        await finance.context().close();
      }
    }
  });
});

test.describe('UC-INT-013 List the equivalences', () => {
  test('TC-INT-013-03 the page on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    const run = Date.now().toString(36).toUpperCase();
    const key = `ARCHIVO ${run}`;
    try {
      const good = await aGood(page);
      await saveMap(page, `Archivo ${run}`, 'UNI', good, 6);
      await openMenuEntry(page, 'dte-item-map');
      await expect(page).toHaveURL(/\/integraciones\/equivalencias/);
      await page.getByTestId('map-search').getByRole('searchbox').fill(`archivo ${run.toLowerCase()}`);
      const mapRow = page.getByTestId('map-row').filter({ hasText: key });
      await expect(mapRow).toHaveCount(1);
      await expect(mapRow.getByTestId('map-item')).toContainText(good.code);
      await expect(mapRow.getByTestId('map-factor')).toHaveText('6');
    } finally {
      await removeMaps(page, [key]);
    }
  });
});

test.describe('UC-INT-014 Remove an equivalence', () => {
  test('TC-INT-014-03 remove on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    const run = Date.now().toString(36).toUpperCase();
    const key = `ENGRAPADORA ${run}`;
    try {
      const good = await aGood(page);
      await saveMap(page, `Engrapadora ${run}`, 'UNI', good, 1);
      await page.goto(`/integraciones/equivalencias?q=${encodeURIComponent(key)}`);
      const mapRow = page.getByTestId('map-row').filter({ hasText: key });
      await mapRow.getByTestId('map-remove').click();
      await confirmDialog(page, 'Eliminar');
      await expect(page.getByText('Equivalencia eliminada.')).toBeVisible();
      await expect(page.getByTestId('map-row').filter({ hasText: key })).toHaveCount(0);
    } finally {
      await removeMaps(page, [key]);
    }
  });
});

test.describe('UC-INT-004 Record a row as a supplier invoice', () => {
  test("TC-INT-004-20 the form prefilled from the XML's lines", async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const run = Date.now().toString(36).toUpperCase();
    const mapped = `Toner ${run}`;
    const ids: string[] = [];
    try {
      const good = await aGood(page);
      await saveMap(page, mapped, 'UNI', good, 1);
      ids.push(
        await importXml(
          page,
          [
            { kind: 'B', quantity: '2', unit: 'UNI', description: mapped, total: '224.00', vat: '24.00' },
            { kind: 'B', quantity: '1', unit: 'UNI', description: `Sin mapa ${run}`, total: '56.00', vat: '6.00' },
            { kind: 'S', quantity: '1', unit: 'UNI', description: 'Flete', total: '22.40', vat: '2.40' }
          ],
          `401${run}`
        )
      );
      await page
        .getByTestId('dte-row')
        .filter({ hasText: `401${run}` })
        .getByTestId('row-record')
        .click();
      await expect(page).toHaveURL(/\/registrar$/);
      await expect(page.getByTestId('line-price').first()).toBeVisible();
      // Should the student's row suggest an open order of the demo, the order is prefilled and the lines are offered instead.
      const useLines = page.getByTestId('record-use-lines');
      if (await useLines.isVisible()) await useLines.click();
      // The mapped line as an inventory line of its item, the unmapped one empty with the supplier's line beside it, and the
      // unmapped and service totals as one expense line (Q 56.00 + Q 22.40), so the form's total is the DTE's.
      const notes = page.getByTestId('line-note');
      await expect(notes).toHaveCount(1);
      await expect(notes.first()).toContainText(`Sin mapa ${run}`);
      await expect(page.getByRole('combobox', { name: 'Artículo' }).first()).toHaveValue(new RegExp(good.name));
      await expect(page.getByTestId('line-amount').first()).toContainText('224.00');
      await expect(page.getByTestId('line-amount').last()).toContainText('78.40');
    } finally {
      try {
        await removeMaps(page, [`TONER ${run}`]);
        await cleanBatches(page, finance, ids);
      } finally {
        await finance.context().close();
      }
    }
  });
});
