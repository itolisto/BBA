import { expect, test } from '@playwright/test';
import { USERS, password, signIn, signInTo } from './support/session';

// UC-AUTH-020 (V338 build, T-UI U2; BR-AUTH-014, V338:Q6 and Q12): the person switches company inside the session, typing the password
// again. externo@example.test is a user of both demo companies (AUDITOR in "Empresa Demo, S.A.", ADMIN in "Otra Empresa Demo, S.A.").

const FIRST = 'Empresa Demo, S.A.';
const SECOND = 'Otra Empresa Demo, S.A.';

/** Everything the page keeps in browser storage and readable cookies. */
async function storedText(page: import('@playwright/test').Page): Promise<string> {
  return page.evaluate(() => JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage }, cookies: document.cookie }));
}

test('TC-AUTH-020-09 switch company on screen, with the password again', async ({ page }) => {
  await signInTo(page, USERS.external, FIRST);
  await expect(page.getByTestId('user-profile')).toHaveText('Auditor');
  const before = (await page.context().cookies()).find((cookie) => cookie.name === 'bba_access')?.value;

  await page.getByTestId('change-company').click();
  const dialog = page.getByRole('dialog', { name: 'Cambiar empresa' });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByTestId('switch-session')).toContainText('Sesión de');
  // Only the other company is offered, and no button works before the password is typed.
  const buttons = dialog.getByTestId('switch-to');
  await expect(buttons).toHaveCount(1);
  await expect(buttons.first()).toContainText(SECOND);
  await expect(buttons.first().getByRole('button')).toBeDisabled();

  // A wrong password is refused on its field and the session stays.
  await dialog.getByLabel('Contraseña').fill('no-es-la-clave');
  await buttons.first().getByRole('button').click();
  await expect(dialog.getByText('La contraseña no es correcta.')).toBeVisible();
  await expect(page.getByTestId('company-name')).toHaveText(FIRST);

  await dialog.getByLabel('Contraseña').fill(password());
  await buttons.first().getByRole('button').click();
  await expect(page.getByTestId('company-name')).toHaveText(SECOND);
  await expect(page.getByTestId('user-profile')).toHaveText('Administrador');
  await expect(page).toHaveURL(/\/$/);
  // No password in browser storage, and the old session's token is no longer good.
  expect(await storedText(page)).not.toContain(password());
  const after = (await page.context().cookies()).find((cookie) => cookie.name === 'bba_access')?.value;
  expect(after).not.toBe(before);
  const me = await page.request.get('/api/v1/me');
  expect(((await me.json()) as { tenant: { name: string } }).tenant.name).toBe(SECOND);

  // And back: the row is still there (the person has two companies), and Escape closes the dialog and returns the focus to it.
  await page.getByTestId('change-company').click();
  // The dialog's code loads on the click: an Escape sent before it opens closes nothing.
  await expect(dialog.getByLabel('Contraseña')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog', { name: 'Cambiar empresa' })).toHaveCount(0);
  await expect(page.getByTestId('change-company').getByRole('button')).toBeFocused();
});

test('TC-AUTH-020-10 a person with one company has no "Cambiar empresa"', async ({ page }) => {
  await signIn(page, USERS.admin);
  await expect(page.getByTestId('change-company')).toHaveCount(0);
});
