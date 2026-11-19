import { type Locator, type Page, expect, test } from '@playwright/test';
import { postEntry, today, voidEntry } from './support/api';
import { USERS, signIn } from './support/session';

/** Picks an option of a `bba-select` (a Material select) by its visible text. */
async function choose(page: Page, select: Locator, option: string): Promise<void> {
  await select.locator('mat-select').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

/** The text of the last cell of a row: its amount. */
const lastCell = (row: Locator): Promise<string> => row.locator('td').last().innerText();

/** Loads every further page of a book. */
async function loadAll(page: Page): Promise<void> {
  const more = page.getByTestId('load-more');
  // A page is 50 entries or 100 lines; the local stack holds what the specs posted.
  for (let pages = 0; pages < 40 && (await more.isVisible()); pages++) {
    await more.getByRole('button').click();
    await expect(more.getByRole('button')).toBeEnabled();
  }
}

test.describe('UC-FIN Books and financial statements', () => {
  test('TC-FIN-001-01 trial balance on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balanza ${Date.now()}`);
    await page.locator('[data-menu="trial-balance"]').click();
    await expect(page.getByRole('heading', { name: 'Balanza de comprobación' })).toBeVisible();

    const table = page.getByTestId('trial-balance');
    // Level 4 by default: the entry's two accounts roll up to their level-4 ancestors.
    await expect(table.locator('tr[data-code="11101"]')).toBeVisible();
    await expect(table.locator('tr[data-code="21101"]')).toBeVisible();
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    // Debits equal credits in the totals.
    const totals = page.getByTestId('totals').locator('td.num');
    expect(await totals.nth(2).innerText()).toBe(await totals.nth(3).innerText());
    expect(await totals.nth(4).innerText()).toBe(await totals.nth(5).innerText());

    // The level changes the rows, and is kept in the URL.
    await choose(page, page.getByTestId('level'), 'Nivel 6');
    await expect(table.locator('tr[data-code="111010101"]')).toContainText('Caja Tienda');
    await expect(table.locator('tr[data-code="11101"]')).toHaveCount(0);
    await expect(page).toHaveURL(/nivel=6/);
    await choose(page, page.getByTestId('level'), 'Nivel 1');
    await expect(table.locator('tr[data-code="1"]')).toBeVisible();
    await expect(table.locator('tbody tr')).toHaveCount(2);

    // A year with nothing posted reads as empty, not as an error.
    await choose(page, page.getByTestId('year'), String(Number(today().slice(0, 4)) - 8));
    await expect(page.getByText('Sin movimientos')).toBeVisible();
  });

  test('TC-FIN-002-01 journal book on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const concept = `e2e libro diario ${Date.now()}`;
    const entry = await postEntry(page, concept);
    await voidEntry(page, entry);
    await page.locator('[data-menu="journal-book"]').click();
    await expect(page.getByRole('heading', { name: 'Libro diario' })).toBeVisible();
    await loadAll(page);

    // The voided entry and its reversal are both in the book, each with its two lines.
    const original = page.locator(`tbody[data-number="${entry.number}"]`);
    await expect(original).toContainText(concept);
    await expect(original).toContainText('Anulada');
    await expect(original.locator('tr')).toHaveCount(3);
    await expect(original).toContainText('Caja Tienda');
    const reversal = page.locator('tbody').filter({ hasText: `Reversión de ${entry.number}` });
    await expect(reversal).toHaveCount(1);
    await expect(reversal.locator('tr')).toHaveCount(3);
    // Oldest first: on one day the reversals (AJ-) come before the DI- entries.
    const numbers = await page
      .locator('tbody[data-number]')
      .evaluateAll((bodies) => bodies.map((body) => body.getAttribute('data-number')));
    const sameDay = numbers.filter((number): number is string => number !== null);
    expect(sameDay.indexOf(entry.number)).toBeGreaterThan(sameDay.findIndex((number) => number.startsWith('AJ-')));
    // The totals of the range: debits equal credits.
    const totals = page.getByTestId('totals').locator('dd');
    expect(await totals.nth(0).innerText()).toBe(await totals.nth(1).innerText());

    // The CSV is the same range, as a file.
    const download = page.waitForEvent('download');
    await page.getByTestId('csv').getByRole('button').click();
    expect((await download).suggestedFilename()).toMatch(/^libro-diario-\d{4}-\d{2}-\d{2}-\d{4}-\d{2}-\d{2}\.csv$/);

    // On paper: the heading with the company and the range, and none of the application around it.
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
    await expect(page.getByTestId('print-head')).toContainText('Libro diario');
    await expect(page.locator('bba-sidenav')).toBeHidden();
    await expect(page.getByTestId('csv')).toBeHidden();
    await expect(original).toBeVisible();
    await page.emulateMedia({ media: 'screen' });

    // A range the API would refuse is said on the screen, without asking.
    await page.goto('/reportes/libro-diario?desde=2026-03-01&hasta=2026-02-01');
    await expect(page.getByTestId('range-problem')).toContainText('posterior');
  });

  test('TC-FIN-003-01 general ledger on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const concept = `e2e libro mayor ${Date.now()}`;
    const entry = await postEntry(page, concept);
    await page.locator('[data-menu="general-ledger"]').click();
    await expect(page.getByRole('heading', { name: 'Libro mayor' })).toBeVisible();
    await expect(page.getByTestId('choose-account')).toBeVisible();

    const box = page.getByRole('combobox', { name: 'Cuenta' });
    await box.fill('Caja Tienda');
    await page.getByRole('option').filter({ hasText: '111010101' }).click();
    await expect(page.getByTestId('ledger-account')).toContainText('111010101');
    await expect(page.getByTestId('opening')).toContainText('Saldo anterior');
    await loadAll(page);

    // The entry just posted credits cash 125.00; the last balance on screen is the closing balance.
    const table = page.getByTestId('general-ledger');
    const line = table.locator(`tr[data-number="${entry.number}"]`);
    await expect(line).toContainText(concept);
    await expect(line.locator('td.num').nth(1)).toHaveText('125.00');
    const closing = await lastCell(page.getByTestId('totals'));
    expect(await lastCell(table.locator('tbody tr').last())).toBe(closing);

    // The account and the range are in the URL: a reload shows the same book, with the account named in the box.
    await page.reload();
    await expect(page.getByTestId('ledger-account')).toContainText('Caja Tienda');
    await expect(page.getByRole('combobox', { name: 'Cuenta' })).toHaveValue(/111010101/);
    // The number opens the entry.
    await loadAll(page);
    await page.getByRole('link', { name: entry.number }).click();
    await expect(page).toHaveURL(new RegExp(`/contabilidad/partidas/${entry.id}`));
  });

  test('TC-FIN-004-01 income statement on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.locator('[data-menu="income-statement"]').click();
    await expect(page.getByRole('heading', { name: 'Estado de resultados' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const table = page.getByTestId('income-statement');
    for (const [key, label] of [
      ['GROSS_SALES', 'Ventas brutas'],
      ['NET_SALES', 'Ventas netas'],
      ['GROSS_PROFIT', 'Utilidad bruta'],
      ['OPERATING_RESULT', 'Resultado de operación'],
      ['RESULT_BEFORE_TAX', 'Resultado antes de ISR']
    ]) {
      await expect(table.locator(`tr[data-key="${key}"]`)).toContainText(label);
    }
    await expect(table.locator('tr[data-key]')).toHaveCount(11);
    // The range is kept in the URL.
    await choose(page, page.getByTestId('from'), 'Marzo');
    await expect(page).toHaveURL(/de=3/);
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"]')).toBeVisible();
  });

  test('TC-FIN-005-01 balance sheet on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balance ${Date.now()}`);
    await page.locator('[data-menu="balance-sheet"]').click();
    await expect(page.getByRole('heading', { name: 'Balance general' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const assets = page.getByTestId('assets');
    const others = page.getByTestId('liabilities');
    await expect(assets.locator('tr[data-key="CURRENT_ASSETS"]')).toContainText('Activo corriente');
    await expect(others.locator('tr[data-key="CURRENT_LIABILITIES"]')).toContainText('Pasivo corriente');
    await expect(others.locator('tr[data-key="yearResult"]')).toContainText('Resultado del ejercicio');
    await expect(others.locator('tr[data-key="priorYearsResult"]')).toContainText('Resultados de ejercicios anteriores');
    // Both sides are equal and nothing warns.
    expect(await lastCell(assets.locator('tr[data-key="totalAssets"]'))).toBe(
      await lastCell(others.locator('tr[data-key="totalLiabilitiesAndEquity"]'))
    );
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
  });

  test('TC-FIN-006-01 changes in equity on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.locator('[data-menu="equity-changes"]').click();
    await expect(page.getByRole('heading', { name: 'Estado de cambios en el patrimonio' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const table = page.getByTestId('equity-changes');
    await expect(table.locator('tr[data-key="opening"]')).toContainText('Patrimonio inicial');
    await expect(table.locator('tr[data-key="movements"]')).toContainText('Movimientos del período');
    await expect(table.locator('tr[data-key="result"]')).toContainText('Resultado del período');
    await expect(table.locator('tr[data-key="closing"]')).toContainText('Patrimonio final');
  });
});
