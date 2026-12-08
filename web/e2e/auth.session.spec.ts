import { expect, test } from '@playwright/test';
import { USERS, expireAccessToken, fillSignIn, signIn } from './support/session';
import { menuIds, openMenuEntry } from './support/menu';

test.describe('UC-AUTH-002 Renew the session', () => {
  test('TC-AUTH-002-09 concurrent requests share one renewal', async ({ page, context }) => {
    await signIn(page, USERS.admin);
    await expireAccessToken(context);
    const renewals: string[] = [];
    const first: string[] = [];
    page.on('request', (request) => {
      if (request.url().endsWith('/api/v1/auth/refresh')) renewals.push(request.url());
    });
    page.on('response', (response) => {
      if (response.status() === 401 && response.url().includes('/api/v1/account')) first.push(response.url());
    });
    // Opening the chart sends the drawer counts and the first page of accounts at the same time; both get a 401.
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(page.getByTestId('account-card')).toBeVisible();
    expect(first.length).toBeGreaterThanOrEqual(2);
    expect(renewals).toHaveLength(1);
  });

  test('TC-AUTH-002-12 two tabs that need a renewal at the same moment make one call', async ({ page, context }) => {
    await signIn(page, USERS.admin);
    const second = await context.newPage();
    await second.goto('/');
    await expect(second.getByTestId('user-name')).toBeVisible();
    await expireAccessToken(context);
    // A slow renewal keeps the first tab holding the browser-wide lock while the second tab's requests get their 401 (A1).
    await context.route('**/api/v1/auth/refresh', async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 600));
      await route.continue();
    });
    let renewals = 0;
    context.on('request', (request) => {
      if (request.url().endsWith('/api/v1/auth/refresh')) renewals += 1;
    });

    await Promise.all([openMenuEntry(page, 'chart-of-accounts'), openMenuEntry(second, 'chart-of-accounts')]);

    await expect(page.getByTestId('account-card')).toBeVisible();
    await expect(second.getByTestId('account-card')).toBeVisible();
    expect(renewals).toBe(1);
  });

  test('TC-AUTH-002-10 expired session returns to sign-in and then to the route', async ({ page, context }) => {
    await signIn(page, USERS.admin);
    await expireAccessToken(context);
    await page.route('**/api/v1/auth/refresh', (route) =>
      route.fulfill({
        status: 401,
        contentType: 'application/json',
        body: JSON.stringify({ code: 'AUTH_SESSION_EXPIRED', params: {}, fieldErrors: [], traceId: 't' })
      })
    );
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(page).toHaveURL(/\/ingresar\?volver=/);
    await page.unroute('**/api/v1/auth/refresh');
    await fillSignIn(page, USERS.admin);
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
    await expect(page.getByTestId('account-card')).toBeVisible();
  });
});

test.describe('UC-AUTH-003 Sign out', () => {
  test('TC-AUTH-003-01 sign out from the rail', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.getByRole('button', { name: 'Cerrar sesión' }).click();
    const dialog = page.getByRole('dialog', { name: '¿Salir de BBA CORE?' });
    await expect(dialog).toContainText('Su sesión en Empresa Demo, S.A. se cerrará');
    await dialog.getByRole('button', { name: 'Salir' }).click();
    await expect(page).toHaveURL(/\/ingresar$/);
    await expect(page.getByLabel('Correo electrónico')).toBeFocused();
    await page.goto('/contabilidad/plan-de-cuentas');
    await expect(page).toHaveURL(/\/ingresar\?volver=/);
  });

  test('TC-AUTH-003-08 cancelling keeps the session', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.getByRole('button', { name: 'Cerrar sesión' }).click();
    const dialog = page.getByRole('dialog', { name: '¿Salir de BBA CORE?' });
    // The safe button has the focus, so Enter alone does not sign the user out.
    await expect(dialog.getByRole('button', { name: 'Cancelar' })).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('user-name')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Cerrar sesión' })).toBeFocused();

    // Escape cancels too, once the dialog is open and holds the focus.
    await page.getByRole('button', { name: 'Cerrar sesión' }).click();
    await expect(dialog.getByRole('button', { name: 'Cancelar' })).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(dialog).toHaveCount(0);
    await page.reload();
    await expect(page.getByTestId('user-name')).toBeVisible();
  });
});

test.describe('UC-AUTH-004 Get the current user and permissions', () => {
  test('TC-AUTH-004-01 reload keeps the session', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(page.getByTestId('account-card')).toBeVisible();
    await page.reload();
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
    await expect(page.getByTestId('user-name')).toHaveText('Administradora Demo');
    await expect(page.getByTestId('user-profile')).toHaveText('Administrador');
  });

  test('TC-AUTH-004-08 menu follows permissions', async ({ page }) => {
    // AUDITOR reads the chart, the journal and the periods but does not post (PERMISSIONS.md, confirmed 2026-11-18).
    await signIn(page, USERS.auditor);
    const ids = await menuIds(page);
    for (const id of ['chart-of-accounts', 'journal-register', 'periods']) expect(ids).toContain(id);
    expect(ids).not.toContain('new-entry');
    await page.goto('/contabilidad/nueva-partida');
    await expect(page.getByTestId('no-access')).toBeVisible();
  });

  test('UC-AUTH-001 A4 user without a profile sees the no-access notice', async ({ page }) => {
    await signIn(page, USERS.noProfile);
    // The notice is on "Por atender" since the landing became the splash (ADR-0024).
    await page.goto('/por-atender');
    await expect(page.getByTestId('no-access-notice')).toBeVisible();
    expect(await menuIds(page)).toEqual([]);
  });
});
