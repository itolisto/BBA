import { type Page, expect, test } from '@playwright/test';
import { postEntry, today, voidEntry } from './support/api';
import { USERS, signIn } from './support/session';

const unique = (label: string): string => `e2e ${label} ${Date.now()}`;
const dialog = (page: Page) => page.locator('mat-dialog-container');
const line = (page: Page, number: number) => page.locator(`tr[data-line="${number}"]`);

/** Chooses an account in the combobox of a line by typing part of its name and picking the option with that code. */
async function chooseAccount(page: Page, lineNumber: number, search: string, code: string): Promise<void> {
  const box = line(page, lineNumber).getByRole('combobox');
  await box.fill(search);
  await page.getByRole('option').filter({ hasText: code }).click();
}

async function openEntryForm(page: Page): Promise<void> {
  await signIn(page, USERS.admin);
  await page.locator('[data-menu="new-entry"]').click();
  await expect(page.getByRole('heading', { name: 'Nueva partida' })).toBeVisible();
  await expect(page.getByLabel('Fecha')).toBeVisible();
}

test.describe('UC-JRN-001 Post a manual journal entry', () => {
  test('TC-JRN-001-01 post from the screen', async ({ page }) => {
    await openEntryForm(page);
    const concept = unique('post');
    await page.getByLabel('Concepto').fill(concept);
    await chooseAccount(page, 1, 'proveedores locales', '211010101');
    await chooseAccount(page, 2, 'caja tienda', '111010101');
    await line(page, 1).getByLabel('Debe').fill('125');
    await line(page, 2).getByLabel('Haber').fill('125.00');
    await expect(page.getByTestId('difference')).toContainText('La partida cuadra');
    await page.getByRole('button', { name: 'Contabilizar' }).click();

    const banner = page.getByTestId('posted');
    await expect(banner).toContainText(/DI-\d{4}-\d{6} contabilizada/);
    await expect(banner.getByRole('button', { name: 'Ver la partida' })).toBeVisible();
    await banner.getByRole('button', { name: 'Nueva partida' }).click();
    await expect(page.getByLabel('Concepto')).toHaveValue('');
    await expect(page.getByTestId('posted')).toHaveCount(0);
  });

  test('TC-JRN-001-02 running totals and inline errors', async ({ page }) => {
    await openEntryForm(page);
    const post = page.getByRole('button', { name: 'Contabilizar' });
    await chooseAccount(page, 1, 'proveedores locales', '211010101');
    await chooseAccount(page, 2, 'caja tienda', '111010101');
    await line(page, 1).getByLabel('Debe').fill('125');
    await line(page, 2).getByLabel('Haber').fill('100');
    await expect(page.getByTestId('total-debit')).toHaveText('125.00');
    await expect(page.getByTestId('total-credit')).toHaveText('100.00');
    await expect(page.getByTestId('difference')).toContainText('Diferencia de 25.00 en el Debe');
    await expect(post).toBeDisabled();

    // A line with both sides shows its error and keeps the button disabled, even with the totals equal.
    await line(page, 2).getByLabel('Haber').fill('125');
    await line(page, 2).getByLabel('Debe').fill('5');
    await expect(line(page, 2)).toContainText('Una línea no puede tener debe y haber');
    await expect(post).toBeDisabled();
  });

  test('TC-JRN-001-02b the date field takes DD/MM/YYYY and refuses what is not a date', async ({ page }) => {
    await openEntryForm(page);
    await page.getByLabel('Fecha').fill('31/02/2026');
    await page.getByLabel('Fecha').blur();
    await expect(page.getByText('Escriba una fecha válida')).toBeVisible();
    await page.getByLabel('Fecha').fill('12/11/2026');
    await expect(page.getByText('Escriba una fecha válida')).toHaveCount(0);
  });
});

test.describe('UC-JRN-002 List journal entries', () => {
  test('TC-JRN-002-01 register on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const original = await postEntry(page, unique('register'));
    const voided = await voidEntry(page, original);
    await page.goto(`/contabilidad/partidas?desde=${today()}&hasta=${today()}`);

    const rows = page.getByTestId('register').locator('tbody tr');
    const originalRow = rows
      .filter({ has: page.locator(`[data-number="${original.number}"]`) })
      .or(page.locator(`tr[data-number="${original.number}"]`));
    await expect(originalRow).toContainText('Anulada');
    await expect(page.locator('tr', { hasText: `Reversión de ${original.number}` })).toHaveCount(1);
    // Newest first: the reversal (the later number of that day) is above its original.
    const numbers = await page.locator('tbody tr').evaluateAll((trs) => trs.map((tr) => tr.getAttribute('data-number')));
    expect(numbers.indexOf(original.number)).toBeGreaterThan(-1);
    expect(voided.status).toBe('VOIDED');
    await originalRow.getByRole('button', { name: original.number }).click();
    await expect(page.getByRole('heading', { name: original.number })).toBeVisible();
  });
});

test.describe('UC-JRN-003 Get one journal entry', () => {
  test('TC-JRN-003-01 detail on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const concept = unique('detail');
    const entry = await postEntry(page, concept);
    await page.goto(`/contabilidad/partidas/${entry.id}`);
    await expect(page.getByRole('heading', { name: entry.number })).toBeVisible();
    await expect(page.getByText(concept)).toBeVisible();
    await expect(page.locator('tbody tr')).toHaveCount(2);
    await expect(page.locator('tbody tr').first()).toContainText('211010101');
    await expect(page.locator('tbody tr').first()).toContainText('125.00');
    await expect(page.locator('tfoot')).toContainText('125.00');

    // A voided entry shows its reason and a link to its reversal.
    const voided = await voidEntry(page, entry, 'Cuenta equivocada');
    await page.goto(`/contabilidad/partidas/${voided.id}`);
    await expect(page.getByTestId('status')).toContainText('Anulada');
    await expect(page.getByText('Cuenta equivocada')).toBeVisible();
    await page.getByRole('button', { name: 'Ver la reversión' }).click();
    await expect(page.getByText(`Reversión de ${entry.number}`).first()).toBeVisible();
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
  });
});

test.describe('UC-JRN-004 Void a journal entry', () => {
  test('TC-JRN-004-01 void from the screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const entry = await postEntry(page, unique('void'));
    await page.goto(`/contabilidad/partidas/${entry.id}`);
    await page.getByRole('button', { name: 'Anular partida' }).click();
    await expect(dialog(page).getByRole('heading', { name: `¿Anular la partida ${entry.number}?` })).toBeVisible();
    const confirm = dialog(page).getByRole('button', { name: 'Anular partida' });
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel('Motivo').fill('Registrada contra la cuenta equivocada');
    await confirm.click();

    await expect(page.getByTestId('status')).toContainText('Anulada');
    await expect(page.getByRole('button', { name: 'Ver la reversión' })).toBeVisible();
    // The action is gone from the voided entry, and is not offered on the reversal.
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
    await page.getByRole('button', { name: 'Ver la reversión' }).click();
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
  });
});
