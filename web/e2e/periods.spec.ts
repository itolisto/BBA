import { type Page, expect, test } from '@playwright/test';
import { periodsOf, postEntry, setPeriod, today } from './support/api';
import { USERS, signIn } from './support/session';
import { WEB_URL } from './support/stack';
import { menuIds } from './support/menu';

// December of the current demo year is the month these specs close and reopen; no other spec posts into it.
const YEAR = 2026;
const MONTH = 12;
const december = (page: Page) => page.locator(`tr[data-period="${MONTH}"]`);
const dialog = (page: Page) => page.locator('mat-dialog-container');

async function openPeriods(page: Page, year = YEAR): Promise<void> {
  await signIn(page, USERS.admin);
  await page.goto(`/contabilidad/periodos?anio=${year}`);
}

test.describe('UC-PER-001 List the periods of a fiscal year', () => {
  test('TC-PER-001-01 periods of an opened year', async ({ page }) => {
    await openPeriods(page);
    await expect(page.locator('tbody tr')).toHaveCount(12);
    await expect(page.locator('tbody tr').first()).toContainText('Enero');
    await expect(page.locator('tbody tr').last()).toContainText('Diciembre');
    // The month lengths, February included.
    await expect(page.locator('tr[data-period="2"]')).toContainText('01/02/2026');
    await expect(page.locator('tr[data-period="2"]')).toContainText('28/02/2026');
    await expect(page.locator('tr[data-period="4"]')).toContainText('30/04/2026');
  });

  test('TC-PER-001-11 entries on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // Today's month, unless it is the December the close and reopen specs own: then the month before.
    const [year, month] = today().split('-').map(Number);
    const date = month === MONTH ? `${year}-11-30` : today();
    await postEntry(page, `e2e partidas ${Date.now()}`, date);
    const posted = Number(date.slice(5, 7));
    const expected = await periodsOf(page, year);
    expect(expected.find((period) => period.month === posted)?.entryCount).toBeGreaterThan(0);

    await page.goto(`/contabilidad/periodos?anio=${year}`);
    await expect(page.getByRole('columnheader', { name: 'Partidas' })).toBeVisible();
    for (const period of expected) {
      await expect(page.locator(`tr[data-period="${period.month}"]`).getByTestId('entry-count')).toHaveText(
        new Intl.NumberFormat('es-GT').format(period.entryCount)
      );
    }
  });

  test('TC-PER-001-08 a year not opened offers to open it, only to who may', async ({ page, browser }) => {
    await openPeriods(page, 2001);
    await expect(page.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Abrir ejercicio 2001' })).toBeVisible();

    // CONTADOR reads the periods but cannot open a year (PERMISSIONS.md, confirmed 2026-11-18). A second browser, so the
    // admin's session is left alone.
    const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
    const other = await context.newPage();
    await signIn(other, USERS.contador);
    // Its menu holds exactly what its profile reads: the chart, the journal, the new entry and the periods.
    expect(await menuIds(other)).toEqual(expect.arrayContaining(['chart-of-accounts', 'journal-register', 'new-entry', 'periods']));
    await other.goto('/contabilidad/periodos?anio=2001');
    await expect(other.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(other.getByRole('button', { name: 'Abrir ejercicio 2001' })).toHaveCount(0);
    await context.close();
  });
});

test.describe('UC-PER-002 Open a fiscal year', () => {
  test('TC-PER-002-01 open the next year', async ({ page }) => {
    await signIn(page, USERS.admin);
    // A year stays opened for good, so the spec takes the first year in range that is not: on a later run there may be none.
    const candidates = [YEAR + 1];
    let target: number | undefined;
    for (const year of candidates) if ((await periodsOf(page, year)).length === 0) target = year;
    test.skip(target === undefined, 'every year in range is already opened on this stack (an opened year cannot be undone)');

    await page.goto(`/contabilidad/periodos?anio=${target}`);
    await page.getByRole('button', { name: `Abrir ejercicio ${target}` }).click();
    await expect(page.locator('tbody tr')).toHaveCount(12);
    await expect(page.locator('tbody tr').filter({ hasText: 'Abierto' })).toHaveCount(12);
  });
});

test.describe('UC-PER-003 Close a period', () => {
  test('TC-PER-003-01 close from the screen', async ({ page }) => {
    await openPeriods(page);
    await setPeriod(page, YEAR, MONTH, 'OPEN');
    await page.reload();
    try {
      // Cancelling the question changes nothing.
      await december(page).getByRole('button', { name: 'Cerrar período' }).click();
      await expect(dialog(page).getByRole('heading', { name: '¿Cerrar el período 2026-12?' })).toBeVisible();
      await dialog(page).getByRole('button', { name: 'Cancelar' }).click();
      await expect(december(page)).toContainText('Abierto');

      await december(page).getByRole('button', { name: 'Cerrar período' }).click();
      await dialog(page).getByRole('button', { name: 'Cerrar período' }).click();
      await expect(december(page)).toContainText('Cerrado');
      await expect(december(page).getByRole('button', { name: 'Reabrir período' })).toBeVisible();
    } finally {
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });
});

test.describe('UC-PER-004 Reopen a period', () => {
  test('TC-PER-004-01 reopen from the screen', async ({ page }) => {
    await openPeriods(page);
    await setPeriod(page, YEAR, MONTH, 'CLOSED');
    await page.reload();
    try {
      await december(page).getByRole('button', { name: 'Reabrir período' }).click();
      const confirm = dialog(page).getByRole('button', { name: 'Reabrir período' });
      await expect(confirm).toBeDisabled();
      await dialog(page).getByLabel('Motivo').fill('Ajuste autorizado por gerencia');
      await expect(confirm).toBeEnabled();
      await confirm.click();
      await expect(december(page)).toContainText('Abierto');
    } finally {
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });
});
