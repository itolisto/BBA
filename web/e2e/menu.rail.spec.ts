import { type Page, expect, test } from '@playwright/test';
import { menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

/** The side menu as V231's rail (ADR-0024 1g): an accordion, a search, and entries "Próximamente" that open nothing. */
test.describe('UC-AUTH-004 The rail of the side menu', () => {
  const head = (page: Page, group: string) => page.locator(`[data-group="${group}"] [data-group-head]`);

  test('UC-AUTH-004 the group of the screen is open and opening another closes it', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
    await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'true');
    await expect(head(page, 'payables')).toHaveAttribute('aria-expanded', 'false');
    await expect(page.locator('[data-menu="chart-of-accounts"]')).toHaveAttribute('aria-current', 'page');

    await head(page, 'payables').click();
    await expect(head(page, 'payables')).toHaveAttribute('aria-expanded', 'true');
    await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'false');
    // A group that is closed leaves the page: its entries cannot be tabbed to.
    await expect(page.locator('[data-menu="chart-of-accounts"]')).toHaveCount(0);
    await expect(page.locator('[data-menu="payables"]')).toBeVisible();
  });

  test('UC-AUTH-004 a book listed in two groups is active in one only, the one open', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'journal-book');
    await expect(page).toHaveURL(/\/reportes\/libro-diario/);
    await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'true');
    await expect(page.locator('[aria-current="page"]')).toHaveCount(1);

    await head(page, 'reports').click();
    await expect(page.locator('[data-group="reports"] [data-menu="journal-book"]')).toHaveAttribute('aria-current', 'page');
    await expect(page.locator('[aria-current="page"]')).toHaveCount(1);
  });

  test('UC-AUTH-004 the search opens the groups that match and says so when none does', async ({ page }) => {
    await signIn(page, USERS.admin);
    const search = page.getByTestId('menu-search');
    // The accents do not matter: "comprobacion" finds "Balance de comprobación", listed under Finanzas and under Reportería.
    await search.fill('comprobacion');
    await expect(page.locator('[data-menu="trial-balance"]')).toHaveCount(2);
    await expect(page.locator('[data-menu="chart-of-accounts"]')).toHaveCount(0);

    await search.fill('zzzz');
    await expect(page.getByText('Ningún módulo o reporte coincide con la búsqueda.')).toBeVisible();

    // Escape clears the search and leaves the menu where it is.
    await search.press('Escape');
    await expect(search).toHaveValue('');
    await expect(head(page, 'finance')).toBeVisible();
    await expect(page.getByTestId('company-name')).toBeVisible();
  });

  test('UC-AUTH-004 a screen not built is greyed out, says "Próximamente" and opens nothing', async ({ page }) => {
    await signIn(page, USERS.admin);
    // 12d built the pricing group's screens and 19a the fixed assets'; Planilla is still to come.
    await head(page, 'payroll').click();
    const soon = page.locator('[data-soon="payroll"]');
    await expect(soon).toContainText('Próximamente');
    await expect(soon).toHaveAttribute('aria-disabled', 'true');
    await expect(soon).not.toHaveAttribute('href');
    const url = page.url();
    // Playwright treats aria-disabled as not actionable: force the click a pointer user would make.
    await soon.click({ force: true });
    await expect(page).toHaveURL(url);

    // Tab from the group's heading skips the entry below it, which is not focusable: it reaches "Empleados" (slice 14b stage 4, ours
    // with no V231 entry), "Expedientes" and "Reglas Guatemala" (slice 20a, V231's tabs of the payroll view) and "Asistencia y
    // novedades" (slice 20c, which closes the group), then the next heading.
    await head(page, 'payroll').focus();
    await page.keyboard.press('Tab');
    await expect(page.locator('[data-group="payroll"] [data-menu="employees"]')).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(page.locator('[data-group="payroll"] [data-menu="labour-files"]')).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(page.locator('[data-group="payroll"] [data-menu="legal-rules"]')).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(page.locator('[data-group="payroll"] [data-menu="attendance"]')).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(head(page, 'integrations')).toBeFocused();
  });

  test('UC-AUTH-004 the menu of every user holds "Por atender", and "Próximamente" only for one with a permission', async ({ page }) => {
    await signIn(page, USERS.noProfile);
    // "Inicio ejecutivo" is for a user who holds some permission (ADR-0024): this one has "Por atender" alone in Tableros.
    await expect(head(page, 'dashboards')).toHaveAttribute('data-entries', 'pending');
    await head(page, 'dashboards').click();
    await expect(page.locator('[data-menu="pending"]')).toBeVisible();
    await expect(page.locator('[data-soon]')).toHaveCount(0);
    expect(await menuIds(page)).toEqual([]);
  });

  test('ADR-0024 1g the fifteen groups of V231, in its order and with its words', async ({ page }) => {
    await signIn(page, USERS.admin);
    await expect(page.locator('[data-group]')).toHaveCount(15);
    const groups = await page.locator('[data-group]').evaluateAll((items) => items.map((item) => item.getAttribute('data-group')));
    expect(groups).toEqual([
      'dashboards',
      'finance',
      'payables',
      'purchases',
      'sales',
      'receivables',
      'treasury',
      'inventory',
      'pricing',
      'assets',
      'payroll',
      'integrations',
      'reports',
      'audit',
      'settings'
    ]);
    await expect(head(page, 'receivables')).toContainText('Cuentas por cobrar');
    await head(page, 'receivables').click();
    const receivables = page.locator('[data-group="receivables"]');
    await expect(receivables.locator('[data-menu="customers"]')).toHaveText(/Maestro de clientes/);
    await expect(receivables.locator('[data-menu="receivables"]')).toHaveText(/Saldos y vencimientos/);
    await expect(receivables.locator('[data-menu="customer-approvals"]')).toHaveText(/Solicitudes y autorizaciones/);
    // Built since T-PRICE stage 5: an entry of the inventory area (the user holds `product.read`), no longer a "Próximamente".
    await expect(receivables.locator('[data-menu="segment-discounts"]')).toHaveText(/Descuentos por segmento/);
    // Ours, with no V231 entry, closes the group.
    await expect(receivables.locator('[data-menu], [data-soon]').last()).toHaveAttribute('data-menu', 'receipts');

    // Cuentas por pagar opens with "Maestro de proveedores"; the received DTEs are V231's "Base única SAT/FEL", first in Finanzas.
    await head(page, 'payables').click();
    await expect(page.locator('[data-group="payables"] [data-menu]').first()).toHaveAttribute('data-menu', 'suppliers');
    await head(page, 'finance').click();
    await expect(page.locator('[data-group="finance"] [data-menu], [data-group="finance"] [data-soon]').first()).toHaveText(
      /Base única SAT\/FEL/
    );
    await openMenuEntry(page, 'customers');
    await expect(page).toHaveURL(/\/socios\/clientes/);
  });

  test('ADR-0024 1h the pricing entries need stock_cost.read besides product.read', async ({ page, browser }) => {
    const PRICING = ['price-integration', 'price-lists', 'price-history'];
    // COMPRAS_AUX reads the products but not their cost: no pricing entry (the menu only; the screen's own checks are unchanged).
    await signIn(page, USERS.purchasing);
    const buyer = await menuIds(page);
    expect(buyer).toContain('products');
    for (const id of PRICING) expect(buyer).not.toContain(id);
    // Nor the group's "Próximamente": the group is not there at all.
    await expect(head(page, 'pricing')).toHaveCount(0);
    // LOG_GER holds both: the two entries; not "Rentabilidad ABC" (`price-margins`, which needs `report.read` too, T-PRICE),
    // nor "Modificar precios" (`price-batch`, `sale_price.update`).
    const manager = await (await browser.newContext()).newPage();
    try {
      await signIn(manager, USERS.logistics);
      const ids = await menuIds(manager);
      for (const id of PRICING) expect(ids).toContain(id);
      expect(ids).not.toContain('price-margins');
      expect(ids).not.toContain('price-batch');
      // No pricing entry is greyed any more: "Integración de precios" opens the break-even sheet (gap G-54).
      await head(manager, 'pricing').click();
      await expect(manager.locator('[data-soon="price-integration"]')).toHaveCount(0);
      await expect(manager.locator('[data-soon="price-batch"]')).toHaveCount(0);
    } finally {
      await manager.context().close();
    }
  });
});
