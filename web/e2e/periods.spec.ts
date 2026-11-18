import { type Page, expect, test } from '@playwright/test';
import { periodsOf, setPeriod } from './support/api';
import { USERS, signIn } from './support/session';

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

  test('TC-PER-001-08 a year not opened offers to open it, only to who may', async ({ page }) => {
    await openPeriods(page, 2001);
    await expect(page.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Abrir ejercicio 2001' })).toBeVisible();

    // The seeds have no user who reads periods without opening years, so the same screen is shown with that permission removed.
    await page.route('**/api/v1/me', async (route) => {
      const answer = await route.fetch();
      const me = (await answer.json()) as { permissions: string[] };
      await route.fulfill({ response: answer, json: { ...me, permissions: me.permissions.filter((code) => code !== 'period.open') } });
    });
    await page.reload();
    await expect(page.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Abrir ejercicio 2001' })).toHaveCount(0);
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
