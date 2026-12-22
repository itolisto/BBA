import { type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { choose } from './support/inventory';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

// The first company's seeded stock (db/seeds/090_demo_inventory.sql) is only read here.

/** Counts the calls to the browser's print dialog instead of opening it (a headless browser has none to show). */
async function stubPrint(page: Page): Promise<void> {
  await page.addInitScript(() => {
    (window as unknown as { printed: number }).printed = 0;
    window.print = () => {
      (window as unknown as { printed: number }).printed++;
    };
  });
}

const printed = (page: Page): Promise<number> => page.evaluate(() => (window as unknown as { printed: number }).printed);

test.describe('UC-INV-006 Stock of every branch', () => {
  test('TC-INV-006-01 stock on screen', async ({ page }) => {
    await stubPrint(page);
    await signIn(page, USERS.logistics);
    await openMenuEntry(page, 'stock');
    await expect(page.getByRole('heading', { name: 'Existencias', level: 1 })).toBeVisible();
    const matrix = page.getByTestId('stock');
    // One column per branch of the company, in code order.
    await expect(matrix.locator('thead th[data-branch="0101"]')).toContainText('ASTRA Zona 12');
    await expect(matrix.locator('thead th[data-branch="0201"]')).toContainText('Escuintla');
    // The low flag is on the cell, never on the total (BR-INV-004, c-09 a). Since slice 12g the first company also holds the
    // client's catalogue (seed 140), whose codes sort first: the demo's own products are found by a search.
    await page.getByLabel('Buscar producto').fill('agua pura 600');
    await expect(matrix.locator('tbody tr')).toHaveCount(1);
    const water = matrix.locator('tr[data-code="AB-001"]');
    await expect(water.locator('td[data-branch="0301"]').getByTestId('low-tag')).toHaveText('Bajo');
    await expect(water.locator('td[data-branch="0101"]').getByTestId('low-tag')).toHaveCount(0);
    await expect(water.getByTestId('row-total').getByTestId('low-tag')).toHaveCount(0);
    // The value of the inventory in the footer; no service row (BR-INV-003).
    await expect(page.getByTestId('total-value')).toContainText('Valor total del inventario');
    await expect(page.getByTestId('value-summary')).toContainText('Valor total del inventario');
    await page.getByLabel('Buscar producto').fill('SV-001');
    await expect(page).toHaveURL(/q=SV-001/);
    await expect(matrix.locator('tr[data-code="AB-001"]')).toHaveCount(0);
    await expect(matrix.locator('tr[data-code="SV-001"]')).toHaveCount(0);

    await page.getByLabel('Buscar producto').fill('arroz');
    await expect(matrix.locator('tbody tr')).toHaveCount(1);
    await expect(matrix.locator('tr[data-code="AB-003"]')).toBeVisible();

    await page.getByTestId('print').getByRole('button').click();
    await expect.poll(() => printed(page)).toBe(1);
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
    await expect(page.getByTestId('print-head')).toContainText('Existencias');
    await expect(page.locator('bba-sidenav')).toBeHidden();
    await expect(page.getByTestId('print')).toBeHidden();
    await expect(matrix.locator('tr[data-code="AB-003"]')).toBeVisible();
    await page.emulateMedia({ media: 'screen' });
  });
});

test.describe('UC-INV-007 Inventory book', () => {
  test('TC-INV-007-01 book on screen with print and CSV', async ({ page }) => {
    await stubPrint(page);
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'inventory-book');
    await expect(page.getByRole('heading', { name: 'Libro de Inventarios', level: 1 })).toBeVisible();
    await expect(page.getByTestId('cut-date').locator('input').first()).toHaveValue(today().split('-').reverse().join('/'));

    await choose(page, page.getByTestId('branch-filter'), '0101 ASTRA Zona 12');
    await expect(page).toHaveURL(/sucursal=/);
    const book = page.getByTestId('inventory-book');
    await expect(book.locator('tr[data-code="AB-001"]')).toBeVisible();
    // Only the chosen branch's rows.
    await expect(book.locator('tbody tr:not([data-branch="0101"])')).toHaveCount(0);
    await expect(page.getByTestId('total-value')).toContainText('Valor total');

    await page.getByTestId('print').getByRole('button').click();
    await expect.poll(() => printed(page)).toBe(1);
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Libro de Inventarios');
    await expect(page.getByTestId('print-head')).toContainText('0101 ASTRA Zona 12');
    await expect(page.getByTestId('csv')).toBeHidden();
    await page.emulateMedia({ media: 'screen' });

    const download = page.waitForEvent('download');
    await page.getByTestId('csv').getByRole('button').click();
    expect((await download).suggestedFilename()).toMatch(/^libro-de-inventarios-\d{4}-\d{2}-\d{2}\.csv$/);

    // Before the opening stock (2026-01-02) there is nothing.
    await page.goto('/inventario/libro?fecha=2026-01-01');
    await expect(page.getByTestId('book-empty')).toContainText('Sin existencias');
    await expect(page.getByTestId('book-empty')).toContainText('No hay inventario a la fecha y filtros seleccionados.');
  });
  test('TC-INV-007-11 the book against the ledger (revision UX-30)', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'inventory-book');
    const card = page.getByTestId('book-ledger');
    await expect(card).toContainText('Contra contabilidad');
    // The verdict is one of the three; it follows the rows below it: "Cuadra" only when no account differs and nothing is left out.
    const status = card.getByTestId('ledger-status');
    await expect(status).toHaveText(/^(Cuadra|No cuadra|No se puede confirmar)$/);
    const differing = await card.locator('[data-testid="ledger-account"]:not([data-difference="0"])').count();
    const excluded = await card.getByTestId('ledger-excluded').count();
    const verdict = (await status.textContent())?.trim();
    expect(verdict).toBe(differing > 0 ? 'No cuadra' : excluded > 0 ? 'No se puede confirmar' : 'Cuadra');
    if (excluded > 0) await expect(card.getByTestId('ledger-excluded')).toContainText('quedan fuera de la comparación');
    await expect(card.getByTestId('ledger-total')).toBeVisible();

    // A filter drops the comparison and says why.
    await choose(page, page.getByTestId('branch-filter'), '0101 ASTRA Zona 12');
    await expect(page).toHaveURL(/sucursal=/);
    await expect(page.getByTestId('book-ledger')).toHaveCount(0);
    await expect(page.getByTestId('ledger-needs-whole')).toContainText('necesita el libro completo');
  });
});
