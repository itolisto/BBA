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

  test('UC-AUTH-004 every V231 screen is built: nothing is greyed out "Próximamente" for ADMIN, and the keyboard walks the entries', async ({
    page
  }) => {
    await signIn(page, USERS.admin);
    // Since the sprint of 2026-12-11 (15d "Notas de crédito y débito", 16c "Importaciones", 17-rest "Historial de compras", 23c the
    // integrations' centre) no V231 entry is left to come: `COMING_SOON` keeps its three ids only until an area declares them, and the
    // rail never greys one out for a user who may see it. The greyed-out entry itself (aria-disabled, no href, no click) is covered by
    // `rail.spec.ts` on a menu that does not declare the id.
    await head(page, 'integrations').click();
    await expect(head(page, 'integrations')).toHaveAttribute('aria-expanded', 'true');
    await expect(page.locator('[data-soon]')).toHaveCount(0);

    // Tab from the group's heading skips nothing: it reaches its first entry, "Centro de integraciones", the shell's own.
    await head(page, 'integrations').focus();
    await page.keyboard.press('Tab');
    await expect(page.locator('[data-group="integrations"] [data-menu="integrations-centre"]')).toBeFocused();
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
    // Ours, with no V231 entry, close the group: the receipts, then since slice 15c "Notas de cargo y abono".
    await expect(receivables.locator('[data-menu="receipts"]')).toHaveText(/Cobros/);
    await expect(receivables.locator('[data-menu], [data-soon]').last()).toHaveAttribute('data-menu', 'customer-notes');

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

  test('T-PRL P1 "Autorizaciones" in Nómina and "Lotes de nómina" in Tesorería, and the two relabelled entries', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.admin);
    await head(page, 'payroll').click();
    const payroll = page.locator('[data-group="payroll"]');
    await expect(payroll.locator('[data-menu="payroll"]')).toHaveText(/Elaboración de nómina/);
    await expect(payroll.locator('[data-menu="labour-files"]')).toHaveText(/Expedientes y sueldos/);
    await expect(payroll.locator('[data-menu="payroll-approvals"]')).toHaveText(/Autorizaciones/);
    await expect(payroll.locator('[data-menu="payroll-batches"]')).toHaveCount(0);
    await head(page, 'treasury').click();
    await expect(page.locator('[data-group="treasury"] [data-menu="payroll-batches"]')).toHaveText(/Lotes de nómina/);
    await openMenuEntry(page, 'payroll-batches');
    await expect(page).toHaveURL(/\/nomina\/lotes/);

    // Treasury pays but reads no payroll: its batches, not the approvals' tray; the finance manager (who authorizes) has both.
    const treasurer = await (await browser.newContext()).newPage();
    const manager = await (await browser.newContext()).newPage();
    try {
      await signIn(treasurer, USERS.treasury);
      const treasury = await menuIds(treasurer);
      expect(treasury).toContain('payroll-batches');
      expect(treasury).not.toContain('payroll-approvals');
      await signIn(manager, USERS.finance);
      const finance = await menuIds(manager);
      expect(finance).toContain('payroll-batches');
      expect(finance).toContain('payroll-approvals');
    } finally {
      await treasurer.context().close();
      await manager.context().close();
    }
  });
});
