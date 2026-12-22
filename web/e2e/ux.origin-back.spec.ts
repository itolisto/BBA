import { type Page, expect, test } from '@playwright/test';
import { USERS, signIn } from './support/session';

// UX-2 (final pass): a list or report that other pages link into draws "Volver a <origin>" only when it was opened from one; reached
// from the rail or a bookmark it draws none. The origin travels in the navigation state (`bbaOrigin`), which the browser keeps across
// a reload, so the spec sets it on the page's own history entry and reloads, the way a link's `[state]` would have set it.

const PAGES = ['/compras/pagos', '/compras/pagos-sat', '/compras/comprobantes-caja-chica', '/reportes/libro-mayor'] as const;

async function arriveFrom(page: Page, path: string, origin: { url: string; label: string }): Promise<void> {
  await page.goto(path);
  // Once the page is up, Angular has written its own entry (`navigationId`); the origin is added to it, as a link's state would be.
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.evaluate((state) => history.replaceState({ ...history.state, bbaOrigin: state }, ''), origin);
  await page.reload();
}

test.describe('UX-2 The back link of a page other pages open', () => {
  for (const path of PAGES) {
    test(`TC-UX-002-01 ${path} draws no back link from the menu and names its origin when it was sent there`, async ({ page }) => {
      await signIn(page, USERS.admin);
      await page.goto(path);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
      await expect(page.getByTestId('page-back')).toHaveCount(0);

      await arriveFrom(page, path, { url: '/compras/facturas', label: 'Facturas de compra' });
      await expect(page.getByTestId('page-back')).toHaveText(/Volver a Facturas de compra/);
      await expect(page.getByTestId('page-back')).toHaveAttribute('href', '/compras/facturas');
    });
  }
});
