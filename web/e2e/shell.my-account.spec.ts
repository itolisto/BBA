import { expect, test } from '@playwright/test';
import { version } from '../package.json';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// "Mi cuenta" (ADR-0024, 1c): what the rail's footer and the topbar held before V231's navy footer, for every signed-in user.
test.describe('ADR-0024 "Mi cuenta"', () => {
  test('a cashier opens it from Configuración: the session, the password change, the theme and the version', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await openMenuEntry(page, 'my-account');
    await expect(page).toHaveURL(/\/mi-cuenta$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Mi cuenta' })).toBeVisible();
    const session = page.getByTestId('session-card');
    await expect(session).toContainText('Empresa Demo, S.A.');
    await expect(session).toContainText(USERS.cashier);
    await expect(page.getByTestId('change-password')).toBeVisible();
    await expect(page.getByTestId('app-version')).toHaveText(`Versión ${version}`);
    // The footer keeps only the name, the profile and "Cerrar sesión" (V231's).
    await expect(page.getByTestId('user-name')).toBeVisible();
    await expect(page.getByTestId('sign-out')).toHaveText(/Cerrar sesión/);
  });

  test('the theme switch changes the theme and is remembered in this browser', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/mi-cuenta');
    const body = page.locator('body');
    const dark = page.getByTestId('dark-theme').getByRole('switch');
    const startedDark = (await body.getAttribute('class'))?.includes('dark-theme') ?? false;
    try {
      await dark.click();
      await expect(body).toHaveClass(startedDark ? /light-theme/ : /dark-theme/);
      await page.reload();
      await expect(body).toHaveClass(startedDark ? /light-theme/ : /dark-theme/);
      await expect(page.getByTestId('dark-theme').getByRole('switch')).toHaveAttribute('aria-checked', String(!startedDark));
    } finally {
      await page.getByTestId('dark-theme').getByRole('switch').click();
      await expect(body).toHaveClass(startedDark ? /dark-theme/ : /light-theme/);
    }
  });

  test('a user with no profile has "Mi cuenta" too', async ({ page }) => {
    await signIn(page, USERS.noProfile);
    await openMenuEntry(page, 'my-account');
    await expect(page.getByTestId('session-card')).toContainText('Sin perfil');
  });
});

// The rail footer's theme toggle (ADR-0024, amendment 2026-12-21; UC-AUTH-004).
test.describe("UC-AUTH-004 The rail footer's theme toggle", () => {
  test('TC-AUTH-004-10 the footer toggles the theme, it is remembered and "Mi cuenta" follows', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/mi-cuenta');
    const body = page.locator('body');
    const toggle = page.getByTestId('theme-toggle').getByRole('button');
    const startedDark = (await body.getAttribute('class'))?.includes('dark-theme') ?? false;
    // The footer keeps its three lines, with the toggle on the name's row.
    await expect(page.getByTestId('user-name')).toBeVisible();
    await expect(page.getByTestId('user-profile')).toBeVisible();
    await expect(page.getByTestId('sign-out')).toBeVisible();
    await expect(toggle).toHaveAccessibleName(startedDark ? 'Cambiar a tema claro' : 'Cambiar a tema oscuro');
    await expect(page.getByTestId('theme-toggle').locator('mat-icon')).toHaveText(startedDark ? 'light_mode' : 'dark_mode');
    try {
      await toggle.click();
      await expect(body).toHaveClass(startedDark ? /light-theme/ : /dark-theme/);
      await expect(toggle).toHaveAccessibleName(startedDark ? 'Cambiar a tema oscuro' : 'Cambiar a tema claro');
      // "Mi cuenta"'s switch is open and follows the toggle, with no second toggle.
      await expect(page.getByTestId('dark-theme').getByRole('switch')).toHaveAttribute('aria-checked', String(!startedDark));
      await expect(body).toHaveClass(startedDark ? /light-theme/ : /dark-theme/);
      await page.reload();
      await expect(body).toHaveClass(startedDark ? /light-theme/ : /dark-theme/);
      await expect(page.getByTestId('dark-theme').getByRole('switch')).toHaveAttribute('aria-checked', String(!startedDark));
    } finally {
      await toggle.click();
      await expect(body).toHaveClass(startedDark ? /dark-theme/ : /light-theme/);
    }
  });
});
